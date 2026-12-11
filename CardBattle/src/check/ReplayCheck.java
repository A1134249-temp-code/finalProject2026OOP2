package check;

import battle.Replay;
import data.DataLoader;
import data.GameData;
import data.Json;
import data.LeaderboardCache;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.PersonalHistory;
import data.PlayerSave;
import data.ReplayCodec;
import net.OnlineService;
import net.Protocol;
import net.ServerEndpoint;
import net.ServerRejectedException;
import net.SocketClient;
import server.GameServer;
import server.ReplayVerifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 重播驗證上榜（正式的 StandardVerifier：格式 -> 規則 / 資料版本 -> 進度 -> 重播）。
 * Client 與 Server 使用同一份「敵人 HP 調低」的暫存資料（TestEnv.weakEnemiesDataDir），讓自動對戰在每一關都贏得了；
 * 「真的會贏」的重播由 TestEnv.winningReplay 產生（從 seed 1 開始找第一場勝利，結果固定）。
 *  1. 正確重播 -> 上榜且 verified = true、dataVersion = 資料指紋；JSON 來回轉換不變。
 *  2. 竄改：回合數、手牌編號、卡牌 id、多一回合、少一回合、敵方骰標籤、超過 200 回合、超過 32 筆、未知 dataVersion、
 *     缺少 replay / pv = 1、規則版本不同、格式錯誤、重算不是我方勝 -> 各自正確的錯誤碼，榜單不變。
 *  3. 資源保護：同時送 5 筆 -> 有 server_busy，之後補傳成功；單場逾時 -> replay_timeout。
 *  4. Client：rate_limited / server_busy 不會被標記為已同步（保留 PENDING，之後補傳成功）；client_outdated -> LOCAL_ONLY。
 * 執行: java -cp out check.ReplayCheck
 */
