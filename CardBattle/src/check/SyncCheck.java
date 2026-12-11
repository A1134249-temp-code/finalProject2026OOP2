package check;

import battle.Replay;
import data.DataFingerprint;
import data.DataLoader;
import data.GameData;
import data.JsonFiles;
import data.LeaderboardCache;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.PersonalHistory;
import data.PlayerSave;
import data.ReplayCodec;
import gui.scene.AppFactory;
import gui.scene.AppRoot;
import gui.scene.MainMenuScene;
import gui.scene.MessageOverlay;
import net.DataSync;
import net.DataSyncStatus;
import net.OnlineService;
import net.Protocol;
import net.ServerEndpoint;
import net.ServerRejectedException;
import net.SocketClient;
import server.GameDataRepository;
import server.GameServer;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * 資料指紋與熱更新（無螢幕；Swing 元件在 headless 下照樣可以建立與操作）。
 *  1. 指紋：CRLF 與 LF、縮排不同 -> 指紋相同；改一個數值 -> 指紋不同。
 *  2. manifest / fetch_file 正常流程；fetch_file 用 ../、cards.json/../x、絕對路徑、未列名檔案 -> forbidden_file；查詢限流。
 *  3. 狀態判斷：OFFICIAL（並寫入 sync_state）、CLIENT_OUTDATED（不下載、成績 LOCAL_ONLY）、UNVERIFIED（連不上）。
 *  4. OUTDATED 自動更新；MODIFIED 保留 -> LOCAL_ONLY；MODIFIED 同步 -> 先備份；下載內容被竄改 -> 保留舊檔。
 *  5. Server：新資料不合法 -> reload() 失敗並維持舊版；保留中的舊版本 dataVersion 補傳 -> 驗證通過。
 *  6. GUI 軟重啟：不關視窗重建場景、回到原本場景並提示；在已通關的關卡加入角色獎勵 -> 同步後自動獲得該角色；
 *     不是安全時機（例如在整備畫面）時先等待，回到主畫面才套用。
 * 執行: java -cp out check.SyncCheck
 */
