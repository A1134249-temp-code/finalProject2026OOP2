package check;

import data.DataLoader;
import data.GameData;
import data.Json;
import data.LeaderboardCache;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.PartyMember;
import data.PersonalHistory;
import data.PlayerSave;
import data.SaveCodec;
import net.OnlineService;
import net.Protocol;
import net.RemoteLeaderboard;
import net.ServerEndpoint;
import net.ServerRejectedException;
import net.SocketClient;
import server.GameServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Socket 整合檢查：真的啟動 server.GameServer（隨機 port、臨時 server_data），用真的 Socket 連線，驗證
 * 成績驗證與防濫用、Top N 與個人名次、個人紀錄累積、固定繼承碼跨端還原最新進度、Server 關閉時的離線快取與恢復後補傳。
 * 執行（專案根目錄）：java -Djava.awt.headless=true -cp out check.NetCheck
 */
public class NetCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static void section(String title) {
        checker.section(title);
    }

    private static GameData data;

    private static Path newStore() throws IOException {
        return TestEnv.cleanServerStore(data);      // 暫存的乾淨榜單，不讀專案裡的 server_data
    }

    private static GameServer startServer(Path store, int port, int maxSubmits) throws IOException {
        // 只檢查格式的驗證器（這裡的案例用偽造回合數測試排名、改名、限流；重播驗證另見 ReplayCheck）
        GameServer s = new GameServer(port, store, new GameServer.Options("127.0.0.1", maxSubmits, 1000, 3000),
                new server.FormatOnlyVerifier());
        s.setLogger(null);
        return s.start();
    }

    private static SocketClient clientFor(GameServer s) {
        return new SocketClient(new ServerEndpoint("127.0.0.1", s.getPort()), 700, 3000);
    }

    /** 一個「Client 端」：自己的本機資料夾（快取、個人紀錄）+ OnlineService。 */
    private static final class Client {
        final Path dir;
        final LeaderboardCache cache;
        final PersonalHistory history;
        final OnlineService online;
        final SocketClient socket;

        Client(SocketClient socket) throws IOException {
            this.dir = Files.createTempDirectory("cb-net-client");
            this.socket = socket;
            this.cache = new LeaderboardCache(dir.resolve("leaderboard_cache.json"));
            this.history = new PersonalHistory(dir.resolve("personal_history.json"));
            this.online = new OnlineService(data, socket, cache, history);
        }
    }

    private static PlayerSave newPlayer(long seed, String name) {
        return data.newPlayerSave(new Random(seed)).withName(name);
    }

    private static LeaderboardEntry entryOf(PlayerSave p, String levelId, int turns) {
        return new LeaderboardEntry(p.playerName(), p.playerTag(), levelId, turns, 1L, data.partySnapshot(p));
    }

    private static Map<String, Object> submitRequest(String code, LeaderboardEntry e) {
        Map<String, Object> req = Protocol.request(Protocol.OP_SUBMIT);
        req.put("code", code);
        req.put("entry", LeaderboardCodec.toJson(e, false));
        return req;
    }

    /** 送出請求並回傳 Server 的拒絕代碼（成功回傳 "ok"）。 */
    private static String call(SocketClient c, Map<String, Object> req) throws IOException {
        try {
            c.request(req);
            return "ok";
        } catch (ServerRejectedException e) {
            return e.code();
        }
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("NetCheck", args);
        data = DataLoader.load(TestEnv.cleanDataDir());
        validationAndAbuse();
        topAndRank();
        personalHistory();
        crossEndRestore();
        renameSyncsLeaderboard();
        flexibleParty();
        offlineFallback();
        System.exit(checker.finish());
    }

    // ------------------------------------------------------------------
    private static void validationAndAbuse() throws Exception {
        section("成績驗證與防濫用");
        try (GameServer server = startServer(newStore(), 0, 1000)) {
            SocketClient c = clientFor(server);
            PlayerSave p = newPlayer(1, "Tester");
            String code = p.transferCode();

            check(call(c, submitRequest(code, entryOf(p, "level_1", 5))).equals("ok"), "合法成績被接受");
            int before = server.leaderboard().query("level_1", 100, "").top().size();

            Map<String, Object> badOp = Protocol.request("hack");
            check(call(c, badOp).equals("bad_request"), "不認得的操作被拒絕");
            check(call(c, submitRequest("not-a-code", entryOf(p, "level_1", 5))).equals("bad_code"), "繼承碼格式錯誤被拒絕");
            check(call(c, submitRequest(code, entryOf(p, "level_99", 5))).equals("invalid_score"), "不存在的關卡被拒絕");
            check(call(c, submitRequest(code, entryOf(p, "level_1", 0))).equals("invalid_score"), "0 回合被拒絕");
            check(call(c, submitRequest(code, entryOf(p, "level_1", -3))).equals("invalid_score"), "負回合被拒絕");
            check(call(c, submitRequest(code, entryOf(p, "level_1", 10000))).equals("invalid_score"), "不合理的超大回合數被拒絕");

            List<PartyMember> good = data.partySnapshot(p);
            check(call(c, submitRequest(code, withParty(p, List.of()))).equals("invalid_score"), "上陣 0 人被拒絕（至少 1 人）");
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), good.get(1), good.get(0), good.get(1), good.get(0)))))
                    .equals("invalid_score"), "上陣超過 4 人被拒絕");
            check(call(c, submitRequest(code, withParty(p, List.of(new PartyMember("puppet", good.get(0).deckCardIds())))))
                    .equals("invalid_score"), "ENEMY 陣營的角色不能上陣，被拒絕");
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), good.get(0))))).equals("invalid_score"), "隊伍角色重複被拒絕");
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), new PartyMember("ghost", good.get(1).deckCardIds())))))
                    .equals("invalid_score"), "不存在的角色被拒絕");
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), new PartyMember(good.get(1).characterId(), good.get(1).deckCardIds().subList(0, 11))))))
                    .equals("invalid_score"), "牌組不滿 12 張被拒絕");
            List<String> cheatDeck = new ArrayList<>(good.get(1).deckCardIds());
            for (int i = 0; i < 6; i++) {
                cheatDeck.set(i, "guard_block");
            }
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), new PartyMember(good.get(1).characterId(), cheatDeck)))))
                    .equals("invalid_score"), "同名卡超過 3 張被拒絕");
            List<String> fakeDeck = new ArrayList<>(good.get(1).deckCardIds());
            fakeDeck.set(0, "god_mode_card");
            check(call(c, submitRequest(code, withParty(p, List.of(good.get(0), new PartyMember(good.get(1).characterId(), fakeDeck)))))
                    .equals("invalid_score"), "不存在的卡牌被拒絕");
            Map<String, Object> noEntry = Protocol.request(Protocol.OP_SUBMIT);
            noEntry.put("code", code);
            check(call(c, noEntry).equals("bad_request"), "缺少成績內容被拒絕");
            Map<String, Object> badName = submitRequest(code, entryOf(p, "level_1", 5));
            ((Map<String, Object>) badName.get("entry")).put("playerName", "x#9999");
            check(call(c, badName).equals("bad_request"), "名稱含 # 被拒絕");
            check(server.leaderboard().query("level_1", 100, "").top().size() == before, "所有非法成績都沒有進入榜單");

            // 冒名
            PlayerSave thief = newPlayer(2, "Tester");
            Map<String, Object> spoof = submitRequest(thief.transferCode(), new LeaderboardEntry("Tester", p.playerTag(), "level_1", 1, 1, data.partySnapshot(p)));
            check(call(c, spoof).equals("name_taken"), "別人不能冒用已存在的 Name#Tag 上榜");

            // 改進 / 未改進；時間戳由 Server 蓋
            RemoteLeaderboard remote = new RemoteLeaderboard(c);
            check(remote.submit(code, entryOf(p, "level_1", 5)) == LeaderboardService.SubmitResult.NOT_IMPROVED, "同回合不會覆蓋 -> NOT_IMPROVED");
            check(remote.submit(code, entryOf(p, "level_1", 3)) == LeaderboardService.SubmitResult.IMPROVED, "更快 -> IMPROVED");
            check(remote.submit(code, entryOf(p, "level_1", 9)) == LeaderboardService.SubmitResult.NOT_IMPROVED, "更慢 -> NOT_IMPROVED");
            LeaderboardEntry mine = remote.query("level_1", 10, code).mine();
            check(mine != null && mine.turns() == 3 && mine.timestamp() > 1_700_000_000_000L, "時間戳由 Server 決定（Client 傳的 1 不被採用）：" + mine.timestamp());

            // 垃圾資料與超長行
            try (Socket s = new Socket("127.0.0.1", server.getPort())) {
                s.setSoTimeout(3000);
                OutputStream out = s.getOutputStream();
                InputStream in = s.getInputStream();
                out.write("這不是 JSON {{{\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                String reply = Protocol.readLine(in);
                check(reply != null && reply.contains("\"ok\":false") && reply.contains("bad_request"), "垃圾資料 -> 回 bad_request，Server 不崩潰：" + reply);
                out.write("{\"op\":\"top\",\"levelId\":\"level_1\"}\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                String again = Protocol.readLine(in);
                check(again != null && again.contains("\"ok\":true"), "同一條連線可以連續處理多個請求");
            }
            boolean cut = false;
            try (Socket s = new Socket("127.0.0.1", server.getPort())) {
                s.setSoTimeout(5000);
                OutputStream out = s.getOutputStream();
                byte[] chunk = new byte[64 * 1024];
                java.util.Arrays.fill(chunk, (byte) 'a');
                try {
                    for (int i = 0; i < 40; i++) {          // 約 2.5 MB 不換行，超過單行上限
                        out.write(chunk);
                    }
                    out.flush();
                    Protocol.readLine(s.getInputStream());
                } catch (IOException e) {
                    cut = true;
                }
                if (!cut) {
                    cut = s.getInputStream().read() == -1;
                }
            }
            check(cut, "超長單行資料 -> Server 切斷連線");
            check(call(c, Protocol.request(Protocol.OP_TOP)).equals("invalid_level"), "Server 在攻擊後仍正常服務");
        }

        // 限流：同一遠端位址每分鐘最多 N 次成績上傳
        try (GameServer server = startServer(newStore(), 0, 3)) {
            SocketClient c = clientFor(server);
            PlayerSave p = newPlayer(5, "Spammer");
            List<String> results = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                results.add(call(c, submitRequest(p.transferCode(), entryOf(p, "level_1", 20 - i))));
            }
            check(results.equals(List.of("ok", "ok", "ok", "rate_limited", "rate_limited")), "上傳限流：每分鐘上限後被拒絕 -> " + results);
            check(call(c, Protocol.request(Protocol.OP_TOP)).equals("invalid_level"), "限流只影響上傳，查詢仍可用");
        }
    }

    private static LeaderboardEntry withParty(PlayerSave p, List<PartyMember> party) {
        return new LeaderboardEntry(p.playerName(), p.playerTag(), "level_1", 5, 1L, party);
    }

    // ------------------------------------------------------------------
    private static void topAndRank() throws Exception {
        section("Top 5 查詢與個人名次");
        try (GameServer server = startServer(newStore(), 0, 1000)) {
            RemoteLeaderboard remote = new RemoteLeaderboard(clientFor(server));
            int[] turns = {9, 3, 12, 5, 5, 15, 8};
            List<PlayerSave> players = new ArrayList<>();
            for (int i = 0; i < turns.length; i++) {
                PlayerSave p = newPlayer(100 + i, "P" + i);
                players.add(p);
                remote.submit(p.transferCode(), entryOf(p, "level_2", turns[i]));
            }
            // 排序（level_2 另有範例紀錄 Alice 7 回合）：3(P1) 5(P3,先) 5(P4) 7(Alice) 8(P6) 9(P0) 12(P2) 15(P5)
            LeaderboardService.Board b = remote.query("level_2", 5, players.get(2).transferCode());
            List<String> names = b.top().stream().map(e -> e.playerName()).toList();
            check(names.equals(List.of("P1", "P3", "P4", "Alice", "P6")), "Top 5 依回合數排序、同回合先達成者在前：" + names);
            check(b.myRank() == 7 && b.mine().playerName().equals("P2") && b.mine().turns() == 12, "不在前 5 名的玩家仍能查到自己的名次：#" + b.myRank());
            check(remote.query("level_2", 5, players.get(3).transferCode()).myRank() == 2, "前 5 名內的玩家名次正確");
            LeaderboardService.Board stranger = remote.query("level_2", 5, newPlayer(999, "Nobody").transferCode());
            check(stranger.myRank() == 0 && stranger.mine() == null, "沒通關的人：名次 0、沒有紀錄");
            check(b.top().stream().allMatch(e -> e.ownerId().isEmpty() && e.party().size() == 2), "傳回的紀錄不含 ownerId，且含隊伍");
            check(remote.query("level_1", 10, "").top().size() == 2, "Server 附帶的範例紀錄可查詢（level_1 有 2 筆）");
            check(remote.query("level_2", 1000, "").top().size() == 8, "limit 過大會被限制在合理範圍內但不報錯");
        }
    }

    // ------------------------------------------------------------------
    private static void personalHistory() throws Exception {
        section("個人紀錄累積與自動上傳");
        try (GameServer server = startServer(newStore(), 0, 1000)) {
            Client client = new Client(clientFor(server));
            PlayerSave p = newPlayer(42, "Runner");
            List<PartyMember> party = data.partySnapshot(p);
            List<LeaderboardService.SubmitResult> results = new ArrayList<>();
            for (int turns : new int[]{9, 5, 7, 5}) {
                var rec = client.history.add(p.transferCode(), "level_1", turns, System.currentTimeMillis(), party, false);
                client.online.submitScore(p, rec, o -> results.add(LeaderboardService.SubmitResult.valueOf(o.status().name())));
                client.online.awaitIdle(5000);
            }
            check(results.equals(List.of(LeaderboardService.SubmitResult.ADDED, LeaderboardService.SubmitResult.IMPROVED,
                    LeaderboardService.SubmitResult.NOT_IMPROVED, LeaderboardService.SubmitResult.NOT_IMPROVED)),
                    "自動上傳結果依序為 ADDED / IMPROVED / NOT_IMPROVED / NOT_IMPROVED：" + results);
            var records = client.history.forLevel(p.transferCode(), "level_1");
            check(records.size() == 4 && records.stream().map(r -> r.turns()).toList().equals(List.of(5, 5, 7, 9))
                            && records.get(0).timestamp() > records.get(1).timestamp() && records.stream().allMatch(r -> r.synced()),
                    "個人紀錄 4 筆全部保留（不去重、不覆蓋），回合少者在前、同回合新的在前");
            check(server.leaderboard().query("level_1", 10, p.transferCode()).mine().turns() == 5
                            && server.leaderboard().query("level_1", 100, "").top().stream().filter(e -> e.playerName().equals("Runner")).count() == 1,
                    "全球榜每位玩家只留最佳一筆");
            check(new PersonalHistory(client.dir.resolve("personal_history.json")).forLevel(p.transferCode(), "level_1").size() == 4,
                    "個人紀錄寫在 Client 端的 personal_history.json，重讀後相同");
            check(client.history.forLevel(newPlayer(43, "Other").transferCode(), "level_1").isEmpty(), "不同存檔（繼承碼）看不到彼此的個人紀錄");
        }
    }

    // ------------------------------------------------------------------
    private static void flexibleParty() throws Exception {
        section("自選上陣隊伍：ScoreValidator 只要求 1~4 人、合法角色、不重複、牌組合法");
        try (GameServer server = startServer(newStore(), 0, 1000)) {
            SocketClient sc = clientFor(server);
            PlayerSave solo = newPlayer(41, "獨行");
            List<PartyMember> full = data.partySnapshot(solo);
            check(full.size() == solo.activePartyIds().size(), "partySnapshot 只包含出戰角色（" + full.size() + " 人）");
            PlayerSave onlyFirst = solo.withActiveParty(List.of(solo.activePartyIds().get(0)));
            List<PartyMember> single = data.partySnapshot(onlyFirst);
            check(single.size() == 1, "只出戰 1 人時，隊伍快照只有 1 人");
            check(call(sc, submitRequest(solo.transferCode(), withParty(solo, single))).equals("ok"), "只上陣 1 人的成績被接受（不再要求涵蓋全部可控角色）");
            PlayerSave duo = newPlayer(42, "雙人");
            check(call(sc, submitRequest(duo.transferCode(), withParty(duo, data.partySnapshot(duo)))).equals("ok"), "上陣全部可控角色的成績依然被接受");
            Map<String, Object> dup = submitRequest(solo.transferCode(), withParty(solo, List.of(single.get(0), single.get(0))));
            check(call(sc, dup).equals("invalid_score"), "同一角色重複上陣仍被拒絕");
        }
    }

    private static void renameSyncsLeaderboard() throws Exception {
        section("改名同步：backup 通過後排行榜舊紀錄跟著換名");
        Path store = newStore();
        try (GameServer server = startServer(store, 0, 1000)) {
            SocketClient sc = clientFor(server);
            RemoteLeaderboard remote = new RemoteLeaderboard(sc);
            net.CloudSaveClient cloud = new net.CloudSaveClient(sc);

            PlayerSave me = newPlayer(31, "舊名");
            PlayerSave other = newPlayer(32, "路人");
            remote.submit(me.transferCode(), entryOf(me, "level_1", 3));
            remote.submit(me.transferCode(), entryOf(me, "level_2", 4));
            remote.submit(other.transferCode(), entryOf(other, "level_1", 5));
            String oldName = me.displayName();
            check(remote.query("level_1", 10, me.transferCode()).mine().displayName().equals(oldName), "（準備）通關上榜，榜上是舊名稱 " + oldName);

            PlayerSave renamed = me.withName("新名");
            cloud.backup(renamed);                          // Client 改名後只送 backup
            String newName = renamed.displayName();
            for (String level : new String[]{"level_1", "level_2"}) {
                LeaderboardService.Board b = remote.query(level, 10, me.transferCode());
                check(b.myRank() == 1 && b.mine().displayName().equals(newName)
                                && b.top().stream().anyMatch(e -> e.displayName().equals(newName))
                                && b.top().stream().noneMatch(e -> e.displayName().equals(oldName)),
                        level + "：榜上顯示新名稱 " + newName + "，個人名次 #" + b.myRank() + " 仍可識別（(你) 標記不會消失）");
            }
            LeaderboardService.Board l1 = remote.query("level_1", 10, other.transferCode());
            check(l1.mine().displayName().equals(other.displayName()) && l1.myRank() == 3, "其他玩家的紀錄與名次不受影響");

            server.LeaderboardStore reloaded = new server.LeaderboardStore(store.resolve("leaderboard.json"));
            check(reloaded.query("level_2", 10, me.transferCode()).mine().displayName().equals(newName), "已寫回 leaderboard.json（重新載入仍是新名稱）");

            // 偽造：存檔內的繼承碼與請求不符 -> 被拒絕，榜單名稱不會被動到
            Map<String, Object> forged = Protocol.request(Protocol.OP_BACKUP);
            forged.put("code", other.transferCode());
            forged.put("save", SaveCodec.toJson(me.withName("駭客")));
            check(call(sc, forged).equals("code_mismatch")
                    && remote.query("level_1", 10, me.transferCode()).mine().displayName().equals(newName), "驗證沒通過的 backup 不會改榜單名稱");

            // 改成別人已經在用的名稱：榜單維持原名（不出現兩個同名玩家），不影響 backup 本身
            PlayerSave clash = renamed.withName("路人");
            if (clash.playerTag().equals(other.playerTag())) {
                clash = renamed.withName("路人2");
            }
            cloud.backup(clash);
            check(remote.query("level_1", 10, me.transferCode()).mine() != null, "改名成撞名時不會弄丟自己的榜單紀錄");
        }
    }

    private static void crossEndRestore() throws Exception {
        section("固定繼承碼：跨端還原最新進度");
        Path store = newStore();
        PlayerSave latest;
        String code;
        int port;
        try (GameServer server = startServer(store, 0, 1000)) {
            port = server.getPort();
            Client a = new Client(clientFor(server));
            Client b = new Client(clientFor(server));
            PlayerSave v1 = newPlayer(7, "舊名");
            code = v1.transferCode();
            a.online.backupSave(v1);
            PlayerSave v2 = v1.withName("新名").withLevelCleared(data.level("level_1"));
            List<String> deck = new ArrayList<>(v2.decks().get("hero"));
            deck.set(0, "swift_stab");
            PlayerSave v3 = v2.withDeck("hero", deck);
            a.online.backupSave(v2);
            a.online.backupSave(v3);                       // 連續多次存檔變更，背景依序同步
            check(a.online.awaitIdle(5000) && a.online.status() == OnlineService.CloudStatus.SYNCED, "連續多次存檔變更後狀態為「已同步」");
            check(v3.transferCode().equals(code) && v2.transferCode().equals(code), "改名 / 通關 / 存牌組都沿用同一個繼承碼");

            PlayerSave restored = b.online.restoreSave(code.toLowerCase().trim().toUpperCase());
            check(restored.equals(v3), "另一端用繼承碼取回的是「最新」進度（新名、已通關 level_1、換過的牌組）");
            check(restored.displayName().equals("新名#" + v1.playerTag()) && restored.clearedLevels().contains("level_1"), "名稱 / Tag / 通關紀錄一致：" + restored.displayName());
            latest = restored;

            check(rejectCode(() -> b.online.restoreSave("CB-ZZZZ-9999")).equals("not_found"), "不存在的繼承碼 -> not_found");
            check(rejectCode(() -> b.online.restoreSave("hello")).equals("bad_code"), "格式錯誤的繼承碼 -> bad_code");

            // 偽造：存檔內的繼承碼與請求不符、結構錯誤的存檔
            Map<String, Object> mismatch = Protocol.request(Protocol.OP_BACKUP);
            mismatch.put("code", newPlayer(8, "X").transferCode());
            mismatch.put("save", SaveCodec.toJson(v3));
            check(call(clientFor(server), mismatch).equals("code_mismatch"), "用別人的繼承碼蓋掉別人的雲端存檔 -> code_mismatch");
            Map<String, Object> junk = Protocol.request(Protocol.OP_BACKUP);
            junk.put("code", code);
            junk.put("save", "不是存檔");
            check(call(clientFor(server), junk).equals("bad_request"), "結構錯誤的存檔被拒絕");
            check(b.online.restoreSave(code).equals(v3), "被拒絕的備份不會破壞原本的雲端存檔");
            // 灌水：偷塞沒解鎖的卡 / 不存在的關卡，Server 以同樣規則正規化（改回預設牌組、忽略未知關卡）
            Map<String, Object> cheatSave = new LinkedHashMap<>((Map<String, Object>) SaveCodec.toJson(v3));
            cheatSave.put("clearedLevels", List.of("level_1", "level_ghost"));
            Map<String, Object> cheatReq = Protocol.request(Protocol.OP_BACKUP);
            cheatReq.put("code", code);
            cheatReq.put("save", cheatSave);
            call(clientFor(server), cheatReq);
            check(!b.online.restoreSave(code).clearedLevels().contains("level_ghost"), "備份的存檔經過正規化，未知關卡被忽略");
            b.online.backupSave(v3);
            b.online.awaitIdle(5000);
        }
        // Server 重啟後（同一個 server_data）雲端存檔仍在
        try (GameServer again = startServer(store, 0, 1000)) {
            Client c = new Client(clientFor(again));
            check(c.online.restoreSave(code).equals(latest), "Server 重啟後（資料在 server_data/cloud_saves.json）仍可用繼承碼還原");
        }
        check(Files.readString(store.resolve("cloud_saves.json"), StandardCharsets.UTF_8).contains(code), "雲端存檔寫在 Server 的 cloud_saves.json，key 是繼承碼");
    }

    private interface IoCall {
        void run() throws IOException;
    }

    private static String rejectCode(IoCall call) {
        try {
            call.run();
            return "ok";
        } catch (ServerRejectedException e) {
            return e.code();
        } catch (IOException e) {
            return "io:" + e.getMessage();
        }
    }

    // ------------------------------------------------------------------
    private static void offlineFallback() throws Exception {
        section("Server 關閉：離線快取、不崩潰、恢復後補傳");
        Path store = newStore();
        GameServer server = startServer(store, 0, 1000);
        int port = server.getPort();
        Client client = new Client(new SocketClient(new ServerEndpoint("127.0.0.1", port), 400, 1500));
        PlayerSave p = newPlayer(77, "Offline");
        List<OnlineService.CloudStatus> statuses = new ArrayList<>();
        client.online.setStatusListener(statuses::add);

        client.online.backupSave(p);
        var rec0 = client.history.add(p.transferCode(), "level_1", 6, 1, data.partySnapshot(p), false);
        client.online.submitScore(p, rec0, o -> { });
        client.online.awaitIdle(5000);
        var online1 = client.online.fetchBoard("level_1", p, 10);
        check(!online1.offline() && online1.board().top().size() == 3 && online1.board().myRank() > 0, "Server 開著：正常查詢（含自己的名次 #" + online1.board().myRank() + "）");
        check(Files.isRegularFile(client.dir.resolve("leaderboard_cache.json")), "查詢成功後自動寫入 leaderboard_cache.json");

        server.close();
        Thread.sleep(200);

        long t0 = System.currentTimeMillis();
        var off = client.online.fetchBoard("level_1", p, 10);
        long took = System.currentTimeMillis() - t0;
        check(off.offline() && off.board().equals(online1.board()), "Server 關閉：讀取本機快取（內容與上次相同）並標示離線");
        check(took < 3000, "連不上不會卡住（" + took + " ms）");
        check(client.online.fetchBoard("level_2", p, 10).offline() && client.online.fetchBoard("level_2", p, 10).board().top().isEmpty(),
                "沒有快取的關卡：離線時回空榜單，不崩潰");

        PlayerSave changed = p.withName("離線改名").withLevelCleared(data.level("level_1"));
        client.online.backupSave(changed);
        var rec1 = client.history.add(p.transferCode(), "level_1", 4, 2, data.partySnapshot(p), false);
        List<OnlineService.UploadStatus> outcomes = new ArrayList<>();
        client.online.submitScore(changed, rec1, o -> outcomes.add(o.status()));
        check(client.online.awaitIdle(8000) && outcomes.equals(List.of(OnlineService.UploadStatus.OFFLINE)), "離線時自動上傳回報 OFFLINE，不丟例外：" + outcomes);
        check(client.online.status() == OnlineService.CloudStatus.OFFLINE && statuses.contains(OnlineService.CloudStatus.OFFLINE), "雲端備份狀態變成「離線 / 尚未同步」");
        check(client.history.unsynced(p.transferCode()).size() == 1 && client.history.forLevel(p.transferCode(), "level_1").size() == 2,
                "成績仍完整留在本機個人紀錄，標記為待上傳");
        check(rejectCode(() -> client.online.restoreSave(p.transferCode())).startsWith("io:"), "離線時輸入繼承碼 -> 明確的連線失敗（IOException），不崩潰");

        // 掛著不回應的 Server：客戶端要逾時，不會無限等待
        try (ServerSocket mute = new ServerSocket(0)) {
            SocketClient impatient = new SocketClient(new ServerEndpoint("127.0.0.1", mute.getLocalPort()), 300, 600);
            long s = System.currentTimeMillis();
            String r = rejectCode(() -> new RemoteLeaderboard(impatient).query("level_1", 5, ""));
            check(r.startsWith("io:") && System.currentTimeMillis() - s < 3000, "Server 不回應 -> 讀取逾時後放棄（" + (System.currentTimeMillis() - s) + " ms）");
        }

        // Server 恢復（同一個 port、同一個 server_data）：補傳成績與最新存檔
        try (GameServer back = startServer(store, port, 1000)) {
            client.online.syncPending(changed);
            client.online.awaitIdle(8000);
            check(client.history.unsynced(p.transferCode()).isEmpty(), "Server 恢復後，待上傳的成績自動補傳");
            check(back.leaderboard().query("level_1", 10, p.transferCode()).mine().turns() == 4, "補傳的成績進入全球榜（4 回合）");
            check(client.online.status() == OnlineService.CloudStatus.SYNCED && client.online.restoreSave(p.transferCode()).equals(changed),
                    "最新存檔補上雲端備份，狀態恢復「已同步」");
            var on = client.online.fetchBoard("level_1", p, 10);
            check(!on.offline() && on.board().myRank() > 0, "查詢恢復正常（不再標示離線）");
        }
    }
}
