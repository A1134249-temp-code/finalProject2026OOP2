package check;

import data.DataFingerprint;
import data.DataLoader;
import data.GameVersion;
import data.Json;
import data.GameData;
import data.JsonFiles;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.PlayerSave;
import data.ReplayCodec;
import data.SaveCodec;
import data.TransferCodes;
import net.Protocol;
import net.ServerEndpoint;
import net.ServerRejectedException;
import net.SocketClient;
import server.CloudSaveStore;
import server.DataEditor;
import server.EditSession;
import server.GameDataRepository;
import server.GameServer;
import server.LeaderboardStore;
import server.ServerEvent;
import server.VersionInfo;
import server.VersionSource;
import server.gui.ConsoleModel;
import server.gui.EventLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Server 管理介面（無螢幕）。
 *  1. 事件類別與統計計數正確；setLogger 照舊輸出一行文字（HH:mm:ss [類別] 來源 訊息），setLogger(null) 不輸出。
 *  2. 管理 API：reloadData（成功 / 失敗）、leaderboard().remove 後榜單與檔案同步、cloudSaves().summaries() 遮罩與最後備份時間。
 *  3. 停止 = close()，啟動 = 新的實例，榜單與存檔從檔案重新讀入。
 *  4. --gui 在 headless 環境自動退回無頭模式。
 *  5. ServerConsole 的模型層（ConsoleModel、EventLog）在無螢幕下可測。
 * 執行: java -Djava.awt.headless=true -cp out check.ServerAdminCheck
 */