public class ReplayCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）
    private static GameData data;
    private static Path dataDir;

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static void section(String title) {
        checker.section(title);
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("ReplayCheck", args);
        dataDir = TestEnv.weakEnemiesDataDir(8);
        data = DataLoader.load(dataDir);
        TestEnv.Winning win = TestEnv.winningReplay(data, "level_1");
        correctReplay(win);
        tampered(win);
        resourceProtection(win);
        clientRetry(win);
        System.exit(checker.finish());
    }

    // ------------------------------------------------------------------
    static GameServer startServer(int maxSubmits, ReplayVerifier replays) throws IOException {
        Path store = TestEnv.cleanServerStore(data, dataDir);
        GameServer.Options opt = new GameServer.Options("127.0.0.1", maxSubmits, 1000, 5000);
        GameServer s = replays == null ? new GameServer(0, store, opt) : new GameServer(0, store, opt, replays);
        s.setLogger(null);
        STORE_FILES.put(s, store.resolve("leaderboard.json"));
        return s.start();
    }

    static SocketClient clientFor(GameServer s) {
        return new SocketClient(new ServerEndpoint("127.0.0.1", s.getPort()), 700, 5000);
    }

    static PlayerSave newPlayer(long seed, String name) {
        return data.newPlayerSave(new Random(seed)).withName(name);
    }

    static Map<String, Object> request(PlayerSave p, LeaderboardEntry e, Object replayJson, int pv) {
        Map<String, Object> req = Protocol.request(Protocol.OP_SUBMIT);
        if (pv > 0) {
            req.put("pv", (long) pv);
        }
        req.put("code", p.transferCode());
        req.put("entry", LeaderboardCodec.toJson(e, false));
        if (replayJson != null) {
            req.put("replay", replayJson);
        }
        return req;
    }

    /** 送出並回傳 "ok:<result>:<verified>" 或拒絕代碼。 */
    static String call(SocketClient c, Map<String, Object> req) throws IOException {
        try {
            Map<String, Object> res = c.request(req);
            return "ok:" + res.get("result") + ":" + res.get("verified");
        } catch (ServerRejectedException e) {
            return e.code();
        }
    }

    static String submit(SocketClient c, PlayerSave p, LeaderboardEntry e, Replay r) throws IOException {
        return call(c, request(p, e, ReplayCodec.toJson(r), Protocol.PROTOCOL_VERSION));
    }

    static LeaderboardEntry entry(PlayerSave p, TestEnv.Winning w, int turns) {
        return new LeaderboardEntry(p.playerName(), p.playerTag(), w.level().id(), turns, 1L, w.party());
    }

    @SuppressWarnings("unchecked")
    static List<Object> turnsOf(Map<String, Object> replayJson) {
        return (List<Object>) replayJson.get("turns");
    }

    /** 第一個有配置的回合的第一筆（可修改的 JSON 陣列）。 */
    @SuppressWarnings("unchecked")
    static List<Object> firstStep(Map<String, Object> replayJson) {
        for (Object t : turnsOf(replayJson)) {
            List<Object> steps = (List<Object>) t;
            if (!steps.isEmpty()) {
                return (List<Object>) steps.get(0);
            }
        }
        throw new IllegalStateException("重播中沒有任何配置");
    }

    // ------------------------------------------------------------------
    static void correctReplay(TestEnv.Winning w) throws Exception {
        section("正確的重播");
        check(w.replay().turnCount() == w.turns() && w.replay().dataVersion().equals(data.fingerprint()),
                "winningReplay：" + w.level().id() + " seed " + w.replay().seed() + "，" + w.turns() + " 回合，dataVersion = 資料指紋");
        Replay back = ReplayCodec.fromJson(Json.parse(Json.writeCompact(ReplayCodec.toJson(w.replay()))), "replay");
        check(back.equals(w.replay()), "重播 JSON 來回轉換後完全相同（陣列格式：[我方骰, 手牌編號, 卡牌 id, 敵方骰]）");
        try (GameServer server = startServer(1000, null)) {
            SocketClient c = clientFor(server);
            PlayerSave p = newPlayer(11, "Replayer");
            String r = submit(c, p, entry(p, w, w.turns()), w.replay());
            check(r.equals("ok:ADDED:true"), "正確的重播 -> 上榜、verified = true（" + r + "）");
            List<LeaderboardEntry> rows = server.leaderboard().entries("level_1");
            LeaderboardEntry mine = rows.stream().filter(e -> e.playerName().equals("Replayer")).findFirst().orElse(null);
            check(mine != null && mine.verified() && mine.dataVersion().equals(data.fingerprint()) && mine.turns() == w.turns(),
                    "榜單紀錄帶有 verified 與 dataVersion（Server 用來驗證的資料版本）");
            check(rows.stream().filter(e -> !e.playerName().equals("Replayer")).noneMatch(LeaderboardEntry::verified),
                    "範例榜單（沒有 verified 欄位的舊格式）照常載入，標記為未驗證");
            String text = Files.readString(storeFile(server));
            check(text.contains("\"verified\":true") || text.contains("\"verified\": true"), "leaderboard.json 寫入 verified");
            check(!text.contains("\"turns\":[[") && !text.contains("\"seed\""), "重播本身不存進 leaderboard.json");
            Map<String, Object> top = Protocol.request(Protocol.OP_TOP);
            top.put("levelId", "level_1");
            Map<String, Object> res = c.request(top);
            check(String.valueOf(res.get("top")).contains("verified=true"), "top 的每筆紀錄多出 verified 欄位");
            check(submit(c, p, entry(p, w, w.turns()), w.replay()).equals("ok:NOT_IMPROVED:true"), "同一筆重播再送一次 -> NOT_IMPROVED");
        }
    }

    static Path storeFile(GameServer server) {
        return STORE_FILES.get(server);
    }

    private static final Map<GameServer, Path> STORE_FILES = new java.util.IdentityHashMap<>();

    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void tampered(TestEnv.Winning w) throws Exception {
        section("竄改與格式錯誤 -> 正確的錯誤碼");
        try (GameServer server = startServer(1000, null)) {
            SocketClient c = clientFor(server);
            PlayerSave p = newPlayer(12, "Cheater");
            int before = server.leaderboard().size();
            Replay r = w.replay();
            int n = w.turns();

            check(submit(c, p, entry(p, w, n - 1), r).equals("replay_mismatch"), "竄改回合數（少報 1 回合） -> replay_mismatch");
            check(submit(c, p, entry(p, w, 1), r).equals("replay_mismatch"), "竄改回合數（只報 1 回合） -> replay_mismatch");

            Map<String, Object> j = ReplayCodec.toJson(r);
            firstStep(j).set(1, 99L);
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_illegal"), "竄改手牌編號（超出手牌範圍） -> replay_illegal");

            j = ReplayCodec.toJson(r);
            firstStep(j).set(2, "crushing_blow");
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_illegal"), "卡牌 id 與手牌不符 -> replay_illegal");

            j = ReplayCodec.toJson(r);
            turnsOf(j).add(new ArrayList<>());
            check(call(c, request(p, entry(p, w, n + 1), j, 2)).equals("replay_mismatch"), "多一回合（指令有剩） -> replay_mismatch");

            j = ReplayCodec.toJson(r);
            turnsOf(j).remove(turnsOf(j).size() - 1);
            check(call(c, request(p, entry(p, w, n - 1), j, 2)).equals("replay_mismatch"), "少一回合（戰鬥沒有在宣告的回合內結束） -> replay_mismatch");

            j = ReplayCodec.toJson(r);
            List<Object> step = firstStep(j);
            String target = (String) step.get(3);
            step.set(3, target.substring(0, target.lastIndexOf('.') + 1) + "E9");
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_illegal"), "敵方骰標籤不存在 -> replay_illegal");

            j = ReplayCodec.toJson(r);
            List<Object> many = new ArrayList<>();
            for (int i = 0; i < 201; i++) {
                many.add(new ArrayList<>());
            }
            j.put("turns", many);
            check(call(c, request(p, entry(p, w, 201), j, 2)).equals("replay_too_long"), "超過 200 回合 -> replay_too_long");

            j = ReplayCodec.toJson(r);
            List<Object> crowded = new ArrayList<>();
            for (int i = 0; i < 33; i++) {
                crowded.add(new ArrayList<>(firstStep(ReplayCodec.toJson(r))));
            }
            turnsOf(j).set(0, crowded);
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_invalid"), "一回合超過 32 筆 -> replay_invalid");

            j = ReplayCodec.toJson(r);
            j.put("dataVersion", "0".repeat(64));
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("data_version_unknown"), "未知的 dataVersion -> data_version_unknown");

            check(call(c, request(p, entry(p, w, n), null, 2)).equals("replay_required"), "缺少 replay -> replay_required");
            check(call(c, request(p, entry(p, w, n), ReplayCodec.toJson(r), 0)).equals("replay_required"), "沒帶 pv（視為 1） -> replay_required");

            j = ReplayCodec.toJson(r);
            j.put("rules", 99L);
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("client_outdated"), "規則版本不同 -> client_outdated");

            j = ReplayCodec.toJson(r);
            j.put("turns", "not-an-array");
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_invalid"), "重播格式錯誤 -> replay_invalid");
            j = ReplayCodec.toJson(r);
            firstStep(j).remove(3);
            check(call(c, request(p, entry(p, w, n), j, 2)).equals("replay_invalid"), "配置少一個欄位 -> replay_invalid");

            // 整場都不出牌：重算結果是我方落敗（或在宣告的回合內沒有結束），兩者都是 replay_mismatch
            List<Object> idle = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                idle.add(new ArrayList<>());
            }
            j = ReplayCodec.toJson(r);
            j.put("turns", idle);
            check(call(c, request(p, entry(p, w, 60), j, 2)).equals("replay_mismatch"), "重算不是我方勝利 -> replay_mismatch");

            check(server.leaderboard().size() == before, "以上被拒絕的成績都沒有進入榜單");
            check(submit(c, p, entry(p, w, n), r).equals("ok:ADDED:true"), "同一位玩家送出未竄改的重播 -> 照常上榜");
        }
    }

    // ------------------------------------------------------------------
    static void resourceProtection(TestEnv.Winning w) throws Exception {
        section("資源保護");
        // 每場重播前故意等 400 ms、同時最多 2 場、排隊最多 50 ms：同時送 5 筆一定有人拿不到名額
        ReplayVerifier slow = new ReplayVerifier(2, 50, 3000, () -> sleep(400));
        try (GameServer server = startServer(1000, slow)) {
            List<PlayerSave> players = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                players.add(newPlayer(100 + i, "Rush" + i));
            }
            String[] results = new String[5];
            CountDownLatch go = new CountDownLatch(1);
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                final int k = i;
                Thread t = new Thread(() -> {
                    try {
                        go.await();
                        PlayerSave p = players.get(k);
                        results[k] = submit(clientFor(server), p, entry(p, w, w.turns()), w.replay());
                    } catch (Exception e) {
                        results[k] = "exception:" + e;
                    }
                });
                t.start();
                threads.add(t);
            }
            go.countDown();
            for (Thread t : threads) {
                t.join(10_000);
            }
            long busy = java.util.Arrays.stream(results).filter("server_busy"::equals).count();
            long ok = java.util.Arrays.stream(results).filter(s -> s != null && s.startsWith("ok:")).count();
            check(busy >= 1 && ok >= 2 && busy + ok == 5, "同時送 5 筆：" + ok + " 筆通過、" + busy + " 筆 server_busy（" + String.join(", ", results) + "）");
            boolean retried = true;
            for (int i = 0; i < 5; i++) {
                if ("server_busy".equals(results[i])) {
                    PlayerSave p = players.get(i);
                    retried &= submit(clientFor(server), p, entry(p, w, w.turns()), w.replay()).equals("ok:ADDED:true");
                }
            }
            check(retried && server.leaderboard().entries("level_1").stream().filter(e -> e.playerName().startsWith("Rush")).count() == 5,
                    "server_busy 的成績之後補傳成功，5 位玩家都上榜");
        }
        ReplayVerifier stuck = new ReplayVerifier(2, 500, 150, () -> sleep(600));
        try (GameServer server = startServer(1000, stuck)) {
            PlayerSave p = newPlayer(120, "Slowpoke");
            long t0 = System.nanoTime();
            String r = submit(clientFor(server), p, entry(p, w, w.turns()), w.replay());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            check(r.equals("replay_timeout") && ms < 550, "單場重算超過時間上限 -> replay_timeout（" + ms + " ms 就回應，不等重算結束）");
        }
    }

    // ------------------------------------------------------------------
    static final class Client {
        final PersonalHistory history;
        final OnlineService online;

        Client(GameServer server) throws IOException {
            Path dir = Files.createTempDirectory("cb-replay-client");
            history = new PersonalHistory(dir.resolve("personal_history.json"));
            online = new OnlineService(data, clientFor(server), new LeaderboardCache(dir.resolve("leaderboard_cache.json")), history);
        }

        OnlineService.UploadOutcome submit(PlayerSave p, PersonalHistory.Record r) throws InterruptedException {
            AtomicReference<OnlineService.UploadOutcome> out = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(1);
            Consumer<OnlineService.UploadOutcome> cb = o -> {
                out.set(o);
                done.countDown();
            };
            online.submitScore(p, r, cb);
            done.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return out.get();
        }
    }

    static void clientRetry(TestEnv.Winning w) throws Exception {
        section("Client：可重試的錯誤保留 PENDING，並自動補傳");
        try (GameServer server = startServer(1, null)) {           // 每分鐘只能上傳 1 次
            Client cl = new Client(server);
            PlayerSave p = newPlayer(130, "Limited");
            var r1 = cl.history.add(p.transferCode(), "level_1", w.turns(), 1, w.party(), w.replay(), PersonalHistory.UploadState.PENDING, "");
            var r2 = cl.history.add(p.transferCode(), "level_1", w.turns(), 2, w.party(), w.replay(), PersonalHistory.UploadState.PENDING, "");
            var o1 = cl.submit(p, r1);
            check(o1.status() == OnlineService.UploadStatus.ADDED && cl.history.get(r1.id()).synced(), "第一筆上傳成功 -> SYNCED");
            var o2 = cl.submit(p, r2);
            check(o2.status() == OnlineService.UploadStatus.RETRY_LATER && cl.history.get(r2.id()).pending(),
                    "rate_limited -> RETRY_LATER（不是離線），不會被標記為已同步，保留 PENDING（" + o2.message() + "）");
            check(cl.online.status() != OnlineService.CloudStatus.OFFLINE && cl.online.isRetryScheduled(),
                    "連線狀態沒有被改成離線，並排定約 30 秒後自動補傳");
            check(cl.history.unsynced(p.transferCode()).size() == 1, "待上傳清單仍有這一筆");
            cl.online.close();
        }
        ReplayVerifier single = new ReplayVerifier(1, 0, 3000, () -> sleep(700));
        try (GameServer server = startServer(1000, single)) {
            Client cl = new Client(server);
            cl.online.setRetryDelayMs(900);                          // 測試把 30 秒縮短為 0.9 秒
            PlayerSave other = newPlayer(131, "Hog");
            Thread hog = new Thread(() -> {
                try {
                    submit(clientFor(server), other, entry(other, w, w.turns()), w.replay());
                } catch (IOException ignored) {
                    // 只是用來佔住名額
                }
            });
            hog.start();
            sleep(250);
            PlayerSave p = newPlayer(132, "Waiting");
            var rec = cl.history.add(p.transferCode(), "level_1", w.turns(), 3, w.party(), w.replay(), PersonalHistory.UploadState.PENDING, "");
            var o = cl.submit(p, rec);
            check(o.status() == OnlineService.UploadStatus.RETRY_LATER && cl.history.get(rec.id()).pending(),
                    "server_busy -> RETRY_LATER，保留 PENDING（" + o.message() + "）");
            hog.join(5000);
            long end = System.currentTimeMillis() + 8000;
            while (!cl.history.get(rec.id()).synced() && System.currentTimeMillis() < end) {
                sleep(50);
            }
            check(cl.history.get(rec.id()).synced() && !cl.online.isRetryScheduled(),
                    "玩家什麼都不做：排定的自動補傳在名額空出來後成功 -> SYNCED（不必等下一場或重開遊戲）");
            cl.online.close();
        }
        try (GameServer server = startServer(1000, null)) {
            Client cl = new Client(server);
            PlayerSave p = newPlayer(133, "OldClient");
            Replay old = new Replay(w.replay().v(), 99, w.replay().seed(), w.replay().dataVersion(), w.replay().turns());
            var rec = cl.history.add(p.transferCode(), "level_1", w.turns(), 4, w.party(), old, PersonalHistory.UploadState.PENDING, "");
            var o = cl.submit(p, rec);
            var after = cl.history.get(rec.id());
            check(o.status() == OnlineService.UploadStatus.LOCAL_ONLY && after.uploadState() == PersonalHistory.UploadState.LOCAL_ONLY
                            && after.uploadNote().equals(OnlineService.OUTDATED_NOTE),
                    "client_outdated -> LOCAL_ONLY（原因：" + after.uploadNote() + "）");
            var bad = cl.history.add(p.transferCode(), "level_1", w.turns() + 1, 5, w.party(), w.replay(), PersonalHistory.UploadState.PENDING, "");
            var ob = cl.submit(p, bad);
            check(ob.status() == OnlineService.UploadStatus.REJECTED && cl.history.get(bad.id()).uploadState() == PersonalHistory.UploadState.REJECTED
                            && !cl.history.get(bad.id()).uploadNote().isEmpty(),
                    "replay_mismatch -> REJECTED，並記下原因（不再重送）");
            var local = cl.history.add(p.transferCode(), "level_1", w.turns(), 6, w.party(), w.replay(), PersonalHistory.UploadState.LOCAL_ONLY, "測試用");
            var ol = cl.submit(p, local);
            check(ol.status() == OnlineService.UploadStatus.LOCAL_ONLY && server.leaderboard().entries("level_1").stream()
                    .noneMatch(e -> e.playerName().equals("OldClient")), "LOCAL_ONLY 的紀錄不會送出");
            cl.online.close();
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
