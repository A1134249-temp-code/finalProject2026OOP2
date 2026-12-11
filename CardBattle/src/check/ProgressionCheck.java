package check;

import battle.Replay;
import data.DataLoader;
import data.GameData;
import data.JsonFiles;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.PartyMember;
import data.PlayerSave;
import data.ReplayCodec;
import data.TransferCodes;
import server.GameServer;
import server.LeaderboardStore;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 伺服器端進度驗證：以榜單上的紀錄作為通關證明。
 * 資料：敵人 HP 調低（每一關都贏得了）＋ 新增我方角色「弓手」，作為 level_3（重擊木偶）的角色獎勵。
 * 每一筆上傳都是真的會贏的重播（TestEnv.winningReplay），所以通過的案例同時也經過完整的重播驗證。
 *  1. 前置條件未達成 -> progress_locked（訊息寫出缺哪一關）。
 *  2. 依序上傳 1、3 後上傳 4（需要 2、3）-> 被拒；補上 2 後通過。
 *  3. 使用未通關關卡的獎勵卡、獎勵角色 -> 被拒；enemyOnly 卡 -> 被拒；已通關的關卡可以使用自己的獎勵。
 *  4. 舊紀錄（verified: false）算作通關證明；刪除紀錄後進度隨之消失。
 * 執行: java -cp out check.ProgressionCheck
 */