public class ServerAdminCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("ServerAdminCheck", args);
        System.setProperty("java.awt.headless", "true");
        GameData data = DataLoader.load(TestEnv.TEST_DATA);
        eventsAndStats(data);
        guiFallback(data);
        model(data);
        editor(data);
        diskConflicts(data);
        rebaseAfterReload(data);
        versionInfo(data);
        dataFormatExamples();
        helpTab();
        System.exit(checker.finish());
    }

    /** 資料格式說明的位置（Server 的手冊，和 gamedata/ 放在同一個 server_data/ 底下）。 */
    static final Path DATA_FORMAT_MANUAL = Path.of("server_data", "manual", "data_format.md");

    /**
     * data_format.md 中標記為 {@code ```json cards}、{@code ```json characters}、{@code ```json levels} 的範例：
     * 每一個都單獨加進一份資料的對應陣列（characters 的範例有 deckCardIds 就放進 enemies，否則放進 players），
     * 再用和正式載入相同的規則驗證，必須通過。標記為 {@code ```json example} 的只是示意，不驗證。
     */
    static void dataFormatExamples() throws Exception {
        checker.section("[資料格式說明中的 JSON 範例都能通過驗證]");
        String md = Files.readString(DATA_FORMAT_MANUAL, StandardCharsets.UTF_8);
        List<String[]> examples = jsonExamples(md);
        Map<String, String> base = Map.of(
                "cards.json", Files.readString(TestEnv.TEST_DATA.resolve("cards.json"), StandardCharsets.UTF_8),
                "characters.json", Files.readString(TestEnv.TEST_DATA.resolve("characters.json"), StandardCharsets.UTF_8),
                "levels.json", Files.readString(TestEnv.TEST_DATA.resolve("levels.json"), StandardCharsets.UTF_8));
        for (String kind : List.of("cards", "characters", "levels")) {
            check(examples.stream().anyMatch(e -> e[0].equals(kind)), "有 " + kind + " 的範例");
        }
        for (String[] ex : examples) {
            String label = ex[0] + " 範例（第 " + ex[2] + " 行）";
            String error;
            try {
                Object obj = Json.parse(ex[1]);
                if (!(obj instanceof Map<?, ?> one)) {
                    error = "範例必須是單一筆 JSON 物件";
                } else {
                    String file = ex[0] + ".json";
                    @SuppressWarnings("unchecked")
                    Map<String, Object> root = (Map<String, Object>) Json.parse(base.get(file));
                    String array = switch (ex[0]) {
                        case "cards" -> "cards";
                        case "levels" -> "levels";
                        default -> one.containsKey("deckCardIds") ? "enemies" : "players";
                    };
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) root.get(array);
                    list.add(one);
                    Map<String, String> texts = new java.util.HashMap<>(base);
                    texts.put(file, Json.write(root));
                    DataLoader.loadTexts(texts);
                    error = null;
                }
            } catch (RuntimeException e) {
                error = e.getMessage();
            }
            if (error != null) {
                checker.info("    " + error);
            }
            check(error == null, label + "通過驗證");
        }
    }

    /** 「說明」頁籤：兩份手冊都讀得到；「格式說明」切到資料格式並跳到目前檔案的章節；手冊不存在時只顯示提示。 */
    static void helpTab() throws Exception {
        checker.section("[「說明」頁籤與「格式說明」跳到目前檔案的章節]");
        Path dir = server.gui.ServerConsole.manualDir(Path.of("server_data"));
        check(dir.equals(DATA_FORMAT_MANUAL.getParent()), "手冊放在 Server 自己的 server_data/manual/");
        AtomicReference<server.gui.HelpPanel> ref = new AtomicReference<>();
        javax.swing.SwingUtilities.invokeAndWait(() -> ref.set(new server.gui.HelpPanel(dir)));
        server.gui.HelpPanel help = ref.get();
        check(help.shown() == help.serverManualViewer() && help.serverManualViewer().sections().size() >= 5,
                "預設顯示管理介面手冊，章節目錄非空（實際 " + help.serverManualViewer().sections().size() + " 章）");
        for (String file : DataFingerprint.FILES) {
            AtomicReference<Boolean> jumped = new AtomicReference<>(false);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                help.showServerManual();
                jumped.set(help.showFormatFor(file));
            });
            check(jumped.get() && help.shown() == help.dataFormatViewer()
                            && file.equals(help.dataFormatViewer().currentSection())
                            && help.dataFormatViewer().pageText().contains(file),
                    "編輯 " + file + " 時按「格式說明」：切到資料格式並顯示「" + file + "」章節");
        }
        javax.swing.SwingUtilities.invokeAndWait(() -> Checker.click(help.serverButton()));
        check(help.shown() == help.serverManualViewer(), "上方按鈕切回管理介面手冊");

        Path empty = Files.createTempDirectory("manual-missing");
        javax.swing.SwingUtilities.invokeAndWait(() -> ref.set(new server.gui.HelpPanel(empty)));
        String text = ref.get().serverManualViewer().pageText();
        check(text.contains(gui.view.ManualViewer.missingMessage(empty.resolve(server.gui.HelpPanel.SERVER_MANUAL)))
                        && ref.get().dataFormatViewer().sections().isEmpty(),
                "手冊不存在時顯示「找不到說明檔：路徑」，不丟例外");
    }

    /** 找出 ```json cards / characters / levels 區塊：{種類, 內容, 起始行號}。 */
    static List<String[]> jsonExamples(String md) {
        List<String[]> out = new ArrayList<>();
        String[] lines = md.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String head = lines[i].strip();
            if (!head.startsWith("```json ")) {
                continue;
            }
            String kind = head.substring(8).strip();
            StringBuilder body = new StringBuilder();
            int j = i + 1;
            while (j < lines.length && !lines[j].strip().equals("```")) {
                body.append(lines[j]).append('\n');
                j++;
            }
            if (List.of("cards", "characters", "levels").contains(kind)) {
                out.add(new String[]{kind, body.toString(), String.valueOf(i + 1)});
            }
            i = j;
        }
        return out;
    }

    static String call(SocketClient c, Map<String, Object> req) throws IOException {
        try {
            c.request(req);
            return "ok";
        } catch (ServerRejectedException e) {
            return e.code();
        }
    }

    static Map<String, Object> submit(PlayerSave p, LeaderboardEntry e, Object replay) {
        Map<String, Object> req = Protocol.request(Protocol.OP_SUBMIT);
        req.put("pv", 2L);
        req.put("code", p.transferCode());
        req.put("entry", LeaderboardCodec.toJson(e, false));
        req.put("replay", replay);
        return req;
    }

    // ------------------------------------------------------------------
    static void eventsAndStats(GameData data) throws Exception {
        checker.section("[事件與統計]");
        Path store = TestEnv.cleanServerStore(data);
        TestEnv.Winning w = TestEnv.winningReplay(data, "level_1");
        List<ServerEvent> events = Collections.synchronizedList(new ArrayList<>());
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        PlayerSave alice = data.newPlayerSave(new Random(5)).withName("Admin");
        String aliceOwner = TransferCodes.ownerId(alice.transferCode());
        try (GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 1000, 1, 5000, 1000))) {
            server.setLogger(lines::add);
            server.addEventListener(events::add);
            server.start();
            SocketClient c = new SocketClient(new ServerEndpoint("127.0.0.1", server.getPort()), 700, 5000);
            Map<String, Object> top = Protocol.request(Protocol.OP_TOP);
            top.put("levelId", "level_1");
            String q = call(c, top);
            String m = call(c, Protocol.request(Protocol.OP_MANIFEST));
            Map<String, Object> fetch = Protocol.request(Protocol.OP_FETCH_FILE);
            fetch.put("name", "cards.json");
            String f = call(c, fetch);
            String ok = call(c, submit(alice, w.entry("Admin", alice.playerTag()), ReplayCodec.toJson(w.replay())));
            Map<String, Object> bad = ReplayCodec.toJson(w.replay());
            bad.put("seed", w.replay().seed() + 1);
            String failed = call(c, submit(alice, w.entry("Admin", alice.playerTag()), bad));
            LeaderboardEntry locked = new LeaderboardEntry("Admin", alice.playerTag(), "level_4", w.turns(), 1L, w.party());
            String rejected = call(c, submit(alice, locked, ReplayCodec.toJson(w.replay())));
            Map<String, Object> backup = Protocol.request(Protocol.OP_BACKUP);
            backup.put("code", alice.transferCode());
            backup.put("save", SaveCodec.toJson(alice));
            String b1 = call(c, backup);
            String b2 = call(c, backup);                                        // 備份限流 1 次 / 分
            Map<String, Object> restore = Protocol.request(Protocol.OP_RESTORE);
            restore.put("code", alice.transferCode());
            String r = call(c, restore);
            check(q.equals("ok") && m.equals("ok") && f.equals("ok") && ok.equals("ok") && failed.startsWith("replay_")
                            && rejected.equals("progress_locked") && b1.equals("ok") && b2.equals("rate_limited") && r.equals("ok"),
                    "（前提）查詢、同步、上榜、重播失敗、進度不符、備份、限流、還原各一次");
            var reload = server.reloadData();
            Path cards = store.resolve("gamedata").resolve("cards.json");
            String good = Files.readString(cards, StandardCharsets.UTF_8);
            Files.writeString(cards, "{ 壞掉", StandardCharsets.UTF_8);
            var broken = server.reloadData();
            Files.writeString(cards, good, StandardCharsets.UTF_8);
            check(reload.ok() && !reload.changed() && !broken.ok(), "reloadData：沒有變更 -> 成功；JSON 壞掉 -> 失敗並維持舊版");

            Thread.sleep(100);
            var stats = server.stats();
            java.util.function.Function<ServerEvent.Kind, Long> seen = k -> events.stream().filter(e -> e.kind() == k).count();
            check(seen.apply(ServerEvent.Kind.LIFECYCLE) == 1 && seen.apply(ServerEvent.Kind.QUERY) == 1
                            && seen.apply(ServerEvent.Kind.DATA_SYNC) == 2 && seen.apply(ServerEvent.Kind.SUBMIT_OK) == 1
                            && seen.apply(ServerEvent.Kind.REPLAY_FAILED) == 1 && seen.apply(ServerEvent.Kind.SUBMIT_REJECTED) == 1
                            && seen.apply(ServerEvent.Kind.BACKUP) == 1 && seen.apply(ServerEvent.Kind.RATE_LIMITED) == 1
                            && seen.apply(ServerEvent.Kind.RESTORE) == 1 && seen.apply(ServerEvent.Kind.DATA_RELOAD) == 1
                            && seen.apply(ServerEvent.Kind.ERROR) == 1,
                    "事件類別正確：啟動 / 查詢 / 同步×2 / 上榜 / 重播失敗 / 拒絕 / 備份 / 限流 / 還原 / 資料 / 錯誤");
            boolean counted = true;
            for (ServerEvent.Kind k : ServerEvent.Kind.values()) {
                counted &= stats.countOf(k) == seen.apply(k);
            }
            check(counted, "ServerStats 各類累計數 = 實際送出的事件數 " + stats.snapshot());
            check(stats.totalConnections() == 9 && stats.currentConnections() == 0 && stats.startedAt().isBefore(Instant.now()),
                    "連線數：累計 " + stats.totalConnections() + "、目前 " + stats.currentConnections() + "（每個請求一條連線，結束後歸零）");
            ServerEvent failedEvent = events.stream().filter(e -> e.kind() == ServerEvent.Kind.REPLAY_FAILED).findFirst().orElseThrow();
            check(failedEvent.message().contains(failed) && failedEvent.remote().equals("127.0.0.1"),
                    "重播失敗的事件寫出原因與來源（" + failedEvent.message() + "）");
            check(events.stream().filter(e -> e.kind() == ServerEvent.Kind.SUBMIT_REJECTED).findFirst().orElseThrow().message()
                    .contains("progress_locked"), "越級上傳的事件寫出 progress_locked 與原因");
            check(lines.size() == events.size() && lines.stream().allMatch(l -> l.matches("\\d\\d:\\d\\d:\\d\\d \\[[^\\]]+] \\S+ .*"))
                            && lines.stream().anyMatch(l -> l.contains("[上榜] 127.0.0.1 Admin#")),
                    "setLogger 轉接：每個事件一行「HH:mm:ss [類別] 來源 訊息」");
            check(events.stream().noneMatch(e -> e.message().contains(alice.transferCode())), "事件訊息不含完整繼承碼（只顯示遮罩）");

            // 管理 API：刪除紀錄 -> 榜單與檔案同步
            check(server.leaderboard().entries("level_1").stream().anyMatch(e -> e.ownerId().equals(aliceOwner) && e.verified()),
                    "（前提）Admin 的 level_1 紀錄已驗證上榜");
            check(server.leaderboard().remove("level_1", aliceOwner) && !server.leaderboard().remove("level_1", aliceOwner),
                    "remove 刪除一筆；再刪一次回傳 false");
            check(new LeaderboardStore(store.resolve("leaderboard.json")).entries("level_1").stream().noneMatch(e -> e.ownerId().equals(aliceOwner))
                    && server.leaderboard().levels().equals(List.of("level_1", "level_2")), "remove 後榜單與檔案同步（重新讀檔也看不到）");

            // 雲端存檔摘要
            List<CloudSaveStore.Summary> sums = server.cloudSaves().summaries();
            CloudSaveStore.Summary s = sums.get(0);
            check(sums.size() == 1 && s.maskedCode().matches("CB-[A-Z0-9]{2}\\*\\*-\\*\\*\\*\\*") && s.code().equals(alice.transferCode())
                            && s.displayName().equals(alice.displayName()) && s.savedAt() != null,
                    "summaries：遮罩成 " + s.maskedCode() + "、玩家名稱、最後備份時間");
            Object root = JsonFiles.read(store.resolve("cloud_saves.json"));
            check(root.toString().contains("meta") && root.toString().contains("savedAt"), "cloud_saves.json 新增 meta.savedAt 區段，saves 結構不變");
        }
        check(events.get(events.size() - 1).kind() == ServerEvent.Kind.LIFECYCLE && events.get(events.size() - 1).message().contains("停止"),
                "close() 送出「已停止」事件");

        // 舊檔（沒有 meta 區段）-> savedAt 未知
        Path old = Files.createTempDirectory("cb-admin-old");
        Files.writeString(old.resolve("cloud_saves.json"), "{\"saves\": {\"CB-ABCD-EFGH\": {\"playerName\": \"Old\", \"playerTag\": \"0001\", \"clearedLevels\": [\"level_1\"]}}}",
                StandardCharsets.UTF_8);
        CloudSaveStore legacy = new CloudSaveStore(old.resolve("cloud_saves.json"));
        CloudSaveStore.Summary ls = legacy.summaries().get(0);
        check(ls.savedAt() == null && ls.clearedCount() == 1 && ls.maskedCode().equals("CB-AB**-****"),
                "舊的 cloud_saves.json（沒有 meta）：最後備份時間未知，遮罩 CB-AB**-****");

        // 停止 = close()；啟動 = 新的實例，從檔案重新讀入
        try (GameServer again = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000))) {
            again.setLogger(null);
            again.start();
            check(again.isRunning() && again.cloudSaves().size() == 1 && again.leaderboard().entries("level_1").stream()
                    .noneMatch(e -> e.ownerId().equals(aliceOwner)), "重新「啟動」= 新的 GameServer 實例，榜單與存檔從檔案讀回");
        }
    }

    // ------------------------------------------------------------------
    static void guiFallback(GameData data) throws Exception {
        checker.section("[--gui 在無螢幕環境]");
        Path store = TestEnv.cleanServerStore(data);
        GameServer s = GameServer.launch(new String[]{"--gui", "--port", "0", "--host", "127.0.0.1", "--store", store.toString()});
        try {
            check(s != null && s.isRunning() && s.getPort() > 0, "GraphicsEnvironment.isHeadless() -> 印出警告並改用無頭模式，伺服器照常啟動");
        } finally {
            if (s != null) {
                s.close();
            }
        }
        check(GameServer.launch(new String[]{"--store", Files.createTempDirectory("cb-empty").toString(), "--port", "0"}) == null,
                "沒有 gamedata/ 資料夾 -> 啟動失敗（不回頭讀 Client 的 resources/）");
        check(GameServer.launch(new String[]{"--what"}) == null, "不認得的參數 -> 印出用法");
        // 反射的類別 / 方法名稱寫在字串裡，編譯器與 DependencyCheck 都檢查不到：在這裡確認真的找得到
        java.lang.reflect.Method entry = null;
        String why = "";
        try {
            entry = GameServer.consoleEntryPoint();
        } catch (ReflectiveOperationException e) {
            why = e.toString();
        }
        check(entry != null && entry.getDeclaringClass().getName().equals(GameServer.CONSOLE_CLASS),
                "--gui 的反射目標存在：" + GameServer.CONSOLE_CLASS + "." + GameServer.CONSOLE_METHOD + "(Path, Path, Options, int)" + why);
        GameServer q = GameServer.launch(new String[]{"--port", "0", "--host", "127.0.0.1", "--store", store.toString(), "--query-limit", "240"});
        try {
            check(q != null && q.options().maxQueriesPerMinute() == 240, "--query-limit 240：查詢限流可從啟動參數調高（同一 IP 很多 Client 時）");
        } finally {
            if (q != null) {
                q.close();
            }
        }
    }

    // ------------------------------------------------------------------
    static void model(GameData data) throws Exception {
        checker.section("[管理介面的模型層]");
        Path store = TestEnv.cleanServerStore(data);
        try (GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000))) {
            server.setLogger(null);
            check(ConsoleModel.overview(server).get(0)[1].equals("已停止") && ConsoleModel.overview(null).get(0)[1].equals("已停止"),
                    "總覽：尚未啟動 -> 已停止");
            server.start();
            List<String[]> ov = ConsoleModel.overview(server);
            String text = ov.stream().map(r -> r[0] + "=" + r[1]).reduce("", (a, b) -> a + b + "\n");
            check(text.contains("狀態=執行中") && text.contains("監聽位址=127.0.0.1:" + server.getPort()) && text.contains("榜單筆數=3")
                            && text.contains("雲端存檔數=0") && text.contains("資料版本=<html>" + server.repository().currentLine() + "　<font") && server.repository().currentLine().startsWith("v1　")
                            && text.contains("連線數=目前 0／累計 0"), "總覽：狀態、位址、連線數、榜單筆數、雲端存檔數、資料版本");
            List<String[]> files = ConsoleModel.dataFiles(server.repository().current());
            check(files.size() == 3 && files.get(0)[0].equals("cards.json") && files.get(0)[1].length() == 16 && files.get(0)[2].endsWith(" B"),
                    "遊戲資料：檔名 / 指紋前 16 碼 / 大小");
            String summary = ConsoleModel.dataSummary(server.repository().current().data());
            check(summary.contains("敵方專用 3 張") && summary.contains("我方角色 2 名（初始 2 名）") && summary.contains("敵方角色 2 名")
                    && summary.contains("關卡 4 關"), "遊戲資料摘要：" + summary);
            check(ConsoleModel.levelIds(server).equals(List.of("level_1", "level_2", "level_3", "level_4")), "排行榜左側：關卡清單");
            List<String[]> rows = ConsoleModel.boardRows(server.leaderboard().entries("level_1"));
            check(rows.size() == 2 && rows.get(0)[0].equals("1") && rows.get(0)[1].equals("Alice#1024") && rows.get(0)[2].equals("4")
                            && rows.get(0)[4].equals("未驗證") && rows.get(0)[5].equals("—"), "排行榜表格：名次 / 玩家 / 回合 / 時間 / 未驗證 / 資料版本");
            String party = ConsoleModel.partyText(server.leaderboard().entries("level_1").get(0), data);
            check(party.contains("勇者（hero）") && party.contains("盾兵（shield）") && party.contains(data.card("light_slash").name()),
                    "選取紀錄後顯示隊伍配置（角色與牌組）");
            check(ConsoleModel.REMOVE_WARNING.contains("重新通關此關"), "刪除確認提醒會影響玩家的進度");
            CloudSaveStore.Summary sum = new CloudSaveStore.Summary("CB-ABCD-EFGH", "CB-AB**-****", "A#0001", 2, null);
            check(ConsoleModel.cloudRows(List.of(sum), false).get(0)[0].equals("CB-AB**-****")
                            && ConsoleModel.cloudRows(List.of(sum), true).get(0)[0].equals("CB-ABCD-EFGH")
                            && ConsoleModel.cloudRows(List.of(sum), false).get(0)[3].equals("未知"),
                    "雲端存檔表格：預設遮罩，勾選「顯示完整繼承碼」才顯示完整；時間未知顯示「未知」");
        }
        EventLog log = new EventLog();
        for (int i = 0; i < EventLog.MAX_LINES + 50; i++) {
            log.add(new ServerEvent(Instant.now(), i % 2 == 0 ? ServerEvent.Kind.QUERY : ServerEvent.Kind.SUBMIT_OK, "1.2.3.4", "#" + i));
        }
        List<String> all = log.lines(EnumSet.allOf(ServerEvent.Kind.class));
        List<String> ok = log.lines(EnumSet.of(ServerEvent.Kind.SUBMIT_OK));
        check(log.size() == EventLog.MAX_LINES && all.get(0).endsWith("#50") && all.get(all.size() - 1).endsWith("#" + (EventLog.MAX_LINES + 49)),
                "事件日誌只保留最近 " + EventLog.MAX_LINES + " 行");
        check(ok.size() == EventLog.MAX_LINES / 2 && ok.stream().allMatch(l -> l.contains("[上榜]")), "依類別篩選（只看 [上榜]）");
        log.clear();
        check(log.lines(EnumSet.allOf(ServerEvent.Kind.class)).isEmpty(), "清除畫面");
    }

    // ------------------------------------------------------------------
    // 功能二：遊戲資料編輯（模型層 DataEditor）
    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static String edit(String text, java.util.function.Consumer<Map<String, Object>> change) {
        Map<String, Object> root = (Map<String, Object>) Json.parse(text);
        change.accept(root);
        return Json.write(root);
    }

    @SuppressWarnings("unchecked")
    static void editor(GameData data) throws Exception {
        checker.section("[遊戲資料編輯：驗證後才套用]");
        Path store = TestEnv.cleanServerStore(data);
        Path gd = store.resolve("gamedata");
        List<ServerEvent> events = Collections.synchronizedList(new ArrayList<>());
        try (GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000))) {
            server.setLogger(null);
            server.addEventListener(events::add);
            server.start();
            DataEditor ed = new DataEditor(server);
            SocketClient c = new SocketClient(new ServerEndpoint("127.0.0.1", server.getPort()), 700, 5000);
            String v1 = server.repository().current().version();
            String cards = ed.currentText("cards.json");
            check(cards.equals(Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8)), "編輯區載入目前線上版本的內容");

            // 1. 合法修改
            String cheaper = edit(cards, root -> ((List<Object>) root.get("cards")).stream().map(o -> (Map<String, Object>) o)
                    .filter(m -> "light_slash".equals(m.get("id"))).forEach(m -> m.put("cost", 0L)));
            DataEditor.Validation v = ed.validate("cards.json", cheaper);
            check(v.ok() && v.diff().equals(List.of("修改卡牌 1 張：light_slash")) && Files.readString(gd.resolve("cards.json"),
                    StandardCharsets.UTF_8).equals(cards) && server.repository().current().version().equals(v1),
                    "「驗證」不寫任何檔案，顯示差異摘要：" + v.diff());
            DataEditor.ApplyResult ok = ed.apply("cards.json", cheaper);
            String v2 = server.repository().current().version();
            Map<String, Object> manifest = c.request(Protocol.request(Protocol.OP_MANIFEST));
            String cardsHash = (String) ((Map<String, Object>) ((List<Object>) manifest.get("files")).get(0)).get("hash");
            check(ok.ok() && !v2.equals(v1) && ok.version().equals(v2) && v2.equals(manifest.get("version"))
                            && cardsHash.equals(DataFingerprint.ofText(cheaper))
                            && server.repository().current().data().card("light_slash").cost() == 0,
                    "合法修改套用後：版本號改變，manifest 回傳新的指紋（" + ok.message() + "）");
            check(Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8).equals(cheaper) && !Files.exists(gd.resolve(".staging"))
                            && server.repository().retainedVersions().size() == 2
                            && events.stream().anyMatch(e -> e.kind() == ServerEvent.Kind.DATA_RELOAD),
                    "gamedata/ 已替換、暫存資料夾已刪除、舊版本保存在 gamedata_versions/、送出「資料」事件");

            // 2. 不合法的修改：被拒絕，磁碟與線上版本都不變
            String chars = ed.currentText("characters.json");
            String badRef = edit(chars, root -> ((List<Object>) root.get("defaultDeck")).set(0, "no_such_card"));
            DataEditor.Validation bad = ed.validate("characters.json", badRef);
            DataEditor.ApplyResult rejected = ed.apply("characters.json", badRef);
            check(!bad.ok() && bad.errors().get(0).startsWith("characters.json") && bad.errors().get(0).contains("no_such_card")
                            && !rejected.ok() && server.repository().current().version().equals(v2)
                            && Files.readString(gd.resolve("characters.json"), StandardCharsets.UTF_8).equals(chars)
                            && !Files.exists(gd.resolve(".staging")),
                    "不合法的修改被拒絕（" + bad.errors().get(0) + "），磁碟上的檔案和線上版本都不變");
            DataEditor.ApplyResult syntax = ed.apply("levels.json", "{ \"levels\": [ ");
            check(!syntax.ok() && syntax.message().contains("levels.json") && server.repository().current().version().equals(v2),
                    "JSON 語法錯誤 -> 拒絕，訊息帶檔名");

            // 3. 插入範本 + 警告 + 差異摘要
            int at = cheaper.indexOf("\"cards\": [") + "\"cards\": [".length();
            String withTemplate = cheaper.substring(0, at) + "\n" + DataEditor.template("cards.json") + cheaper.substring(at);
            DataEditor.Validation t = ed.validate("cards.json", withTemplate);
            check(t.ok() && t.diff().equals(List.of("新增卡牌 1 張：new_card")) && t.warnings().stream().anyMatch(w -> w.contains("new_card")),
                    "「插入範本」的卡牌可以直接通過驗證；警告「沒被任何地方用到」，差異摘要「新增卡牌 1 張：new_card」");
            String levels = ed.currentText("levels.json");
            String noL4 = edit(levels, root -> ((List<Object>) root.get("levels")).removeIf(o -> "level_4".equals(((Map<?, ?>) o).get("id"))));
            check(ed.validate("levels.json", noL4).diff().equals(List.of("刪除關卡 1 個：level_4")), "差異摘要「刪除關卡 1 個：level_4」");
            for (String bad2 : new String[]{"../player_save.json", "leaderboard.json"}) {
                boolean refused;
                try {
                    ed.currentText(bad2);
                    refused = false;
                } catch (IllegalArgumentException e) {
                    refused = true;
                }
                check(refused, "只能編輯三個白名單檔案：" + bad2 + " -> 拒絕");
            }

            // 4. 檢查引用
            List<String> puppet = ed.references("puppet");
            List<String> light = ed.references("light_slash");
            List<String> l1 = ed.references("level_1");
            check(puppet.size() >= 4 && puppet.stream().allMatch(r -> r.contains("波敵人")), "檢查引用 puppet：" + puppet.size() + " 處（關卡的敵方名單）");
            check(light.stream().anyMatch(r -> r.contains("defaultDeck ×3")) && light.stream().anyMatch(r -> r.contains("starterCards")),
                    "檢查引用 light_slash：" + String.join("；", light));
            check(ed.references("puppet_smash").stream().anyMatch(r -> r.contains("敵方角色 puppet")) && ed.references("swift_stab")
                    .stream().anyMatch(r -> r.contains("rewardCardIds")) && l1.stream().anyMatch(r -> r.contains("level_2") && r.contains("前置條件")),
                    "敵方牌組、關卡獎勵、前置條件都列得出來");
            check(ed.references("nobody").isEmpty(), "沒有引用時回傳空清單（可以安全刪除）");

            // 5. 套用失敗時不留下寫了一半的檔案：用測試掛勾讓第三個檔案（levels.json）替換失敗
            String chars2 = ed.currentText("characters.json");
            String levels2 = ed.currentText("levels.json");
            String cards2 = ed.currentText("cards.json");
            DataEditor failing = new DataEditor(server, f -> {
                if (f.equals("levels.json")) {
                    throw new IOException("模擬磁碟錯誤");
                }
            });
            String hp = edit(chars2, root -> ((Map<String, Object>) ((List<Object>) root.get("players")).get(0)).put("hp", 99L));
            DataEditor.ApplyResult half = failing.apply("characters.json", hp);
            boolean restored = Files.readString(gd.resolve("characters.json"), StandardCharsets.UTF_8).equals(chars2)
                    && Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8).equals(cards2)
                    && Files.readString(gd.resolve("levels.json"), StandardCharsets.UTF_8).equals(levels2);
            check(!half.ok() && half.message().contains("已還原") && restored && !Files.exists(gd.resolve(".staging"))
                            && server.repository().current().version().equals(v2),
                    "替換到一半失敗：已替換的檔案寫回原內容、暫存資料夾刪除、線上版本不變（" + half.message() + "）");

            // 5b. 不蓋掉別人的修改
            String base = server.repository().current().version();         // 管理者打開編輯器時的版本
            String diskEdit = edit(cards2, root -> ((List<Object>) root.get("cards")).stream().map(o -> (Map<String, Object>) o)
                    .filter(m -> "chain_slash".equals(m.get("id"))).forEach(m -> m.put("cost", 3L)));
            Files.writeString(gd.resolve("cards.json"), diskEdit, StandardCharsets.UTF_8);      // 有人直接改了磁碟上的檔案，還沒重新載入
            String lvEdit = edit(levels2, root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0)).put("name", "新名字"));
            DataEditor.ApplyResult blocked = ed.apply("levels.json", lvEdit, base);
            check(!blocked.ok() && blocked.conflict() && blocked.message().startsWith(DataEditor.CONFLICT_MESSAGE)
                            && blocked.message().contains("cards.json")
                            && Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8).equals(diskEdit)
                            && Files.readString(gd.resolve("levels.json"), StandardCharsets.UTF_8).equals(levels2),
                    "磁碟上有尚未重新載入的修改 -> 拒絕套用，磁碟上的 cards.json 沒被蓋掉（" + blocked.message() + "）");
            check(server.reloadData().changed(), "（前提）有人按了「重新載入資料」，線上換成新版本");
            DataEditor.ApplyResult stale = ed.apply("levels.json", lvEdit, base);
            check(!stale.ok() && stale.conflict() && stale.message().startsWith(DataEditor.CONFLICT_MESSAGE)
                            && server.repository().current().data().card("chain_slash").cost() == 3,
                    "線上版本已不是打開編輯器時的版本 -> 拒絕套用，不會用舊內容蓋掉新版本");
            String base2 = server.repository().current().version();
            check(ed.apply("levels.json", lvEdit, base2).ok() && server.repository().current().data().card("chain_slash").cost() == 3
                            && server.repository().current().data().level("level_1").name().equals("新名字"),
                    "重新載入編輯區（以新版本為基準）後套用 -> 成功，兩邊的修改都保留");

            // 5c. 套用與重新載入共用同一把鎖：套用替換到一半時按「重新載入資料」，要等套用結束才執行
            String base3 = server.repository().current().version();
            int retainedBefore = server.repository().retainedVersions().size();
            AtomicReference<GameDataRepository.ReloadResult> concurrent = new AtomicReference<>();
            boolean[] reloadWaited = {false};
            DataEditor racing = new DataEditor(server, f -> {
                if (f.equals("characters.json")) {                          // cards.json 已換成新的，另外兩個還是舊的
                    Thread reloader = new Thread(() -> concurrent.set(server.reloadData()));
                    reloader.start();
                    try {
                        reloader.join(300);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    reloadWaited[0] = reloader.isAlive();                         // 還卡在鎖上 = 沒有讀到一半新一半舊的檔案
                }
            });
            String cards3 = edit(ed.currentText("cards.json"), root -> ((List<Object>) root.get("cards")).stream().map(o -> (Map<String, Object>) o)
                    .filter(m -> "chain_slash".equals(m.get("id"))).forEach(m -> m.put("cost", 1L)));
            DataEditor.ApplyResult raced = racing.apply("cards.json", cards3, base3);
            long end = System.currentTimeMillis() + 5000;
            while (concurrent.get() == null && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            check(raced.ok() && reloadWaited[0] && concurrent.get() != null && concurrent.get().ok() && !concurrent.get().changed()
                            && server.repository().retainedVersions().size() == retainedBefore + 1,
                    "套用途中按重新載入：等套用完成才執行（資料沒有變更），不會產生「一部分新、一部分舊」的混合版本");

            // 6. 還原舊版本 -> 新的線上版本
            String oldName = "r" + GameVersion.RULES_VERSION + "_" + DataFingerprint.shortOf(v1);
            check(server.repository().retainedVersions().contains(oldName), "（前提）第一個版本 " + oldName + " 在保留清單中");
            DataEditor.ApplyResult back = ed.restore(oldName);
            check(back.ok() && server.repository().current().version().equals(v1) && !v1.equals(v2)
                            && Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8).equals(cards)
                            && server.repository().current().data().card("light_slash").cost() != 0,
                    "還原此版本：走同一個套用流程，舊內容成為新的線上版本（Client 會照常同步）");
            check(!ed.restore("../gamedata").ok() && !ed.restore("r1_zzzz").ok(), "還原只接受保留清單中的版本名稱");

            // 7. 對玩家的影響：刪除牌組裡的卡 -> Client 同步後存檔整理改回預設牌組並警告
            String noSwift = edit(ed.currentText("cards.json"), root -> ((List<Object>) root.get("cards")).removeIf(o -> "swift_stab".equals(((Map<?, ?>) o).get("id"))));
            String levelsNoSwift = edit(ed.currentText("levels.json"), root -> ((List<Object>) root.get("levels")).forEach(o -> ((List<Object>) ((Map<String, Object>) o).get("rewardCardIds")).remove("swift_stab")));
            check(!ed.validate("cards.json", noSwift).ok() && ed.validate("cards.json", noSwift).errors().get(0).contains("swift_stab"),
                    "只刪卡牌、沒清掉關卡獎勵的引用 -> DataLoader 報錯，不能套用");
            // 編輯器同時保留三個檔案：先改 cards.json，切到 levels.json 再改，兩份修改一起驗證、一起套用
            EditSession session = new EditSession(ed);
            session.setText("cards.json", noSwift);
            DataEditor.Validation onlyCards = session.validate();
            check(!onlyCards.ok() && !session.canApply() && session.dirtyFiles().equals(List.of("cards.json")),
                    "只改了 cards.json 時，三個檔案一起驗證 -> 指出 levels.json 還在引用 swift_stab，不能套用");
            session.setText("levels.json", levelsNoSwift);
            check(session.text("cards.json").equals(noSwift) && session.dirtyFiles().equals(List.of("cards.json", "levels.json")),
                    "切到 levels.json 修改後，cards.json 的修改仍然保留（兩個檔案都標成已修改）");
            DataEditor.Validation crossFile = session.validate();
            check(crossFile.ok() && session.canApply() && crossFile.diff().contains("刪除卡牌 1 張：swift_stab")
                            && crossFile.diff().stream().anyMatch(d -> d.contains("修改關卡")),
                    "跨檔案的修改一起驗證 -> 通過，差異摘要同時列出兩個檔案：" + crossFile.diff());
            session.setText("characters.json", session.text("characters.json") + " ");
            check(!session.canApply(), "驗證之後又改了任何一個檔案（即使是另一個檔案）-> 要重新驗證才能套用");
            session.setText("characters.json", ed.currentText("characters.json"));
            session.validate();
            DataEditor.ApplyResult removed = session.apply();
            check(removed.ok() && removed.message().startsWith("編輯 cards.json、levels.json") && !session.isDirty()
                            && session.baseVersion().equals(server.repository().current().version()),
                    "一次套用兩個檔案的修改（" + removed.message() + "），之後編輯工作重設為新的線上版本");
            GameData fresh = server.repository().current().data();
            PlayerSave player = data.clearLevel(data.newPlayerSave(new Random(9)), data.level("level_1"));
            List<String> deck = new ArrayList<>(data.defaultDeck());
            deck.set(0, "swift_stab");
            player = player.withDeck("hero", deck);
            DataLoader.LoadedSave after = DataLoader.revalidate(fresh, player);
            check(removed.ok() && !after.save().unlockedCardIds().contains("swift_stab") && after.save().decks().get("hero").equals(fresh.defaultDeck())
                            && after.warnings().stream().anyMatch(w -> w.contains("swift_stab")) && after.warnings().stream().anyMatch(w -> w.contains("預設牌組")),
                    "刪除卡牌後 Client 的存檔整理：從已解鎖移除，用到它的牌組改回 defaultDeck 並顯示警告");
            check(!ed.isApplying(), "套用結束後解除鎖定");
        }
    }

    // ------------------------------------------------------------------
    // 重新載入失敗：磁碟上和線上版本不同的檔案
    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void diskConflicts(GameData data) throws Exception {
        checker.section("[重新載入失敗：在編輯器開啟磁碟版本 / 以線上版本覆寫磁碟]");
        Path store = TestEnv.cleanServerStore(data);
        Path gd = store.resolve("gamedata");
        try (GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000))) {
            server.setLogger(null);
            server.start();
            DataEditor ed = new DataEditor(server);
            String v1 = server.repository().current().version();
            String cards = ed.currentText("cards.json");
            String levels = ed.currentText("levels.json");

            // 有人直接在磁碟上做了跨檔案的修改：cards.json 多一張卡但打錯一個逗號，levels.json 把它設為獎勵
            int at = cards.indexOf("\"cards\": [") + "\"cards\": [".length();
            String brokenCards = cards.substring(0, at) + "\n" + DataEditor.template("cards.json").replace("\"cost\": 1,", "\"cost\": 1") + cards.substring(at);
            String levelsReward = edit(levels, root -> ((List<Object>) ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0))
                    .get("rewardCardIds")).add("new_card"));
            Files.writeString(gd.resolve("cards.json"), brokenCards, StandardCharsets.UTF_8);
            Files.writeString(gd.resolve("levels.json"), levelsReward, StandardCharsets.UTF_8);
            EditSession session = new EditSession(ed);                      // 管理者在這之前就打開了編輯器
            GameDataRepository.ReloadResult failed = server.reloadData();
            List<DataEditor.DiskDiff> diffs = ed.diskDifferences();
            check(!failed.ok() && server.repository().current().version().equals(v1)
                            && diffs.stream().map(d -> d.file() + ":" + d.state()).toList().equals(List.of("cards.json:格式錯誤", "levels.json:已修改")),
                    "重新載入失敗，列出磁碟上和線上版本不同的檔案：cards.json（格式錯誤）、levels.json（已修改）");
            String text = ConsoleModel.reloadFailureText(failed.message(), diffs, server.repository().current().shortVersion());
            check(text.contains("- cards.json（格式錯誤）") && text.contains("- levels.json（已修改）") && text.contains("在編輯器開啟磁碟版本")
                            && text.contains("以線上版本覆寫磁碟") && text.contains(failed.message()),
                    "對話框文字列出原因、兩個檔案與兩個選項");

            // 衝突提示：沒有接手磁碟版本就套用 -> 拒絕，並說明三種處理方式
            String renamed = edit(ed.currentText("characters.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("players")).get(0)).put("name", "勇者改"));
            session.setText("characters.json", renamed);
            session.validate();
            DataEditor.ApplyResult conflict = session.apply();
            check(!conflict.ok() && conflict.conflict() && conflict.message().startsWith(DataEditor.CONFLICT_MESSAGE)
                            && conflict.message().contains("cards.json（格式錯誤）") && conflict.message().contains("重新載入資料")
                            && conflict.message().contains("在編輯器開啟磁碟版本") && conflict.message().contains("以線上版本覆寫磁碟")
                            && !conflict.message().contains("請先重新載入，或放棄磁碟上的修改"),
                    "磁碟上有尚未上線的修改 -> 拒絕套用，提示三種處理方式（" + conflict.message().replace("\n", " ") + "）");
            check(Files.readString(gd.resolve("cards.json"), StandardCharsets.UTF_8).equals(brokenCards), "被拒絕時磁碟上的檔案沒被動到");

            // 選項一：在編輯器開啟磁碟版本 -> 修正 -> 三個檔案一起驗證、套用
            List<String> opened = session.openDiskVersions();
            check(opened.equals(List.of("cards.json（格式錯誤）", "levels.json（已修改）")) && session.text("cards.json").equals(brokenCards)
                            && session.text("levels.json").equals(levelsReward) && session.text("characters.json").equals(renamed)
                            && !session.canApply(),
                    "在編輯器開啟磁碟版本：兩個檔案換成磁碟內容，characters.json 的編輯內容保留，需要重新驗證");
            DataEditor.Validation stillBroken = session.validate();
            check(!stillBroken.ok() && stillBroken.errors().get(0).startsWith("cards.json"), "磁碟版本原樣驗證 -> 指出 cards.json 的格式錯誤");
            session.setText("cards.json", brokenCards.replace("\"cost\": 1\n", "\"cost\": 1,\n"));
            DataEditor.Validation fixedV = session.validate();
            check(fixedV.ok() && fixedV.diff().contains("新增卡牌 1 張：new_card") && fixedV.diff().stream().anyMatch(d -> d.contains("修改關卡 1 個：level_1"))
                            && fixedV.diff().stream().anyMatch(d -> d.contains("修改我方角色")),
                    "修正逗號後三個檔案一起驗證 -> 通過（新卡 + 關卡獎勵 + 角色改名，跨檔案）");
            DataEditor.ApplyResult merged = session.apply();
            GameData now = server.repository().current().data();
            check(merged.ok() && now.card("new_card") != null && now.level("level_1").rewardCardIds().contains("new_card")
                            && now.character("hero").name().equals("勇者改") && ed.diskDifferences().isEmpty(),
                    "套用成功：磁碟上的修改（修正後）與編輯區的修改一起上線，磁碟 = 線上版本");

            // 接手之後磁碟又被改 -> 拒絕
            session.setText("cards.json", session.text("cards.json"));
            Files.writeString(gd.resolve("levels.json"), ed.currentText("levels.json") + "\n", StandardCharsets.UTF_8);   // 只差換行：內容相同
            check(ed.diskDifferences().isEmpty(), "磁碟上只差換行 / 空白 -> 不算不同");
            Files.writeString(gd.resolve("levels.json"), "{ 壞", StandardCharsets.UTF_8);
            EditSession s2 = new EditSession(ed);
            s2.openDiskVersions();
            Files.writeString(gd.resolve("levels.json"), "{ 又壞了", StandardCharsets.UTF_8);                    // 開啟之後磁碟又被改
            s2.setText("levels.json", ed.currentText("levels.json"));
            s2.validate();
            DataEditor.ApplyResult again = s2.apply();
            check(!again.ok() && again.conflict() && again.message().contains("levels.json"),
                    "開啟磁碟版本之後磁碟又被修改 -> 拒絕套用，不會蓋掉新的修改");

            // 選項二：以線上版本覆寫磁碟
            String before = server.repository().current().version();
            DataEditor.ApplyResult overwritten = ed.overwriteDiskWithOnline();
            check(overwritten.ok() && overwritten.message().contains("levels.json") && ed.diskDifferences().isEmpty()
                            && Files.readString(gd.resolve("levels.json"), StandardCharsets.UTF_8).equals(ed.currentText("levels.json"))
                            && server.repository().current().version().equals(before) && !Files.exists(gd.resolve("levels.json.tmp")),
                    "以線上版本覆寫磁碟：只寫不同的檔案，線上版本不變（" + overwritten.message() + "）");
            GameDataRepository.ReloadResult ok = server.reloadData();
            check(ok.ok() && !ok.changed(), "覆寫後重新載入 -> 成功，資料沒有變更");
            check(ed.overwriteDiskWithOnline().message().contains("不需要覆寫"), "磁碟和線上相同時不寫任何檔案");
        }
    }

    // ------------------------------------------------------------------
    // 重新載入成功後，編輯器逐檔整理（開啟磁碟版本 -> 磁碟修好 -> 重新載入）
    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void rebaseAfterReload(GameData data) throws Exception {
        checker.section("[重新載入成功後，編輯器逐檔更新]");
        Path store = TestEnv.cleanServerStore(data);
        Path gd = store.resolve("gamedata");
        try (GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000))) {
            server.setLogger(null);
            server.start();
            DataEditor ed = new DataEditor(server);
            String cards = ed.currentText("cards.json");
            EditSession session = new EditSession(ed);

            // 1. 磁碟改壞 -> 重新載入失敗 -> 在編輯器開啟磁碟版本
            String broken = cards.replaceFirst("\"cost\": 1,", "\"cost\": 1");
            Files.writeString(gd.resolve("cards.json"), broken, StandardCharsets.UTF_8);
            check(!server.reloadData().ok(), "（前提）磁碟上的 cards.json 改壞，重新載入失敗");
            session.openDiskVersions();
            check(session.dirtyFiles().equals(List.of("cards.json")), "（前提）在編輯器開啟磁碟版本：cards.json 被當成修改");

            // 2. 回 VSCode 修好（同時也改了另一張卡、和 levels.json）-> 重新載入成功
            String fixedOnDisk = edit(cards, root -> ((List<Object>) root.get("cards")).stream().map(o -> (Map<String, Object>) o)
                    .filter(m -> "chain_slash".equals(m.get("id"))).forEach(m -> m.put("cost", 3L)));
            String levelsOnDisk = edit(ed.currentText("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0)).put("name", "從 VSCode 改的"));
            Files.writeString(gd.resolve("cards.json"), fixedOnDisk, StandardCharsets.UTF_8);
            Files.writeString(gd.resolve("levels.json"), levelsOnDisk, StandardCharsets.UTF_8);
            check(server.reloadData().changed(), "（前提）磁碟修好後重新載入成功，線上換成新版本");
            EditSession.Rebase rb = session.rebase();
            boolean allOnline = true;
            for (String f : DataFingerprint.FILES) {
                allOnline &= session.text(f).equals(ed.currentText(f));
            }
            check(allOnline && !session.isDirty() && rb.kept().isEmpty() && session.baseVersion().equals(server.repository().current().version())
                            && session.diskFiles().isEmpty(),
                    "三個檔案都是新的線上內容，沒有任何檔案被標成已修改，基準版本更新為新版本（更新：" + rb.updated() + "）");
            check(rb.updated().contains("cards.json") && rb.updated().contains("levels.json") && !rb.updated().contains("characters.json"),
                    "沒被修改的 levels.json 也換成新的線上內容（不會因為 cards.json 被視為修改而整組停住）");

            // 3. 修改的內容剛好和新版本相同（只差空白）-> 視為已經上線
            String sameAsNext = edit(ed.currentText("characters.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("players")).get(0)).put("name", "勇者二號"));
            session.setText("characters.json", sameAsNext.replace("\n", "\n  "));            // 縮排不同，內容相同
            Files.writeString(gd.resolve("characters.json"), sameAsNext, StandardCharsets.UTF_8);
            server.reloadData();
            EditSession.Rebase rb2 = session.rebase();
            check(rb2.kept().isEmpty() && !session.isDirty() && session.text("characters.json").equals(ed.currentText("characters.json")),
                    "修改的內容和新的線上版本相同（正規化指紋）-> 視為已經上線，不再算作修改");

            // 4. 修改和新的線上版本不同 -> 保留並提示
            String mine = edit(ed.currentText("characters.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("players")).get(0)).put("hp", 77L));
            session.setText("characters.json", mine);
            Files.writeString(gd.resolve("levels.json"), edit(ed.currentText("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0)).put("name", "又改了")), StandardCharsets.UTF_8);
            String baseBefore = session.baseVersion();
            server.reloadData();
            EditSession.Rebase rb3 = session.rebase();
            String hint = ConsoleModel.rebaseText(rb3, server.repository().labelOf(server.repository().current().version()));
            check(rb3.kept().equals(List.of("characters.json")) && session.text("characters.json").equals(mine)
                            && session.text("levels.json").equals(ed.currentText("levels.json")) && session.baseVersion().equals(baseBefore)
                            && hint.contains("characters.json") && hint.contains("以舊版本為基礎，套用會被拒絕，請先複製保存後按「放棄修改」"),
                    "修改和新版本不同 -> 只保留 characters.json 的修改並提示（其他檔案照樣更新）：" + hint.replace("\n", " "));

            // 5. 開啟磁碟版本後在編輯器裡修好，同時有人在 VSCode 也做了相同的修正 -> 內容相同，視為已經上線
            EditSession s5 = new EditSession(ed);
            String online5 = ed.currentText("cards.json");
            Files.writeString(gd.resolve("cards.json"), online5.replaceFirst("\"cost\": 1,", "\"cost\": 1"), StandardCharsets.UTF_8);
            server.reloadData();
            s5.openDiskVersions();
            String fix = edit(online5, root -> ((List<Object>) root.get("cards")).stream().map(o -> (Map<String, Object>) o)
                    .filter(m -> "light_slash".equals(m.get("id"))).forEach(m -> m.put("cost", 2L)));
            s5.setText("cards.json", fix);                                     // 在編輯器裡修好（而且改了費用）
            Files.writeString(gd.resolve("cards.json"), Json.write(Json.parse(fix)), StandardCharsets.UTF_8);
            server.reloadData();
            EditSession.Rebase rb5 = s5.rebase();
            check(rb5.kept().isEmpty() && !s5.isDirty() && s5.text("cards.json").equals(ed.currentText("cards.json")),
                    "開啟磁碟版本後在編輯器修好、磁碟也修成相同內容 -> 視為已經上線，沒有修改");
        }
    }

    // ------------------------------------------------------------------
    // 版本資訊：v12、來源、差異摘要、備註、再次上線、依最後一次上線淘汰、舊資料相容
    // ------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    static void versionInfo(GameData data) throws Exception {
        checker.section("[資料版本資訊（meta.json）]");
        Path store = TestEnv.cleanServerStore(data);
        Path gd = store.resolve("gamedata");
        Path versionsDir = store.resolve("gamedata_versions");
        List<ServerEvent> events = Collections.synchronizedList(new ArrayList<>());
        GameServer server = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000));
        server.setLogger(null);
        server.addEventListener(events::add);
        server.start();
        DataEditor ed = new DataEditor(server);
        GameDataRepository repo = server.repository();
        VersionInfo v1 = repo.versions().get(0);
        check(repo.versions().size() == 1 && v1.seq() == 1 && v1.source() == VersionSource.STARTUP && v1.summary().equals(List.of("初始版本"))
                        && v1.activations().size() == 1 && Files.exists(versionsDir.resolve(v1.name()).resolve("meta.json")),
                "啟動載入 -> v1（來源「啟動載入」、摘要「初始版本」），資料夾裡有 meta.json：" + v1.line());

        // 編輯器套用 + 備註
        EditSession session = new EditSession(ed);
        session.setText("cards.json", edit(ed.currentText("cards.json"), root -> ((List<Object>) root.get("cards")).stream()
                .map(o -> (Map<String, Object>) o).filter(m -> "crushing_blow".equals(m.get("id")))
                .forEach(m -> ((Map<String, Object>) ((List<Object>) m.get("dice")).get(0)).put("max", 8L))));
        session.validate();
        DataEditor.ApplyResult applied = session.apply("粉碎打擊上限 9 → 8");
        VersionInfo v2 = repo.info(repo.current().version()).orElseThrow();
        check(applied.ok() && v2.seq() == 2 && v2.source() == VersionSource.EDITOR && v2.summary().equals(List.of("修改卡牌 1 張：crushing_blow"))
                        && v2.note().equals("粉碎打擊上限 9 → 8") && v2.createdAt().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d"),
                "編輯器套用 -> v2：來源、差異摘要（沿用編輯器的差異比對）、備註、建立時間");
        check(v2.line().matches("v2　\\d\\d/\\d\\d \\d\\d:\\d\\d　編輯器套用　修改卡牌 1 張：crushing_blow　（粉碎打擊上限 9 → 8）")
                        && v2.fp8().length() == 8 && repo.currentLine().equals(v2.line()),
                "顯示格式：" + v2.line() + "　［指紋 " + v2.fp8() + " 另外以灰色小字顯示］");
        Map<String, Object> meta = (Map<String, Object>) JsonFiles.read(versionsDir.resolve(v2.name()).resolve("meta.json"));
        check(meta.keySet().containsAll(List.of("seq", "createdAt", "source", "summary", "note", "activations"))
                        && "EDITOR".equals(meta.get("source")) && ((List<Object>) meta.get("activations")).size() == 1,
                "meta.json 欄位：seq / createdAt / source / summary / note / activations");
        check(applied.message().contains("v2（" + v2.fp8() + "）") && events.stream().anyMatch(e -> e.message().contains("已載入新版本 v2")),
                "套用結果與事件日誌改用 v2 的寫法");

        // 重新載入（磁碟）
        Files.writeString(gd.resolve("levels.json"), edit(ed.currentText("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0)).put("name", "改名")), StandardCharsets.UTF_8);
        server.reloadData();
        VersionInfo v3 = repo.info(repo.current().version()).orElseThrow();
        check(v3.seq() == 3 && v3.source() == VersionSource.RELOAD && v3.line().contains("重新載入（磁碟）　修改關卡 1 個：level_1"),
                "在磁碟改檔後重新載入 -> " + v3.line());
        String failText = ConsoleModel.reloadFailureText("x", List.of(), ed.currentShortVersion());
        check(failText.contains("線上版本維持 v3（" + v3.fp8() + "）"), "重新載入的對話框改用 v3 的寫法");

        // 還原 v1：內容相同 -> 不產生新資料夾，v1 加一筆上線紀錄
        int dirsBefore = repo.versions().size();
        DataEditor.ApplyResult restored = ed.restore(v1.name());
        VersionInfo v1again = repo.info(v1.version()).orElseThrow();
        check(restored.ok() && repo.versions().size() == dirsBefore && repo.current().version().equals(v1.version())
                        && v1again.seq() == 1 && v1again.activations().size() == 2
                        && v1again.lastActivation().source() == VersionSource.RESTORE && repo.versions().get(0).seq() == 1,
                "還原 v1：指紋相同不產生新資料夾，v1 的 activations 多一筆，排到清單最前面");
        check(v1again.line().matches("v1（\\d\\d/\\d\\d \\d\\d:\\d\\d 還原後再次上線）　.*啟動載入　初始版本")
                        && restored.message().startsWith("還原 v1"), "清單顯示：" + v1again.line());
        server.close();

        // 重啟：線上版本沒變 -> 不算再次上線；之後的新版本流水號延續
        GameServer again = new GameServer(0, store, new GameServer.Options("127.0.0.1", 10, 10, 5000));
        again.setLogger(null);
        GameDataRepository repo2 = again.repository();
        check(repo2.info(v1.version()).orElseThrow().activations().size() == 2, "重啟後線上版本沒變：不加上線紀錄");
        Files.writeString(gd.resolve("levels.json"), edit(repo2.current().fileTexts().get("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(1)).put("name", "重啟後")), StandardCharsets.UTF_8);
        again.reloadData();
        check(repo2.info(repo2.current().version()).orElseThrow().seq() == 4, "重啟後新版本的流水號延續 -> v4");

        // 依最後一次上線淘汰：做到 KEEP_VERSIONS 個版本，還原最舊的 v1，再多一版 -> 刪掉的是 v2 而不是剛還原的 v1
        int k = 0;
        while (repo2.versions().size() < GameDataRepository.KEEP_VERSIONS) {
            final int idx = k++;
            Files.writeString(gd.resolve("levels.json"), edit(repo2.current().fileTexts().get("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(2)).put("name", "第 " + idx + " 次")), StandardCharsets.UTF_8);
            again.reloadData();
        }
        new DataEditor(again).restore(v1.name());
        Files.writeString(gd.resolve("levels.json"), edit(repo2.current().fileTexts().get("levels.json"), root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(3)).put("name", "最後一版")), StandardCharsets.UTF_8);
        again.reloadData();
        List<Integer> seqs = repo2.versions().stream().map(VersionInfo::seq).toList();
        check(seqs.size() == GameDataRepository.KEEP_VERSIONS && seqs.contains(1) && !seqs.contains(2) && seqs.contains(3),
                "依最後一次上線淘汰：剛還原過的 v1 保留，最久沒上線的 v2 被刪除（保留 " + seqs.size() + " 版）");
        again.close();

        // 舊資料相容：沒有 meta.json 的版本資料夾
        Path legacyStore = TestEnv.cleanServerStore(data);
        Path lv = legacyStore.resolve("gamedata_versions");
        Path a = lv.resolve("r1_aaaaaaaaaaaaaaaa");
        Path b = lv.resolve("r1_bbbbbbbbbbbbbbbb");
        for (Path dir : List.of(a, b)) {
            Files.createDirectories(dir);
            for (String f : DataFingerprint.FILES) {
                Files.copy(legacyStore.resolve("gamedata").resolve(f), dir.resolve(f));
            }
        }
        Files.writeString(b.resolve("levels.json"), edit(Files.readString(b.resolve("levels.json"), StandardCharsets.UTF_8),
                root -> ((Map<String, Object>) ((List<Object>) root.get("levels")).get(0)).put("name", "舊的 B")), StandardCharsets.UTF_8);
        Files.setLastModifiedTime(a, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L));
        Files.setLastModifiedTime(b, java.nio.file.attribute.FileTime.fromMillis(1_700_000_100_000L));
        GameDataRepository legacy = new GameDataRepository(legacyStore.resolve("gamedata"), lv);
        VersionInfo la = legacy.versions().stream().filter(v -> v.name().equals(a.getFileName().toString())).findFirst().orElseThrow();
        VersionInfo lb = legacy.versions().stream().filter(v -> v.name().equals(b.getFileName().toString())).findFirst().orElseThrow();
        check(la.seq() == 1 && lb.seq() == 2 && la.source() == VersionSource.UNKNOWN && lb.source() == VersionSource.UNKNOWN
                        && Files.exists(a.resolve("meta.json")) && la.line().contains("未知"),
                "沒有 meta.json 的舊版本：依修改時間補上流水號 v1、v2，來源「未知」");
    }
}
