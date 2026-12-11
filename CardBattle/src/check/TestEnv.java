package check;

import battle.AutoCommandSource;
import battle.BattleContext;
import battle.BattleResult;
import battle.Replay;
import battle.ReplayRecorder;
import data.BattleSetup;
import data.DataLoader;
import data.GameData;
import data.JsonFiles;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.LevelDef;
import data.PartyMember;
import data.GameVersion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 自動化檢查共用的「乾淨環境」：在暫存資料夾裡重新建立初始存檔、排行榜與雲端存檔，
 * 完全不讀專案目錄下會被遊玩改動的 player_save.json / leaderboard_cache.json / personal_history.json /
 * server_data/*.json，所以不論開發者怎麼玩過遊戲，檢查結果都一樣。
 * 遊戲資料也不讀正式的 resources/data，而是讀測試專用的 resources/test/gamedata（cards / characters / levels），
 * 所以調整正式的數值或卡池不會讓檢查失敗；要改變檢查的基準時才改這份資料。
 */
final class TestEnv {

    /** 測試專用的遊戲資料（內容和正式資料的初始版本相同，但只有要改檢查基準時才修改）。 */
    static final Path TEST_DATA = Path.of("resources", "test", "gamedata");
    private static final List<String> DEFINITION_FILES = List.of("cards.json", "characters.json", "levels.json");

    private TestEnv() {
    }

    /** 暫存資料夾：只有三個定義檔 + 一份固定種子產生的全新 player_save.json（名稱 Player、沒通關）。 */
    static Path cleanDataDir() throws IOException {
        Path dir = Files.createTempDirectory("cb-clean-data");
        for (String name : DEFINITION_FILES) {
            Files.copy(TEST_DATA.resolve(name), dir.resolve(name));
        }
        GameData data = DataLoader.load(dir);
        DataLoader.writeSave(data.newPlayerSave(new Random(4821)), dir);
        return dir;
    }

    /**
     * 暫存的 Server 資料夾：3 筆範例排行榜紀錄（level_1 兩筆、level_2 一筆，沒有 verified 欄位 = 順便測舊格式相容）
     * + 空的 cloud_saves.json + gamedata/（伺服器自己的權威資料，複製測試資料的 3 個定義檔）。
     */
    static Path cleanServerStore(GameData data) throws IOException {
        return cleanServerStore(data, TEST_DATA);
    }

    /** 同上，但 gamedata/ 複製自 gameDataDir（例如測試改寫過的資料，Client 與 Server 必須相同才能重播）。 */
    static Path cleanServerStore(GameData data, Path gameDataDir) throws IOException {
        Path dir = Files.createTempDirectory("cb-clean-server");
        Path gd = Files.createDirectories(dir.resolve("gamedata"));
        for (String name : DEFINITION_FILES) {
            Files.copy(gameDataDir.resolve(name), gd.resolve(name));
        }
        var party = data.partySnapshot(data.newPlayerSave(new Random(1)));
        List<LeaderboardEntry> samples = List.of(
                new LeaderboardEntry("Alice", "1024", "level_1", 4, 1760000000000L, party, "sample-alice"),
                new LeaderboardEntry("Bob", "7731", "level_1", 6, 1760100000000L, party, "sample-bob"),
                new LeaderboardEntry("Alice", "1024", "level_2", 7, 1760200000000L, party, "sample-alice"));
        List<Object> rows = LeaderboardCodec.listToJson(samples, true);
        for (Object row : rows) {                       // 範例榜單維持「沒有 verified / dataVersion 欄位」的舊格式
            ((Map<?, ?>) row).remove("verified");
            ((Map<?, ?>) row).remove("dataVersion");
        }
        Map<String, Object> board = new LinkedHashMap<>();
        board.put("entries", rows);
        JsonFiles.write(dir.resolve("leaderboard.json"), board);
        Map<String, Object> saves = new LinkedHashMap<>();
        saves.put("saves", new LinkedHashMap<>());
        JsonFiles.write(dir.resolve("cloud_saves.json"), saves);
        return dir;
    }

    /**
     * 暫存資料夾：3 個定義檔，但所有敵方角色的 HP 改成 hp（讓 AutoCommandSource 在每一關都贏得了，
     * 給需要「每一關都有真的會贏的重播」的檢查用；Client 與 Server 都要用這份資料，重播才對得上）。
     */
    @SuppressWarnings("unchecked")
    static Path weakEnemiesDataDir(int hp) throws IOException {
        Path dir = Files.createTempDirectory("cb-weak-data");
        for (String name : DEFINITION_FILES) {
            Files.copy(TEST_DATA.resolve(name), dir.resolve(name));
        }
        Map<String, Object> root = (Map<String, Object>) JsonFiles.read(dir.resolve("characters.json"));
        for (Object e : (List<Object>) root.get("enemies")) {
            ((Map<String, Object>) e).put("hp", (long) hp);
        }
        JsonFiles.write(dir.resolve("characters.json"), root);
        return dir;
    }

    /** 一場「真的會贏」的錄製：關卡、隊伍、回合數與重播。 */
    record Winning(LevelDef level, List<PartyMember> party, int turns, Replay replay) {
        LeaderboardEntry entry(String name, String tag) {
            return new LeaderboardEntry(name, tag, level.id(), turns, System.currentTimeMillis(), party);
        }
    }

    /** 預設隊伍（全新存檔的初始角色 + 共用預設牌組）的 winningReplay。 */
    static Winning winningReplay(GameData data, String levelId) {
        return winningReplay(data, levelId, data.partySnapshot(data.newPlayerSave(new Random(1))));
    }

    /**
     * 從 seed 1 開始，用 AutoCommandSource + ReplayRecorder 對戰，回傳第一場我方獲勝的紀錄。
     * 結果是確定的（同一份資料、同一個 seed 一定得到同一場戰鬥），不需要把重播檔存進專案。
     */
    static Winning winningReplay(GameData data, String levelId, List<PartyMember> party) {
        LevelDef level = data.level(levelId);
        for (long seed = 1; seed <= 3000; seed++) {
            BattleSetup setup = data.createBattle(level, party);
            ReplayRecorder recorder = new ReplayRecorder(new AutoCommandSource(new Random(seed * 31 + 7)));
            BattleContext ctx = new BattleContext(setup.allies(), setup.enemies(), setup.laterWaves(), line -> { },
                    new Random(seed), recorder);
            if (ctx.run() == BattleResult.PLAYER_WIN) {
                return new Winning(level, party, ctx.getTurn(),
                        recorder.toReplay(seed, data.fingerprint(), GameVersion.RULES_VERSION));
            }
        }
        throw new IllegalStateException(levelId + " 在 3000 個 seed 內都沒有贏過");
    }
}