public class SyncCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("SyncCheck", args);
        System.setProperty("java.awt.headless", "true");
        fingerprints();
        protocol();
        statuses();
        updates();
        serverVersions();
        softRestart();
        liveVersionNotice();
        boardRateLimited();
        integrity();
        integrityLabels();
        integrityGui();
        startupRecovery();
        System.exit(checker.finish());
    }

    // ------------------------------------------------------------------ 工具
    static GameServer startServer(Path store, int maxQueries) throws IOException {
        GameServer s = new GameServer(0, store, new GameServer.Options("127.0.0.1", 1000, 1000, 5000, maxQueries));
        s.setLogger(null);
        return s.start();
    }

    static SocketClient clientFor(GameServer s) {
        return new SocketClient(new ServerEndpoint("127.0.0.1", s.getPort()), 700, 5000);
    }

    /** 乾淨的 Server 資料夾（gamedata 複製 resources/data）。 */
    static Path newStore() throws IOException {
        return TestEnv.cleanServerStore(DataLoader.load(TestEnv.REAL_DATA));
    }

    @SuppressWarnings("unchecked")
    static void editCard(Path dir, String cardId, int cost) throws IOException {
        Map<String, Object> root = (Map<String, Object>) JsonFiles.read(dir.resolve("cards.json"));
        for (Object o : (List<Object>) root.get("cards")) {
            Map<String, Object> c = (Map<String, Object>) o;
            if (cardId.equals(c.get("id"))) {
                c.put("cost", (long) cost);
            }
        }
        JsonFiles.write(dir.resolve("cards.json"), root);
    }

    static String read(Path f) throws IOException {
        return Files.readString(f, StandardCharsets.UTF_8);
    }

    static String call(SocketClient c, Map<String, Object> req) throws IOException {
        try {
            c.request(req);
            return "ok";
        } catch (ServerRejectedException e) {
            return e.code();
        }
    }

    static Map<String, Object> fetch(Object name) {
        Map<String, Object> req = Protocol.request(Protocol.OP_FETCH_FILE);
        req.put("name", name);
        return req;
    }

    static boolean noBackups(Path dir) {
        return !Files.exists(dir.resolve(DataSync.BACKUP_DIR));
    }

    static List<Path> backups(Path dir) throws IOException {
        if (!Files.isDirectory(dir.resolve(DataSync.BACKUP_DIR))) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir.resolve(DataSync.BACKUP_DIR))) {
            return s.toList();
        }
    }

    static OnlineService onlineFor(GameData data, Path dir, SocketClient socket, DataSync sync) {
        OnlineService o = new OnlineService(data, socket, new LeaderboardCache(dir.resolve(LeaderboardCache.FILE_NAME)),
                new PersonalHistory(dir.resolve(PersonalHistory.FILE_NAME)));
        o.enableDataSync(sync);
        return o;
    }

    /** 記錄 OnlineService 的資料同步通知。 */
    static final class Events implements OnlineService.DataSyncListener {
        final List<DataSyncStatus> statuses = new ArrayList<>();
        final AtomicInteger modified = new AtomicInteger();
        final AtomicReference<DataSync.Applied> applied = new AtomicReference<>();
        final AtomicReference<String> failed = new AtomicReference<>();

        @Override
        public synchronized void statusChanged(DataSyncStatus status) {
            statuses.add(status);
        }

        @Override
        public void modifiedDetected(DataSync.Check check) {
            modified.incrementAndGet();
        }

        @Override
        public void dataUpdated(DataSync.Applied a) {
            applied.set(a);
        }

        @Override
        public void syncFailed(String message) {
            failed.set(message);
        }
    }

    // ------------------------------------------------------------------
    static void fingerprints() throws IOException {
        checker.section("[指紋（正規化 JSON 的 SHA-256）]");
        String lf = read(TestEnv.REAL_DATA.resolve("cards.json")).replace("\r\n", "\n");
        String crlf = lf.replace("\n", "\r\n");
        String squeezed = data.Json.writeCompact(data.Json.parse(lf));
        check(DataFingerprint.ofText(lf).equals(DataFingerprint.ofText(crlf)), "CRLF 與 LF 版本的指紋相同");
        check(DataFingerprint.ofText(lf).equals(DataFingerprint.ofText(squeezed)), "縮排 / 空白不同，指紋相同");
        String changed = lf.replaceFirst("\"cost\": 1", "\"cost\": 2");
        check(!changed.equals(lf) && !DataFingerprint.ofText(changed).equals(DataFingerprint.ofText(lf)), "改一個數值，指紋就不同");
        GameData d = DataLoader.load(TestEnv.REAL_DATA);
        check(d.fingerprint().length() == 64 && d.fileFingerprints().keySet().stream().toList().equals(DataFingerprint.FILES)
                && d.fingerprint().equals(DataFingerprint.overall(d.fileFingerprints())), "整體指紋 = 三個檔案指紋（固定順序）的 SHA-256");
    }

    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void protocol() throws Exception {
        checker.section("[manifest / fetch_file]");
        Path store = newStore();
        try (GameServer server = startServer(store, 1000)) {
            SocketClient c = clientFor(server);
            Map<String, Object> m = c.request(Protocol.request(Protocol.OP_MANIFEST));
            List<Object> files = (List<Object>) m.get("files");
            GameDataRepository.Snapshot snap = server.repository().current();
            check(Long.valueOf(data.GameVersion.RULES_VERSION).equals(m.get("rulesVersion")) && snap.version().equals(m.get("version"))
                            && files.size() == 3 && files.stream().map(f -> ((Map<?, ?>) f).get("name")).toList().equals(DataFingerprint.FILES),
                    "manifest：規則版本、整體版本與 3 個檔案（名稱、指紋、大小）");
            Map<String, Object> f = c.request(fetch("cards.json"));
            String content = (String) f.get("content");
            check(DataFingerprint.ofText(content).equals(f.get("hash")) && f.get("hash").equals(((Map<?, ?>) files.get(0)).get("hash"))
                            && ((Number) ((Map<?, ?>) files.get(0)).get("size")).longValue() == content.getBytes(StandardCharsets.UTF_8).length,
                    "fetch_file cards.json：內容指紋 = manifest 指紋，大小相符");
            String abs = store.resolve("gamedata").resolve("cards.json").toAbsolutePath().toString();
            for (Object bad : new Object[]{"../player_save.json", "cards.json/../x", abs, "leaderboard.json", "cloud_saves.json",
                    "../leaderboard.json", "", 5L, null}) {
                check(call(c, fetch(bad)).equals("forbidden_file"), "fetch_file " + (bad == null ? "null" : "\"" + bad + "\"") + " -> forbidden_file");
            }
        }
        try (GameServer server = startServer(newStore(), 3)) {
            SocketClient c = clientFor(server);
            String a = call(c, Protocol.request(Protocol.OP_MANIFEST));
            String b = call(c, fetch("levels.json"));
            Map<String, Object> top = Protocol.request(Protocol.OP_TOP);
            top.put("levelId", "level_1");
            String t = call(c, top);
            String d = call(c, Protocol.request(Protocol.OP_MANIFEST));
            check(a.equals("ok") && b.equals("ok") && t.equals("ok") && d.equals("rate_limited"),
                    "manifest、fetch_file、top 共用查詢限流器（上限 3 次時第 4 次 -> rate_limited）");
        }
    }

    // ------------------------------------------------------------------
    static void statuses() throws Exception {
        checker.section("[資料狀態]");
        try (GameServer server = startServer(newStore(), 1000)) {
            Path dir = TestEnv.cleanDataDir();
            DataSync sync = new DataSync(clientFor(server), dir);
            check(sync.readSyncState() == null, "（前提）乾淨的 Client 沒有 sync_state.json");
            DataSync.Check ok = sync.check();
            check(ok.status() == DataSyncStatus.OFFICIAL && ok.differing().isEmpty(), "本機 = Server -> OFFICIAL");
            check(sync.readSyncState() != null && sync.readSyncState().equals(server.repository().current().fileHashes()),
                    "確認是官方版本後寫入 sync_state.json（之後才分得出「舊」與「被改過」）");
            for (String f : DataFingerprint.FILES) {
                Files.writeString(dir.resolve(f), read(dir.resolve(f)).replace("\r\n", "\n").replace("\n", "\r\n"), StandardCharsets.UTF_8);
            }
            check(sync.check().status() == DataSyncStatus.OFFICIAL, "本機檔案換成 CRLF -> 仍是 OFFICIAL（不會被誤判成本機修改）");

            Path old = TestEnv.cleanDataDir();
            String before = read(old.resolve("cards.json"));
            DataSync oldClient = new DataSync(clientFor(server), old, data.GameVersion.RULES_VERSION + 1);
            DataSync.Check outdated = oldClient.check();
            check(outdated.status() == DataSyncStatus.CLIENT_OUTDATED && outdated.message().contains("更新"),
                    "規則版本不同 -> CLIENT_OUTDATED（" + outdated.message() + "）");
            GameData d = DataLoader.load(old);
            OnlineService online = onlineFor(d, old, clientFor(server), oldClient);
            online.syncPending(DataLoader.loadSave(d, old).save());
            online.awaitIdle(5000);
            check(online.dataStatus() == DataSyncStatus.CLIENT_OUTDATED && OnlineService.CLIENT_OUTDATED_NOTE.equals(online.localOnlyReason()),
                    "CLIENT_OUTDATED 時正式關卡成績記為 LOCAL_ONLY（" + online.localOnlyReason() + "）");
            check(read(old.resolve("cards.json")).equals(before) && !Files.exists(old.resolve(DataSync.SYNC_STATE_FILE))
                            && !Files.exists(old.resolve(DataSync.STAGING_DIR)), "CLIENT_OUTDATED 時不下載、不改動任何檔案");
            online.close();
        }
        Path dir = TestEnv.cleanDataDir();
        DataSync offline = new DataSync(new SocketClient(new ServerEndpoint("127.0.0.1", 1), 300, 300), dir);
        GameData d = DataLoader.load(dir);
        OnlineService online = onlineFor(d, dir, new SocketClient(new ServerEndpoint("127.0.0.1", 1), 300, 300), offline);
        online.syncPending(DataLoader.loadSave(d, dir).save());
        online.awaitIdle(5000);
        check(online.dataStatus() == DataSyncStatus.UNVERIFIED && online.localOnlyReason() == null,
                "連不上 Server -> UNVERIFIED，照常遊玩，成績留待之後補傳（不標記為 LOCAL_ONLY）");
        online.close();
    }

    // ------------------------------------------------------------------
    static void updates() throws Exception {
        checker.section("[OUTDATED 自動更新 / MODIFIED 選擇 / 竄改的下載]");
        Path store = newStore();
        Path gd = store.resolve("gamedata");
        try (GameServer server = startServer(store, 1000)) {
            // --- OUTDATED：本機 = sync_state，只是舊
            Path dir = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir).check();                    // 寫入 sync_state（目前的官方版本）
            editCard(gd, "light_slash", 3);
            check(server.repository().reload().changed(), "（前提）Server 改了 light_slash 的費用並重新載入");
            GameData d = DataLoader.load(dir);
            Events ev = new Events();
            OnlineService online = onlineFor(d, dir, clientFor(server), new DataSync(clientFor(server), dir));
            online.setDataSyncListener(ev);
            online.syncPending(DataLoader.loadSave(d, dir).save());
            online.awaitIdle(5000);
            DataSync.Applied a = ev.applied.get();
            check(ev.statuses.contains(DataSyncStatus.OUTDATED) && online.dataStatus() == DataSyncStatus.OFFICIAL && a != null
                            && a.updatedFiles().equals(List.of("cards.json")), "OUTDATED -> 自動下載不一致的檔案（只有 cards.json）並套用，狀態變成 OFFICIAL");
            check(a != null && a.data().card("light_slash").cost() == 3 && online.data() == a.data()
                            && DataLoader.load(dir).fingerprint().equals(server.repository().current().version()),
                    "本機檔案已換成新版本（light_slash 費用 3），OnlineService 也換成新資料");
            check(noBackups(dir) && !Files.exists(dir.resolve(DataSync.STAGING_DIR)) && ev.modified.get() == 0,
                    "自動更新不備份、不詢問，暫存資料夾已清除");
            check(new DataSync(clientFor(server), dir).readSyncState().equals(server.repository().current().fileHashes()),
                    "sync_state.json 更新為新的官方版本");
            online.close();

            // --- MODIFIED：本機自己改過（和 sync_state 不同）-> 保留
            Path mod = TestEnv.cleanDataDir();
            editCard(mod, "guard_block", 0);                                 // 沒有 sync_state，又和 Server 不同
            GameData md = DataLoader.load(mod);
            Events ev2 = new Events();
            OnlineService o2 = onlineFor(md, mod, clientFor(server), new DataSync(clientFor(server), mod));
            o2.setDataSyncListener(ev2);
            o2.syncPending(DataLoader.loadSave(md, mod).save());
            o2.awaitIdle(5000);
            check(o2.dataStatus() == DataSyncStatus.MODIFIED && ev2.modified.get() == 1 && ev2.applied.get() == null,
                    "本機修改過 -> MODIFIED，請玩家選擇，不自動覆蓋");
            o2.chooseKeepLocal();
            o2.checkDataAsync();
            o2.awaitIdle(5000);
            check(ev2.modified.get() == 1 && OnlineService.MODIFIED_NOTE.equals(o2.localOnlyReason())
                            && DataLoader.load(mod).card("guard_block").cost() == 0,
                    "選擇保留：本次執行期間不再詢問，本機資料不變，成績記為 LOCAL_ONLY（" + o2.localOnlyReason() + "）");
            // --- 同一份資料改選同步 -> 先備份
            String modifiedCards = read(mod.resolve("cards.json"));
            o2.chooseSyncOfficial();
            o2.awaitIdle(5000);
            o2.chooseSyncOfficial();                                          // keepLocal 已重設，但 lastCheck 是 OFFICIAL，不會再下載一次
            o2.awaitIdle(5000);
            List<Path> bk = backups(mod);
            check(bk.size() == 1 && read(bk.get(0).resolve("cards.json")).equals(modifiedCards)
                            && Files.exists(bk.get(0).resolve("characters.json")) && Files.exists(bk.get(0).resolve("levels.json")),
                    "選擇同步：先把目前 3 個檔案備份到 backup/" + (bk.isEmpty() ? "?" : bk.get(0).getFileName()) + "/");
            check(o2.dataStatus() == DataSyncStatus.OFFICIAL && o2.localOnlyReason() == null
                            && DataLoader.load(mod).fingerprint().equals(server.repository().current().version()),
                    "同步後本機 = 官方版本，成績恢復上傳");
            o2.close();

            // --- 下載內容被竄改：指紋不符 -> 重試 1 次 -> 放棄，保留舊檔
            Path victim = TestEnv.cleanDataDir();
            editCard(victim, "light_slash", 1);
            // 讓 sync_state 等於「本機目前的指紋」：模擬沒被改過、只是舊的 Client
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("version", "old");
            state.put("files", new LinkedHashMap<String, Object>(new DataSync(clientFor(server), victim).localHashes()));
            JsonFiles.write(victim.resolve(DataSync.SYNC_STATE_FILE), state);
            String victimCards = read(victim.resolve("cards.json"));
            AtomicInteger fetches = new AtomicInteger();
            SocketClient evil = new SocketClient(new ServerEndpoint("127.0.0.1", server.getPort()), 700, 5000) {
                @Override
                public Map<String, Object> request(Map<String, Object> request) throws IOException {
                    Map<String, Object> res = super.request(request);
                    if (Protocol.OP_FETCH_FILE.equals(request.get("op"))) {
                        fetches.incrementAndGet();
                        res.put("content", ((String) res.get("content")).replaceFirst("\"cost\": 3", "\"cost\": 0"));
                    }
                    return res;
                }
            };
            GameData vd = DataLoader.load(victim);
            Events ev3 = new Events();
            OnlineService o3 = onlineFor(vd, victim, evil, new DataSync(evil, victim));
            o3.setDataSyncListener(ev3);
            o3.syncPending(DataLoader.loadSave(vd, victim).save());
            o3.awaitIdle(5000);
            check(ev3.statuses.contains(DataSyncStatus.OUTDATED) && ev3.failed.get() != null && ev3.failed.get().contains("指紋")
                            && fetches.get() == 2, "下載內容被竄改：指紋不符 -> 重試 1 次後放棄（" + ev3.failed.get() + "）");
            check(read(victim.resolve("cards.json")).equals(victimCards) && ev3.applied.get() == null
                            && !Files.exists(victim.resolve(DataSync.STAGING_DIR)) && o3.data() == vd,
                    "放棄同步時本機檔案與遊戲資料維持原樣，暫存資料夾已清除");
            o3.close();
        }
    }

    // ------------------------------------------------------------------
    static void serverVersions() throws Exception {
        checker.section("[Server 資料版本]");
        Path store = newStore();
        Path gd = store.resolve("gamedata");
        try (GameServer server = startServer(store, 1000)) {
            GameDataRepository repo = server.repository();
            String v1 = repo.current().version();
            String good = read(gd.resolve("cards.json"));
            Files.writeString(gd.resolve("cards.json"), good.replaceFirst("\"dice\"", "\"dyce\""), StandardCharsets.UTF_8);
            GameDataRepository.ReloadResult bad = repo.reload();
            check(!bad.ok() && repo.current().version().equals(v1) && !bad.message().isEmpty(),
                    "Server 新資料不合法 -> reload() 失敗並維持舊版（" + bad.message() + "）");
            Files.writeString(gd.resolve("cards.json"), "{ 壞掉", StandardCharsets.UTF_8);
            check(!repo.reload().ok() && repo.current().version().equals(v1), "不是合法 JSON -> reload() 失敗並維持舊版");
            Files.writeString(gd.resolve("cards.json"), good, StandardCharsets.UTF_8);

            // 用 v1 錄一場會贏的重播，Server 換成 v2 之後再補傳
            GameData d1 = repo.current().data();
            TestEnv.Winning w = TestEnv.winningReplay(d1, "level_1");
            @SuppressWarnings("unchecked")
            Map<String, Object> levels = (Map<String, Object>) JsonFiles.read(gd.resolve("levels.json"));
            @SuppressWarnings("unchecked")
            Map<String, Object> l4 = (Map<String, Object>) ((List<Object>) levels.get("levels")).get(3);
            l4.put("name", "木偶軍團（改）");
            JsonFiles.write(gd.resolve("levels.json"), levels);
            GameDataRepository.ReloadResult r2 = repo.reload();
            String v2 = repo.current().version();
            check(r2.ok() && r2.changed() && !v2.equals(v1) && repo.retainedVersions().size() == 2
                            && repo.retainedVersions().stream().allMatch(n -> n.startsWith("r" + data.GameVersion.RULES_VERSION + "_")),
                    "重新載入成功 -> 新版本，gamedata_versions/ 保留兩個版本（r<規則版本>_<指紋前16碼>）");
            PlayerSave p = d1.newPlayerSave(new Random(77)).withName("Late");
            Map<String, Object> req = Protocol.request(Protocol.OP_SUBMIT);
            req.put("pv", 2L);
            req.put("code", p.transferCode());
            req.put("entry", LeaderboardCodec.toJson(w.entry("Late", p.playerTag()), false));
            req.put("replay", ReplayCodec.toJson(w.replay()));
            String res = call(clientFor(server), req);
            LeaderboardEntry row = server.leaderboard().entries("level_1").stream().filter(e -> e.playerName().equals("Late"))
                    .findFirst().orElse(null);
            check(res.equals("ok") && row != null && row.verified() && row.dataVersion().equals(v1),
                    "補傳 dataVersion 是保留中舊版本的紀錄 -> 用舊版本重播，驗證通過");
            Replay unknown = new Replay(1, 1, w.replay().seed(), "f".repeat(64), w.replay().turns());
            req.put("replay", ReplayCodec.toJson(unknown));
            check(call(clientFor(server), req).equals("data_version_unknown"), "不在保留範圍內的版本 -> data_version_unknown");
            // 保留上限：再換 KEEP_VERSIONS - 1 個版本（共 KEEP_VERSIONS + 1 個），最舊的 v1 被刪除，v2 還在
            for (int i = 0; i < GameDataRepository.KEEP_VERSIONS - 1; i++) {
                l4.put("name", "木偶軍團 v" + (i + 3));
                JsonFiles.write(gd.resolve("levels.json"), levels);
                repo.reload();
            }
            check(repo.retainedVersions().size() == GameDataRepository.KEEP_VERSIONS && repo.forVersion(v1).isEmpty()
                            && repo.forVersion(v2).isPresent(), "只保留最近 " + GameDataRepository.KEEP_VERSIONS + " 個版本，更舊的刪除（v1 -> data_version_unknown）");
        }
    }

    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void softRestart() throws Exception {
        checker.section("[GUI 軟重啟（不關視窗）]");
        Path store = newStore();
        Path gd = store.resolve("gamedata");
        try (GameServer server = startServer(store, 1000)) {
            Path dir = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir).check();                   // 官方版本，寫入 sync_state
            GameData d = DataLoader.load(dir);
            PlayerSave cleared = d.clearLevel(DataLoader.loadSave(d, dir).save(), d.level("level_1"));
            DataLoader.writeSave(cleared, dir);
            OnlineService online = onlineFor(d, dir, clientFor(server), new DataSync(clientFor(server), dir));
            AtomicReference<AppFactory.App> ref = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ref.set(AppFactory.create(d, dir, cleared, online));
                ref.get().controller().showMainMenu();
            });
            AppFactory.App app = ref.get();
            online.syncPending(cleared);
            online.awaitIdle(5000);
            flushEdt();
            check(app.main().dataLabel().getText().equals("資料：官方版本"), "主畫面顯示「" + app.main().dataLabel().getText() + "」");

            // Server：在已通關的 level_1 加入角色獎勵「弓手」，並改一張卡的費用
            Map<String, Object> chars = (Map<String, Object>) JsonFiles.read(gd.resolve("characters.json"));
            Map<String, Object> archer = new LinkedHashMap<>();
            archer.put("id", "archer");
            archer.put("name", "弓手");
            archer.put("hp", 24L);
            archer.put("speedMin", 3L);
            archer.put("speedMax", 6L);
            archer.put("diceCount", 2L);
            ((List<Object>) chars.get("players")).add(archer);
            JsonFiles.write(gd.resolve("characters.json"), chars);
            Map<String, Object> levels = (Map<String, Object>) JsonFiles.read(gd.resolve("levels.json"));
            ((Map<String, Object>) ((List<Object>) levels.get("levels")).get(0)).put("rewardCharacterIds", new ArrayList<>(List.of("archer")));
            JsonFiles.write(gd.resolve("levels.json"), levels);
            editCard(gd, "light_slash", 2);
            check(server.repository().reload().changed(), "（前提）Server 重新載入新資料");

            // 不是安全時機（在隊伍整備畫面）-> 先等待
            SwingUtilities.invokeAndWait(() -> app.controller().showDeckBuild());
            online.checkDataAsync();                                         // 模擬「從離線恢復連線」時的重新檢查
            online.awaitIdle(5000);
            flushEdt();
            check(app.controller().hasPendingData() && app.controller().dataReloads() == 0
                            && app.controller().data() == d && app.root().currentScene().equals(AppRoot.DECK),
                    "在隊伍整備畫面時不打斷玩家：新資料先記為等待中");
            SwingUtilities.invokeAndWait(() -> app.controller().showMainMenu());
            flushEdt();
            GameData now = app.controller().data();
            check(app.controller().dataReloads() == 1 && !app.controller().hasPendingData() && now != d
                            && now.card("light_slash").cost() == 2 && online.data() == now,
                    "回到主畫面時套用：AppController 與 OnlineService 都換成新資料（light_slash 費用 2）");
            check(app.root().scene(AppRoot.MAIN) != app.main() && app.root().scene(AppRoot.MAIN) instanceof MainMenuScene
                            && app.root().currentScene().equals(AppRoot.MAIN), "所有場景用新資料重建，回到原本的主畫面（視窗沒有關閉）");
            check(app.root().topOverlay() instanceof MessageOverlay && labels(app.root().topOverlay()).contains("遊戲資料已更新"),
                    "顯示「遊戲資料已更新」");
            check(app.controller().save().isCharacterUnlocked("archer") && app.controller().save().decks().containsKey("archer")
                            && DataLoader.loadSave(now, dir).save().isCharacterUnlocked("archer"),
                    "在已通關的關卡加入角色獎勵 -> 同步後自動獲得弓手（並寫入存檔）");
            MainMenuScene main = (MainMenuScene) app.root().scene(AppRoot.MAIN);
            check(main.dataLabel().getText().equals("資料：官方版本"), "新的主畫面顯示資料狀態「" + main.dataLabel().getText() + "」");

            // 玩家自己改了本機檔案 -> 重新檢查時跳出選擇（純文字按鈕）
            SwingUtilities.invokeAndWait(() -> app.root().closeAllOverlays());
            editCard(dir, "guard_block", 0);
            online.checkDataAsync();
            online.awaitIdle(5000);
            flushEdt();
            check(app.root().topOverlay() instanceof gui.scene.ChoiceOverlay choice && choice.button("同步官方資料") != null
                            && choice.button("保留本機資料") != null && main.dataLabel().getText().equals("資料：本機修改（不上榜）"),
                    "MODIFIED -> 跳出「同步官方資料 / 保留本機資料」選擇，主畫面顯示「資料：本機修改（不上榜）」");
            SwingUtilities.invokeAndWait(() -> Checker.click(((gui.scene.ChoiceOverlay) app.root().topOverlay()).button("保留本機資料")));
            check(app.root().overlayCount() == 0 && online.isKeepingLocalData()
                            && OnlineService.MODIFIED_NOTE.equals(online.localOnlyReason()), "選擇保留本機資料 -> 這段期間成績記為 LOCAL_ONLY");
            online.close();
        }
    }

    // ------------------------------------------------------------------
    // 每個回應附上 dataVersion，線上的 Client 不必重開就能更新
    // ------------------------------------------------------------------
    static void liveVersionNotice() throws Exception {
        checker.section("[線上的 Client 發現資料更新（每個回應都附 dataVersion）]");
        Path store = newStore();
        Path gd = store.resolve("gamedata");
        try (GameServer server = startServer(store, 1000)) {
            SocketClient probe = clientFor(server);
            List<String> seen = new ArrayList<>();
            probe.setDataVersionObserver(seen::add);
            Map<String, Object> top = Protocol.request(Protocol.OP_TOP);
            top.put("levelId", "level_1");
            probe.request(top);
            call(probe, fetch("../player_save.json"));
            String v1 = server.repository().current().version();
            check(seen.size() == 2 && seen.stream().allMatch(v1::equals), "成功與失敗的回應都附上目前的 dataVersion");

            Path dir = TestEnv.cleanDataDir();
            GameData d = DataLoader.load(dir);
            SocketClient socket = clientFor(server);
            Events ev = new Events();
            OnlineService online = onlineFor(d, dir, socket, new DataSync(socket, dir));
            online.setDataSyncListener(ev);
            PlayerSave save = DataLoader.loadSave(d, dir).save();
            online.syncPending(save);
            online.awaitIdle(5000);
            check(online.dataStatus() == DataSyncStatus.OFFICIAL, "（前提）Client 啟動時是官方版本");
            int checksBefore = ev.statuses.size();
            online.fetchBoard("level_1", save, 10);                         // 一般的往來，不會重複觸發同步
            online.awaitIdle(5000);
            check(ev.statuses.size() == checksBefore, "版本沒變時，一般請求不會觸發同步");

            editCard(gd, "light_slash", 4);
            check(server.repository().reload().changed(), "（前提）Server 改資料並重新載入（Client 一直在線上、沒有重開）");
            online.fetchBoard("level_1", save, 10);                         // 玩家只是看了一下排行榜
            online.awaitIdle(5000);
            online.awaitIdle(5000);
            DataSync.Applied a = ev.applied.get();
            check(a != null && a.data().card("light_slash").cost() == 4 && online.dataStatus() == DataSyncStatus.OFFICIAL
                            && DataLoader.load(dir).fingerprint().equals(server.repository().current().version()),
                    "下一次和 Server 往來（查排行榜）時發現新版本，背景自動同步，不必重開 Client");
            online.close();
        }
    }

    // ------------------------------------------------------------------
    static void boardRateLimited() throws Exception {
        checker.section("[排行榜查詢被限流 -> 顯示快取並標示「暫時無法更新」]");
        Path store = newStore();
        try (GameServer server = startServer(store, 2)) {                  // 每分鐘只能查 2 次
            Path dir = TestEnv.cleanDataDir();
            GameData d = DataLoader.load(dir);
            PlayerSave save = DataLoader.loadSave(d, dir).save();
            OnlineService plain = new OnlineService(d, clientFor(server), new LeaderboardCache(dir.resolve(LeaderboardCache.FILE_NAME)),
                    new PersonalHistory(dir.resolve(PersonalHistory.FILE_NAME)));
            OnlineService.BoardResult first = plain.fetchBoard("level_1", save, 10);
            check(!first.offline() && !first.stale() && first.board().top().size() == 2, "第一次查詢成功（寫入快取）");
            AtomicReference<AppFactory.App> ref = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ref.set(AppFactory.create(d, dir, save, plain));
                ref.get().controller().showMainMenu();
            });
            AppFactory.App app = ref.get();
            SwingUtilities.invokeAndWait(() -> app.controller().showLevelSelect());   // 第 2 次查詢（還在額度內）
            plain.awaitIdle(5000);
            flushEdt();
            SwingUtilities.invokeAndWait(() -> Checker.click(app.levels().globalTab()));   // 第 3 次：被限流
            plain.awaitIdle(5000);
            flushEdt();
            gui.scene.LevelSelectScene levels = (gui.scene.LevelSelectScene) app.root().scene(AppRoot.LEVELS);
            check(levels.isStale() && !levels.isOffline() && levels.boardTitleLabel().getText().contains("暫時無法更新")
                            && labels(levels.boardPanel()).contains("Alice#1024"),
                    "選關畫面收到 rate_limited：顯示快取的榜單，標題「" + levels.boardTitleLabel().getText().trim() + "」，不是錯誤也不是離線");
            check(app.root().overlayCount() == 0 && plain.status() != OnlineService.CloudStatus.OFFLINE, "沒有錯誤訊息、沒有卡住，連線狀態也沒被改成離線");
            plain.close();
        }
    }

    // ------------------------------------------------------------------
    // 功能一：Client 手動完整性驗證
    // ------------------------------------------------------------------
    static DataSync offlineSync(Path dir) {
        return new DataSync(new SocketClient(new ServerEndpoint("127.0.0.1", 1), 300, 300), dir);
    }

    static void integrity() throws Exception {
        checker.section("[檢查遊戲資料：DataIntegrity]");
        Path store = newStore();
        try (GameServer server = startServer(store, 1000)) {
            Path dir = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir).check();                   // 寫入 sync_state（官方版本）
            net.DataIntegrity.Report clean = net.DataIntegrity.check(dir, offlineSync(dir));
            check(!clean.online() && clean.allConsistent() && clean.conclusion().contains("一致") && !clean.repairable(),
                    "離線、檔案沒被動過：三個檔案都「一致」（和上次同步的官方版本相同）");
            net.DataIntegrity.Report onlineClean = net.DataIntegrity.check(dir, new DataSync(clientFor(server), dir));
            check(onlineClean.online() && onlineClean.allConsistent() && onlineClean.conclusion().equals("全部一致，可上傳成績")
                    && !onlineClean.repairable(), "連線、全部一致 ->「全部一致，可上傳成績」，修復不能按");

            editCard(dir, "guard_block", 0);
            String broken = "{ \"levels\": [ 壞掉";
            Files.writeString(dir.resolve("levels.json"), broken, StandardCharsets.UTF_8);
            net.DataIntegrity.Report off = net.DataIntegrity.check(dir, offlineSync(dir));
            check(off.file("cards.json").state() == net.DataIntegrity.FileState.MODIFIED
                            && off.file("levels.json").state() == net.DataIntegrity.FileState.CORRUPT
                            && off.file("levels.json").detail().contains("JSON")
                            && off.file("characters.json").state() == net.DataIntegrity.FileState.CONSISTENT,
                    "離線也能偵測：cards.json 已修改、levels.json 損毀、characters.json 一致");
            check(!off.repairable() && !off.canUpload() && off.conclusion().contains("連上伺服器後可以修復"),
                    "離線時不能修復（" + off.conclusion() + "）");
            Files.delete(dir.resolve("characters.json"));
            net.DataIntegrity.Report missing = net.DataIntegrity.check(dir, offlineSync(dir));
            check(missing.file("characters.json").state() == net.DataIntegrity.FileState.MISSING, "刪掉的檔案 ->「缺少」");

            net.DataIntegrity.Report on = net.DataIntegrity.check(dir, new DataSync(clientFor(server), dir));
            check(on.online() && on.repairable() && on.problemFiles().equals(DataFingerprint.FILES),
                    "連線時：三個檔案都有問題，「修復」可以按");
            DataSync.Applied fixed = new DataSync(clientFor(server), dir).repair(on, null);
            List<Path> bk = backups(dir);
            check(fixed.updatedFiles().equals(DataFingerprint.FILES) && bk.size() == 1
                            && read(bk.get(0).resolve("levels.json")).equals(broken) && !Files.exists(bk.get(0).resolve("characters.json")),
                    "修復前先備份到 backup/" + (bk.isEmpty() ? "?" : bk.get(0).getFileName()) + "/（損毀的檔案原樣保留，缺少的檔案沒有可備份的）");
            check(net.DataIntegrity.check(dir, new DataSync(clientFor(server), dir)).allConsistent()
                    && DataLoader.load(dir).fingerprint().equals(server.repository().current().version()), "修復後全部一致");

            // 版本較舊：沒被改過，但伺服器有新版 -> 只下載那一個檔案
            editCard(store.resolve("gamedata"), "light_slash", 3);
            server.repository().reload();
            net.DataIntegrity.Report old = net.DataIntegrity.check(dir, new DataSync(clientFor(server), dir));
            check(old.file("cards.json").state() == net.DataIntegrity.FileState.OUTDATED && old.problemFiles().equals(List.of("cards.json"))
                    && old.canUpload() && old.repairable(), "沒被改過、伺服器有新版 ->「版本較舊」，只有這個檔案要下載");
            DataSync.Applied fixed2 = new DataSync(clientFor(server), dir).repair(old, null);
            check(fixed2.updatedFiles().equals(List.of("cards.json")) && backups(dir).size() == 2, "修復只下載有問題的檔案，同樣先備份");
        }
    }

    /** 引用錯誤不算在「報錯的檔案」頭上；「內容不正確」與「損毀」分開；backup/ 只保留最近 10 份。 */
    @SuppressWarnings("unchecked")
    static void integrityLabels() throws Exception {
        checker.section("[檢查遊戲資料：引用錯誤的歸屬與備份數量]");
        Path store = newStore();
        try (GameServer server = startServer(store, 1000)) {
            Path dir = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir).check();
            // 在 cards.json 刪掉 swift_stab：報錯的是引用它的 levels.json（關卡獎勵），但 levels.json 根本沒被改
            Map<String, Object> cards = (Map<String, Object>) JsonFiles.read(dir.resolve("cards.json"));
            ((List<Object>) cards.get("cards")).removeIf(o -> "swift_stab".equals(((Map<?, ?>) o).get("id")));
            JsonFiles.write(dir.resolve("cards.json"), cards);
            for (boolean online : new boolean[]{true, false}) {
                net.DataIntegrity.Report r = net.DataIntegrity.check(dir, online ? new DataSync(clientFor(server), dir) : offlineSync(dir));
                check(r.file("levels.json").state() == net.DataIntegrity.FileState.CONSISTENT
                                && r.file("cards.json").state() == net.DataIntegrity.FileState.MODIFIED
                                && r.crossError() != null && r.crossError().startsWith("levels.json") && r.conclusion().contains("swift_stab"),
                        (online ? "連線" : "離線") + "：被引用的卡被刪掉 -> levels.json「一致」、cards.json「已修改」，引用錯誤寫在結論（"
                                + r.conclusion() + "）");
            }
            net.DataIntegrity.Report fixable = net.DataIntegrity.check(dir, new DataSync(clientFor(server), dir));
            check(fixable.repairable() && fixable.problemFiles().equals(List.of("cards.json")), "修復只需要下載真正被改的 cards.json");

            // 報錯的檔案自己也被改過 ->「內容不正確」（不是「損毀」）
            Path dir2 = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir2).check();
            Map<String, Object> chars = (Map<String, Object>) JsonFiles.read(dir2.resolve("characters.json"));
            ((List<Object>) chars.get("defaultDeck")).set(0, "no_such_card");
            JsonFiles.write(dir2.resolve("characters.json"), chars);
            net.DataIntegrity.Report r2 = net.DataIntegrity.check(dir2, new DataSync(clientFor(server), dir2));
            check(r2.file("characters.json").state() == net.DataIntegrity.FileState.INVALID
                            && r2.file("characters.json").state().label().equals("內容不正確")
                            && r2.file("characters.json").detail().contains("no_such_card")
                            && r2.file("cards.json").state() == net.DataIntegrity.FileState.CONSISTENT,
                    "報錯的檔案自己也被改過 ->「內容不正確」（和讀不了的「損毀」分開）");

            // backup/ 只保留最近 10 份
            for (int i = 0; i < 12; i++) {
                Files.createDirectories(dir2.resolve("backup").resolve(String.format("20200101-0000%02d", i)));
            }
            Files.createDirectories(dir2.resolve("backup").resolve("20200101-000011-2"));
            new DataSync(clientFor(server), dir2).repair(r2, null);
            List<String> names = backups(dir2).stream().map(p -> p.getFileName().toString()).sorted().toList();
            check(names.size() == DataSync.KEEP_BACKUPS && !names.contains("20200101-000000") && names.contains("20200101-000011-2")
                            && names.get(names.size() - 1).startsWith(java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)),
                    "備份資料夾只保留最近 " + DataSync.KEEP_BACKUPS + " 份（最舊的刪除，剛建立的保留）");
        }
    }

    static void integrityGui() throws Exception {
        checker.section("[檢查遊戲資料：主畫面按鈕與結果面板]");
        Path store = newStore();
        try (GameServer server = startServer(store, 1000)) {
            // 離線：修復不能按
            Path dir = TestEnv.cleanDataDir();
            new DataSync(clientFor(server), dir).check();
            editCard(dir, "guard_block", 0);
            GameData d = DataLoader.load(dir);
            PlayerSave save = DataLoader.loadSave(d, dir).save();
            SocketClient dead = new SocketClient(new ServerEndpoint("127.0.0.1", 1), 300, 300);
            OnlineService off = onlineFor(d, dir, dead, new DataSync(dead, dir));
            AppFactory.App app = createApp(d, dir, save, off);
            SwingUtilities.invokeAndWait(() -> app.controller().showLevelSelect());
            SwingUtilities.invokeAndWait(() -> app.controller().showIntegrityCheck());
            check(app.root().overlayCount() == 0, "「檢查遊戲資料」只在主畫面能開（選關畫面呼叫無效）");
            SwingUtilities.invokeAndWait(() -> app.controller().showMainMenu());
            off.awaitIdle(5000);
            flushEdt();
            SwingUtilities.invokeAndWait(() -> Checker.click(app.main().integrityButton()));
            off.awaitIdle(5000);
            flushEdt();
            gui.scene.IntegrityOverlay ov = (gui.scene.IntegrityOverlay) app.root().topOverlay();
            check(ov.report() != null && !ov.report().online() && ov.report().file("cards.json").state() == net.DataIntegrity.FileState.MODIFIED
                            && !ov.repairButton().isEnabled() && ov.conclusionText().contains("成績不會上傳"),
                    "離線：表格顯示 cards.json「已修改」，結論「" + ov.conclusionText() + "」，「修復」按鈕不能按");
            SwingUtilities.invokeAndWait(() -> Checker.click(ov.closeButton()));
            check(app.root().overlayCount() == 0 && DataLoader.load(dir).card("guard_block").cost() == 0, "「關閉」不做任何變更");
            off.close();

            // 連線：修復 -> 備份、下載、熱重載
            OnlineService on = onlineFor(d, dir, clientFor(server), new DataSync(clientFor(server), dir));
            AppFactory.App app2 = createApp(d, dir, save, on);
            SwingUtilities.invokeAndWait(() -> Checker.click(app2.main().integrityButton()));
            on.awaitIdle(5000);
            flushEdt();
            gui.scene.IntegrityOverlay ov2 = (gui.scene.IntegrityOverlay) app2.root().topOverlay();
            check(ov2.report().online() && ov2.repairButton().isEnabled(), "連線且有問題：「修復」可以按");
            SwingUtilities.invokeAndWait(() -> Checker.click(ov2.repairButton()));
            on.awaitIdle(5000);
            flushEdt();
            check(!(app2.root().topOverlay() instanceof gui.scene.IntegrityOverlay) && app2.root().topOverlay() instanceof MessageOverlay
                            && labels(app2.root().topOverlay()).contains("已修復：cards.json"),
                    "修復成功：關閉檢查面板，熱重載並顯示「已修復：cards.json（原本的檔案備份在 backup/…）」");
            check(app2.controller().data().card("guard_block").cost() != 0 && backups(dir).size() == 1
                    && on.dataStatus() == DataSyncStatus.OFFICIAL, "遊戲資料換回官方版本，已備份，狀態變成官方版本");
            on.close();
        }
    }

    static AppFactory.App createApp(GameData d, Path dir, PlayerSave save, OnlineService online) throws Exception {
        AtomicReference<AppFactory.App> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            ref.set(AppFactory.create(d, dir, save, online));
            ref.get().controller().showMainMenu();
        });
        return ref.get();
    }

    // ------------------------------------------------------------------
    static void startupRecovery() throws Exception {
        checker.section("[啟動時本機檔案損毀]");
        final class StubUi implements gui.StartupRecovery.Ui {
            String offered;
            String fatal;
            final boolean accept;

            StubUi(boolean accept) {
                this.accept = accept;
            }

            @Override
            public boolean offerRepair(String problem) {
                offered = problem;
                return accept;
            }

            @Override
            public void showFatal(String problem) {
                fatal = problem;
            }
        }
        Path dir = TestEnv.cleanDataDir();
        Files.writeString(dir.resolve("characters.json"), "{ 壞掉了", StandardCharsets.UTF_8);
        StubUi offline = new StubUi(true);
        gui.StartupRecovery.Result r1;
        try {
            r1 = gui.StartupRecovery.load(dir, offlineSync(dir), offline);
        } catch (RuntimeException e) {
            r1 = null;
        }
        check(r1 != null && r1.data() == null && offline.offered == null && offline.fatal != null
                        && offline.fatal.contains("characters.json") && offline.fatal.contains("損毀")
                        && offline.fatal.contains(dir.resolve("backup").toAbsolutePath().normalize().toString()),
                "連不上：不崩潰，說明是 characters.json 損毀、原因，以及備份資料夾的位置");
        Path store = newStore();
        try (GameServer server = startServer(store, 1000)) {
            StubUi declined = new StubUi(false);
            gui.StartupRecovery.Result r2 = gui.StartupRecovery.load(dir, new DataSync(clientFor(server), dir), declined);
            check(r2.data() == null && declined.offered != null && declined.offered.contains("下載官方資料") && declined.fatal != null,
                    "連得上但玩家選擇不修復：正常結束，不改任何檔案");
            StubUi yes = new StubUi(true);
            gui.StartupRecovery.Result r3 = gui.StartupRecovery.load(dir, new DataSync(clientFor(server), dir), yes);
            check(r3.data() != null && r3.repaired() && yes.fatal == null && backups(dir).size() == 1
                            && read(backups(dir).get(0).resolve("characters.json")).equals("{ 壞掉了"),
                    "連得上：提供「下載官方資料並修復」，修復（先備份損毀的檔案）後照常載入");
            StubUi again = new StubUi(true);
            gui.StartupRecovery.Result r4 = gui.StartupRecovery.load(dir, offlineSync(dir), again);
            check(r4.data() != null && !r4.repaired() && again.offered == null && again.fatal == null, "修復後再啟動：直接載入，不會再詢問");
        }
    }

    static void flushEdt() throws Exception {
        for (int i = 0; i < 3; i++) {
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    static String labels(Component c) {
        StringBuilder sb = new StringBuilder();
        if (c instanceof JLabel l) {
            sb.append(l.getText()).append('\n');
        }
        if (c instanceof Container ct) {
            for (Component child : ct.getComponents()) {
                sb.append(labels(child));
            }
        }
        return sb.toString();
    }

    static void waitUntil(BooleanSupplier cond, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
    }
}