public class ProgressionCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）
    private static GameData data;
    private static Path dataDir;

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("ProgressionCheck", args);
        dataDir = withArcherReward(TestEnv.weakEnemiesDataDir(8));
        data = DataLoader.load(dataDir);
        prerequisites();
        rewards();
        legacyAndRemoval();
        System.exit(checker.finish());
    }

    /** 在 characters.json 加入弓手，並設為 level_3 的角色獎勵。 */
    @SuppressWarnings("unchecked")
    static Path withArcherReward(Path dir) throws IOException {
        Map<String, Object> chars = (Map<String, Object>) JsonFiles.read(dir.resolve("characters.json"));
        Map<String, Object> archer = new LinkedHashMap<>();
        archer.put("id", "archer");
        archer.put("name", "弓手");
        archer.put("hp", 24L);
        archer.put("speedMin", 3L);
        archer.put("speedMax", 6L);
        archer.put("diceCount", 2L);
        ((List<Object>) chars.get("players")).add(archer);
        JsonFiles.write(dir.resolve("characters.json"), chars);
        Map<String, Object> levels = (Map<String, Object>) JsonFiles.read(dir.resolve("levels.json"));
        for (Object o : (List<Object>) levels.get("levels")) {
            Map<String, Object> l = (Map<String, Object>) o;
            if ("level_3".equals(l.get("id"))) {
                l.put("rewardCharacterIds", new ArrayList<>(List.of("archer")));
            }
        }
        JsonFiles.write(dir.resolve("levels.json"), levels);
        return dir;
    }

    static PlayerSave newPlayer(long seed, String name) {
        return data.newPlayerSave(new Random(seed)).withName(name);
    }

    static List<PartyMember> defaultParty() {
        return List.of(new PartyMember("hero", data.defaultDeck()), new PartyMember("shield", data.defaultDeck()));
    }

    /** 共用預設牌組，把最後一張換成 cardId。 */
    static List<String> deckWith(String cardId) {
        List<String> deck = new ArrayList<>(data.defaultDeck());
        deck.set(deck.size() - 1, cardId);
        return deck;
    }

    /** 以這個隊伍打一場會贏的重播並上傳。回傳 "ok:<result>" 或錯誤碼；message 存進 LAST。 */
    static String upload(GameServer server, PlayerSave p, String levelId, List<PartyMember> party) throws IOException {
        TestEnv.Winning w = TestEnv.winningReplay(data, levelId, party);
        return send(server, p, w.entry(p.playerName(), p.playerTag()), w.replay());
    }

    /** 不需要真的會贏（進度驗證在重播之前）：用 level_1 的重播配上任意隊伍與關卡。 */
    static String uploadUnchecked(GameServer server, PlayerSave p, String levelId, List<PartyMember> party) throws IOException {
        TestEnv.Winning w = TestEnv.winningReplay(data, "level_1");
        LeaderboardEntry e = new LeaderboardEntry(p.playerName(), p.playerTag(), levelId, w.turns(), 1L, party);
        return send(server, p, e, w.replay());
    }

    static String last = "";

    static String send(GameServer server, PlayerSave p, LeaderboardEntry e, Replay r) throws IOException {
        var c = ReplayCheck.clientFor(server);
        try {
            Map<String, Object> res = c.request(ReplayCheck.request(p, e, ReplayCodec.toJson(r), 2));
            last = "";
            return "ok:" + res.get("result");
        } catch (net.ServerRejectedException ex) {
            last = ex.getMessage();
            return ex.code();
        }
    }

    static GameServer start() throws IOException {
        return start(TestEnv.cleanServerStore(data, dataDir));
    }

    static GameServer start(Path store) throws IOException {
        GameServer s = new GameServer(0, store, new GameServer.Options("127.0.0.1", 1000, 1000, 5000));
        s.setLogger(null);
        return s.start();
    }

    // ------------------------------------------------------------------
    static void prerequisites() throws Exception {
        checker.section("[關卡前置條件]");
        try (GameServer server = start()) {
            PlayerSave p = newPlayer(21, "Climber");
            check(upload(server, p, "level_2", defaultParty()).equals("progress_locked") && last.contains("尚未通關 木偶訓練 I")
                    && last.contains("木偶訓練 II"), "沒通關 level_1 就上傳 level_2 -> progress_locked（" + last + "）");
            check(upload(server, p, "level_1", defaultParty()).equals("ok:ADDED"), "上傳 level_1 -> 通過");
            check(upload(server, p, "level_3", defaultParty()).equals("ok:ADDED"), "上傳 level_3 -> 通過");
            check(upload(server, p, "level_4", defaultParty()).equals("progress_locked") && last.contains("木偶訓練 II")
                    && !last.contains("重擊木偶"), "上傳 level_4（需要 2 且 3）但只通關 1、3 -> 被拒（" + last + "）");
            check(upload(server, p, "level_2", defaultParty()).equals("ok:ADDED"), "補上 level_2 -> 通過");
            check(upload(server, p, "level_4", defaultParty()).equals("ok:ADDED"), "再上傳 level_4 -> 通過");
            check(server.leaderboard().clearedLevels(TransferCodes.ownerId(p.transferCode()))
                    .equals(java.util.Set.of("level_1", "level_2", "level_3", "level_4")), "clearedLevels 依榜單紀錄算出 4 關");
        }
    }

    static void rewards() throws Exception {
        checker.section("[獎勵卡、獎勵角色、敵方專用卡]");
        try (GameServer server = start()) {
            PlayerSave q = newPlayer(22, "Rookie");
            check(upload(server, q, "level_1", defaultParty()).equals("ok:ADDED"), "（前提）Rookie 通關 level_1");
            List<PartyMember> crush = List.of(new PartyMember("hero", deckWith("crushing_blow")), new PartyMember("shield", data.defaultDeck()));
            check(uploadUnchecked(server, q, "level_2", crush).equals("progress_locked") && last.contains("crushing_blow")
                    && last.contains("需要先通關 重擊木偶"), "牌組用了未通關 level_3 的獎勵卡 -> 被拒（" + last + "）");
            List<PartyMember> withArcher = List.of(new PartyMember("hero", data.defaultDeck()), new PartyMember("archer", data.defaultDeck()));
            check(uploadUnchecked(server, q, "level_2", withArcher).equals("progress_locked") && last.contains("弓手")
                    && last.contains("需要先通關 重擊木偶"), "隊伍用了未通關 level_3 的獎勵角色 -> 被拒（" + last + "）");
            List<PartyMember> enemyCard = List.of(new PartyMember("hero", deckWith("puppet_smash")));
            check(uploadUnchecked(server, q, "level_1", enemyCard).equals("progress_locked") && last.contains("敵方專用卡"),
                    "牌組用了 enemyOnly 卡 -> 被拒（" + last + "）");
            List<PartyMember> swift = List.of(new PartyMember("hero", deckWith("swift_stab")), new PartyMember("shield", data.defaultDeck()));
            check(upload(server, q, "level_1", swift).startsWith("ok:"), "已通關的 level_1 可以使用自己的獎勵卡（重打 level_1）");
            check(upload(server, q, "level_2", swift).equals("ok:ADDED"), "level_1 的獎勵卡可以用在 level_2");

            PlayerSave r = newPlayer(23, "Collector");
            check(upload(server, r, "level_1", defaultParty()).startsWith("ok:") && upload(server, r, "level_3", defaultParty()).startsWith("ok:"),
                    "（前提）Collector 通關 level_1、level_3");
            List<PartyMember> full = List.of(new PartyMember("hero", deckWith("crushing_blow")), new PartyMember("archer", data.defaultDeck()));
            check(upload(server, r, "level_2", full).equals("ok:ADDED"), "通關 level_3 後，它的獎勵角色與獎勵卡都能上陣（level_2 通過完整重播驗證）");
            check(server.leaderboard().entries("level_2").stream().anyMatch(e -> e.playerName().equals("Collector") && e.verified()
                    && e.party().stream().anyMatch(m -> m.characterId().equals("archer"))), "榜單紀錄保存了含弓手的隊伍，標記為已驗證");
        }
    }

    static void legacyAndRemoval() throws Exception {
        checker.section("[舊紀錄與刪除紀錄]");
        Path store = TestEnv.cleanServerStore(data, dataDir);
        PlayerSave t = newPlayer(24, "Veteran");
        String owner = TransferCodes.ownerId(t.transferCode());
        // 未經重播驗證的紀錄：有 ownerId、沒有 verified / dataVersion 欄位
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) JsonFiles.read(store.resolve("leaderboard.json"));
        @SuppressWarnings("unchecked")
        List<Object> rows = (List<Object>) root.get("entries");
        Map<String, Object> legacy = LeaderboardCodec.toJson(
                new LeaderboardEntry(t.playerName(), t.playerTag(), "level_1", 9, 1750000000000L, defaultParty(), owner), true);
        legacy.remove("verified");
        legacy.remove("dataVersion");
        rows.add(legacy);
        JsonFiles.write(store.resolve("leaderboard.json"), root);
        try (GameServer server = start(store)) {
            LeaderboardEntry old = server.leaderboard().entries("level_1").stream().filter(e -> e.ownerId().equals(owner)).findFirst().orElse(null);
            check(old != null && !old.verified() && old.dataVersion().isEmpty(), "舊紀錄載入為 verified = false、dataVersion 空字串");
            check(upload(server, t, "level_3", defaultParty()).equals("ok:ADDED"), "舊紀錄（未驗證）算作 level_1 的通關證明 -> level_3 通過");
            check(server.leaderboard().remove("level_1", owner), "管理者刪除 Veteran 的 level_1 紀錄");
            LeaderboardStore reread = new LeaderboardStore(store.resolve("leaderboard.json"));
            check(reread.entries("level_1").stream().noneMatch(e -> e.ownerId().equals(owner))
                    && reread.entries("level_3").stream().anyMatch(e -> e.ownerId().equals(owner)), "刪除後立即寫檔（重新讀檔也看不到這筆）");
            check(upload(server, t, "level_2", defaultParty()).equals("progress_locked") && last.contains("木偶訓練 I"),
                    "刪除紀錄後進度隨之消失：level_2 -> progress_locked（" + last + "）");
        }
    }
}
