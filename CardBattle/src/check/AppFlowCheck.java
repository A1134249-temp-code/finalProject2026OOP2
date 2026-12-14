package check;

import data.GameVersion;
import data.TransferCodes;
import data.DataException;
import data.DataLoader;
import data.GameData;
import data.SaveCodec;
import data.LevelDef;
import data.LeaderboardCache;
import data.PersonalHistory;
import net.OnlineService;
import net.ServerEndpoint;
import net.SocketClient;
import server.GameServer;
import data.PlayerSave;
import entity.CombatDice;
import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;
import gui.controller.GameController;
import gui.scene.AppController;
import gui.scene.AppFactory;
import gui.scene.AppRoot;
import gui.scene.CardTile;
import gui.scene.CompactRow;
import gui.scene.LevelTreeLayout;
import gui.scene.NodeTreeCanvas;
import gui.scene.PartyOverlay;
import gui.scene.ChoiceOverlay;
import gui.scene.ResultOverlay;
import gui.scene.TextPanel;
import gui.scene.WireButton;
import gui.view.GameScreen;
import gui.view.RightClickSupport;
import gui.view.SpeedDiceButton;
import gui.view.TutorialLayer;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 外圍 GUI 與遊戲流程整合檢查（無螢幕環境）：繼承碼、主畫面、隊伍整備、木偶訓練場、節點選關、結算面板，
 * 以及「反覆進出戰鬥時舊戰鬥的背景執行緒與 GuiCommandSource 都會被乾淨釋放」。
 * 全程使用暫存資料夾，不會動到專案裡的 player_save.json。
 * 執行: java -Djava.awt.headless=true -cp out check.AppFlowCheck
 */
public class AppFlowCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）
    private static final AtomicReference<Throwable> EDT_ERROR = new AtomicReference<>();

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static void section(String title) {
        checker.section(title);
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------
    private static <T> T edt(Supplier<T> s) throws Exception {
        AtomicReference<T> r = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> r.set(s.get()));
        return r.get();
    }

    private static void edt(Runnable r) throws Exception {
        SwingUtilities.invokeAndWait(r);
    }

    private static void waitUntil(BooleanSupplier cond, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) {
                out.add(type.cast(c));
            }
            if (c instanceof Container cc) {
                out.addAll(findAll(cc, type));
            }
        }
        return out;
    }

    private static WireButton button(Container root, String text) {
        return findAll(root, WireButton.class).stream().filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new AssertionError("找不到按鈕：" + text));
    }

    private static boolean hasLabel(Container root, String containing) {
        return findAll(root, JLabel.class).stream().anyMatch(l -> l.getText() != null && l.getText().contains(containing));
    }

    private static String labelsOf(Container root) {
        StringBuilder sb = new StringBuilder();
        findAll(root, JLabel.class).forEach(l -> sb.append(l.getText()).append('|'));
        return sb.toString();
    }

    private static void layoutAll(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container cc) {
                layoutAll(cc);
            }
        }
    }

    private static void rightClick(Component c) {
        c.dispatchEvent(new MouseEvent(c, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, 5, 5, 1, false,
                MouseEvent.BUTTON3));
    }

    private static void leftRelease(Component c, Point p) {
        if (c.getWidth() == 0 || c.getHeight() == 0) {          // 版面尚未計算的元件（剛重建）：給它預設大小
            c.setSize(c.getPreferredSize());
        }
        c.dispatchEvent(new MouseEvent(c, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, p.x, p.y, 1, false,
                MouseEvent.BUTTON1));
    }

    private static GameServer server;
    private static OnlineService online;

    /** 模擬「在別台電腦繼承」：把 save 放到 Server 的雲端存檔，再用它的繼承碼走真正的輸入流程（Socket 還原 → 覆蓋本機）。 */
    private static void adopt(AppController ctl, PlayerSave save) throws Exception {
        server.cloudSaves().put(save.transferCode(), SaveCodec.toJson(save));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        edt(() -> ctl.importTransferCode(save.transferCode(), problem -> {
            result.set(problem == null ? "ok" : problem);
            latch.countDown();
        }));
        check(latch.await(8, TimeUnit.SECONDS) && "ok".equals(result.get()), "（前置）以繼承碼載入測試存檔 " + save.displayName() + " -> " + result.get());
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static Path copyData(Path from) throws Exception {
        Path dir = Files.createTempDirectory("cardbattle-appcheck");
        try (var stream = Files.list(from)) {
            for (Path p : stream.toList()) {
                if (Files.isRegularFile(p)) {
                    Files.copy(p, dir.resolve(p.getFileName()));
                }
            }
        }
        weakenLevelOne(dir);
        return dir;
    }

    /**
     * 只針對「暫存資料夾裡的副本」：新增一隻 HP 4 的訓練木偶並讓 level_1 只剩它一隻，
     * 這樣自動操作的機器人可以穩定打贏（正式資料 resources/data 不受影響）。
     */
    private static void weakenLevelOne(Path dir) throws Exception {
        Path characters = dir.resolve("characters.json");
        String text = Files.readString(characters, StandardCharsets.UTF_8);
        String weak = "{ \"id\": \"puppet_weak\", \"name\": \"木偶\", \"iconPath\": \"characters/puppet.png\","
                + " \"hp\": 4, \"speedMin\": 5, \"speedMax\": 6, \"diceCount\": 1,"
                + " \"slashRes\": 1.0, \"pierceRes\": 1.0, \"bluntRes\": 1.0, \"maxCost\": 5, \"startCost\": 3, \"costRegen\": 2,"
                + " \"deckCardIds\": [\"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\","
                + " \"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\", \"puppet_smash\"] },\n    ";
        text = text.replaceFirst("\"enemies\": \\[\\s*", java.util.regex.Matcher.quoteReplacement("\"enemies\": [\n    " + weak));     // 敵方角色放在 enemies 陣列
        Files.writeString(characters, text, StandardCharsets.UTF_8);

        Path levels = dir.resolve("levels.json");
        String lv = Files.readString(levels, StandardCharsets.UTF_8);
        String old = "{ \"characterId\": \"puppet\", \"name\": \"木偶A\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶B\" }\n      ],\n      \"rewardCardIds\": [\"swift_stab\"]";
        if (!lv.contains(old)) {
            throw new AssertionError("levels.json 格式變了，檢查程式的測試資料改寫失效");
        }
        lv = lv.replace(old, "{ \"characterId\": \"puppet_weak\", \"name\": \"木偶A\" }\n      ],\n      \"rewardCardIds\": [\"swift_stab\"]");
        Files.writeString(levels, lv, StandardCharsets.UTF_8);
    }

    private static boolean resultShown(AppFactory.App app) {
        return app.root().topOverlay() instanceof ResultOverlay;
    }

    private static long liveBattleThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals("battle-thread") && t.isAlive()).count();
    }

    // ------------------------------------------------------------------
    // 機器人：用 GUI 操作打完一場戰鬥
    // ------------------------------------------------------------------
    private static void playUntilResult(AppFactory.App app, boolean attack, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        GameController ctl = app.controller().battle();
        GameScreen screen = app.root().battleScreen();
        screen.setAnimationSpeed(80);
        while (!resultShown(app) && System.currentTimeMillis() < end) {
            waitUntil(() -> resultShown(app) || screen.getStateAPanel().getStartAction().isEnabled(), 8000);
            if (resultShown(app)) {
                break;
            }
            if (attack) {
                assignAll(app, screen, ctl);
            }
            if (!edt(() -> screen.getStateAPanel().getStartAction().isEnabled())) {
                continue;
            }
            edt(ctl::onStartClash);
            waitUntil(() -> resultShown(app) || screen.getStateAPanel().getStartAction().isEnabled(), 20000);
        }
    }

    private static void assignAll(AppFactory.App app, GameScreen screen, GameController ctl) throws Exception {
        Set<String> allyNames = Set.of("勇者", "盾兵");
        for (int guard = 0; guard < 8; guard++) {
            SpeedDice free = edt(() -> findAll(screen.getStateAPanel(), SpeedDiceButton.class).stream()
                    .map(SpeedDiceButton::getDie)
                    .filter(d -> allyNames.contains(d.getOwner().getName()) && d.getOwner().isAlive() && !d.isLoaded())
                    .findFirst().orElse(null));
            if (free == null || resultShown(app)) {
                return;
            }
            edt(() -> ctl.onAllyDiceClicked(free));
            // 我方使用共用預設牌組（含防禦卡），所以依「真正的手牌位置」挑一張還沒配置、付得起的攻擊卡
            List<AbstractButton> hand = edt(() -> findAll(screen.getStateBPanel(), AbstractButton.class).stream()
                    .filter(b -> b.getClass().getSimpleName().equals("HandCardButton")).toList());
            SpeedDiceButton target = edt(() -> findAll(screen.getStateBPanel(), SpeedDiceButton.class).stream()
                    .filter(b -> !allyNames.contains(b.getDie().getOwner().getName()) && b.isEnabled())
                    .findFirst().orElse(null));
            int pick = edt(() -> {
                GameCharacter owner = free.getOwner();
                int budget = owner.getCost() - owner.equippedCost();
                int fallback = -1;
                for (int i = 0; i < owner.getHand().size(); i++) {
                    Card c = owner.getHand().get(i);
                    if (c.getCost() > budget || owner.findDiceHolding(c) != null) {
                        continue;
                    }
                    if (c.getDice().stream().anyMatch(CombatDice::isAttack)) {
                        return i;
                    }
                    if (fallback < 0) {
                        fallback = i;
                    }
                }
                return fallback;
            });
            if (hand.size() <= pick || pick < 0 || target == null) {
                edt(ctl::onCancelRequested);
                // 這顆骰子沒辦法配置，後面的骰子也不再嘗試，避免無窮迴圈
                return;
            }
            edt(() -> Checker.click(hand.get(pick)));
            edt(() -> Checker.click(target));
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled() || resultShown(app), 5000);
        }
    }

    // ------------------------------------------------------------------
    public static void main(String[] args) throws Exception {
        checker = new Checker("AppFlowCheck", args);
        Path dir = copyData(TestEnv.cleanDataDir());
        GameData data = DataLoader.load(dir);
        PlayerSave fresh = DataLoader.loadSave(data, dir).save();
        // 行程內的真 Server（隨機 port、臨時資料夾），GUI 走真正的 Socket
        Path storeDir = TestEnv.cleanServerStore(data, dir);     // 暫存的乾淨榜單與雲端存檔；伺服器資料 = 這份（改寫過的）資料
        server = new GameServer(0, storeDir, new GameServer.Options("127.0.0.1", 1000, 1000, 10_000));
        server.setLogger(null);
        server.start();
        online = new OnlineService(data, new SocketClient(new ServerEndpoint("127.0.0.1", server.getPort()), 700, 3000),
                new LeaderboardCache(dir.resolve(LeaderboardCache.FILE_NAME)), new PersonalHistory(dir.resolve(PersonalHistory.FILE_NAME)));

        AtomicReference<AppFactory.App> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((t, e) -> EDT_ERROR.set(e));
            AppFactory.App app = AppFactory.create(data, dir, fresh, online);
            app.root().setSize(1180, 880);
            ref.set(app);
        });
        AppFactory.App app = ref.get();
        AppController ctl = app.controller();
        List<String> clip = new ArrayList<>();
        ctl.setClipboard(clip::add);
        ctl.setSeeds(() -> 20260101L);
        edt(() -> {
            ctl.showMainMenu();
            layoutAll(app.root());
        });

        treeLayoutChecks(data);
        mainMenuChecks(app, ctl, dir, data, clip);
        tutorialChecks(app, ctl, dir);
        deckBuildChecks(app, ctl, dir, data);
        sandboxChecks(app, ctl, dir, data);
        levelSelectChecks(app, ctl, dir, data);
        battleFlowChecks(app, ctl, dir, data);
        deckGuardAndPartyChecks(app, ctl, dir, data);
        retreatChecks(app, ctl, dir, data);
        releaseChecks(app, ctl);

        section("EDT 例外");
        check(EDT_ERROR.get() == null, "整個流程中 EDT 沒有未捕捉的例外" + (EDT_ERROR.get() == null ? "" : "：" + EDT_ERROR.get()));

        if (EDT_ERROR.get() != null) {
            EDT_ERROR.get().printStackTrace();
        }
        System.exit(checker.finish());
    }

    // ------------------------------------------------------------------
    private static void treeLayoutChecks(GameData data) {
        section("節點樹排版（純邏輯）");
        LevelTreeLayout t = new LevelTreeLayout(data.levels());
        var n = t.nodes();
        check(n.get("level_1").tier() == 0 && n.get("level_2").tier() == 1 && n.get("level_3").tier() == 1
                && n.get("level_4").tier() == 2, "tier：L1=0, L2=L3=1, L4=2（前置條件的最大 tier + 1）");
        check(Math.abs(n.get("level_1").fx() - 0.5) < 1e-9, "單一節點置中（fx=1/2）");
        check(Math.abs(n.get("level_2").fx() - 1 / 3.0) < 1e-9 && Math.abs(n.get("level_3").fx() - 2 / 3.0) < 1e-9,
                "同層兩個節點均分（1/3、2/3）");
        check(t.edges().size() == 4, "連線數 = 前置關卡數：" + t.edges().size());

        // 動態新增：不改任何 GUI 程式，只多幾個 LevelDef
        List<LevelDef> more = new ArrayList<>(data.levels());
        more.add(new LevelDef("level_5", "分支 A", List.of(List.of("level_4")), List.of(), List.of()));
        more.add(new LevelDef("level_6", "分支 B", List.of(List.of("level_4")), List.of(), List.of()));
        more.add(new LevelDef("level_7", "分支 C", List.of(List.of("level_4")), List.of(), List.of()));
        more.add(new LevelDef("level_8", "匯流", List.of(List.of("level_5"), List.of("level_6", "level_7")), List.of(), List.of()));
        LevelTreeLayout t2 = new LevelTreeLayout(more);
        check(t2.nodes().size() == 8 && t2.tierCount() == 5, "新增 4 個關卡 -> 8 個節點、5 層：" + t2.nodes().size() + "/" + t2.tierCount());
        check(t2.nodes().get("level_5").tierSize() == 3 && Math.abs(t2.nodes().get("level_6").fx() - 0.5) < 1e-9,
                "新增的同層三個分支自動三等分（中間 = 1/2）");
        check(t2.edges().size() == 4 + 3 + 3, "連線自動增加（含 AND / OR 前置）：" + t2.edges().size());
        NodeTreeCanvas canvas = new NodeTreeCanvas();
        canvas.setLevels(more);
        check(canvas.getPreferredSize().height > new NodeTreeCanvas() {{ setLevels(data.levels()); }}.getPreferredSize().height,
                "畫布尺寸隨層數自動長高");
    }

    private static void mainMenuChecks(AppFactory.App app, AppController ctl, Path dir, GameData data, List<String> clip) throws Exception {
        section("主畫面：玩家名稱、繼承碼、雲端狀態");
        String oldTag = ctl.save().playerTag();
        check(app.root().currentScene().equals(AppRoot.MAIN), "啟動後顯示主畫面");
        check(app.main().playerLabel().getText().equals("Player#" + oldTag), "左上顯示玩家：" + app.main().playerLabel().getText());
        check(oldTag.matches("\\d{4}"), "Tag 是 4 位數字：" + oldTag);

        // 修改名稱
        edt(() -> Checker.click(app.main().renameButton()));
        TextPanel panel = (TextPanel) app.root().topOverlay();
        edt(() -> panel.setText("A#B"));
        edt(() -> Checker.click(button(panel, "確定")));
        check(app.root().topOverlay() == panel && !panel.errorText().isBlank(), "名稱含 # 被拒絕並顯示錯誤：" + panel.errorText());
        edt(() -> panel.setText("   "));
        edt(() -> Checker.click(button(panel, "確定")));
        check(app.root().topOverlay() == panel, "空白名稱被拒絕");
        edt(() -> panel.setText("勇者小明"));
        edt(() -> Checker.click(button(panel, "確定")));
        check(app.root().overlayCount() == 0, "有效名稱送出後面板關閉");
        check(app.main().playerLabel().getText().equals("勇者小明#" + oldTag), "只改 # 前面的名稱，Tag 不變：" + app.main().playerLabel().getText());
        String json = Files.readString(dir.resolve("player_save.json"), StandardCharsets.UTF_8);
        check(json.contains("\"playerName\": \"勇者小明\"") && json.contains("\"playerTag\": \"" + oldTag + "\""), "已寫入 player_save.json");

        // 固定繼承碼
        String fixedCode = ctl.save().transferCode();
        check(fixedCode.matches("CB-[A-Z0-9]{4}-[A-Z0-9]{4}") && app.main().codeLabel().getText().equals(fixedCode),
                "主畫面左下顯示固定繼承碼：" + app.main().codeLabel().getText());
        check(DataLoader.loadSave(data, dir).save().transferCode().equals(fixedCode), "繼承碼存在 player_save.json 裡");
        check(online.awaitIdle(5000) && server.cloudSaves().get(fixedCode) != null
                        && String.valueOf(server.cloudSaves().get(fixedCode)).contains("勇者小明"),
                "改名後，最新存檔已在背景同步到 Server 的雲端存檔（key = 繼承碼）");
        waitUntil(() -> app.main().cloudLabel().getText().contains("已同步"), 3000);
        check(app.main().cloudLabel().getText().contains("已同步"), "主畫面顯示雲端備份狀態：" + app.main().cloudLabel().getText());

        // 複製繼承碼
        edt(() -> Checker.click(app.main().copyButton()));
        check(clip.size() == 1 && clip.get(0).equals(fixedCode), "複製按鈕把固定繼承碼交給剪貼簿");
        check(app.main().feedbackLabel().getText().contains("已複製"), "有簡短文字回饋：" + app.main().feedbackLabel().getText());

        // 修改名稱 / 輸入繼承碼彈窗：極簡（沒有提示文字、沒有取消鈕、只有置中的確定）
        edt(() -> Checker.click(app.main().renameButton()));
        TextPanel mini = (TextPanel) app.root().topOverlay();
        edt(() -> layoutAll(app.root()));
        check(findAll(mini, WireButton.class).size() == 1 && findAll(mini, WireButton.class).get(0).getText().equals("確定"),
                "彈窗只有一顆「確定」，沒有「取消」");
        check(!hasLabel(mini, "只會修改") && !hasLabel(mini, "Tag #") && !hasLabel(mini, "貼上") && findAll(mini, JLabel.class).stream()
                .filter(l -> l.getText() != null && !l.getText().isBlank()).count() == 1, "彈窗沒有灰色說明文字，只剩標題");
        WireButton okBtn = findAll(mini, WireButton.class).get(0);
        java.awt.Rectangle okB = edt(() -> SwingUtilities.convertRectangle(okBtn.getParent(), okBtn.getBounds(), mini));
        java.awt.Rectangle boxB = edt(() -> mini.getComponent(0).getBounds());
        check(Math.abs((okB.x + okB.width / 2) - (boxB.x + boxB.width / 2)) <= 3, "「確定」置中");
        edt(() -> leftRelease(mini, new Point(boxB.x + 20, boxB.y + 20)));
        check(app.root().topOverlay() == mini, "左鍵點在面板內容上不會關閉");
        edt(() -> leftRelease(mini, new Point(3, 3)));
        check(app.root().overlayCount() == 0, "左鍵點面板外的遮罩 -> 取消並關閉");
        check(app.main().playerLabel().getText().equals("勇者小明#" + oldTag), "取消不改名");
        edt(() -> Checker.click(app.main().renameButton()));
        TextPanel mini2 = (TextPanel) app.root().topOverlay();
        edt(() -> rightClick(mini2));
        check(app.root().overlayCount() == 0, "右鍵任意處 -> 取消並關閉");
        edt(() -> Checker.click(app.main().renameButton()));
        TextPanel mini3 = (TextPanel) app.root().topOverlay();
        edt(() -> rightClick(button(mini3, "確定")));
        check(app.root().overlayCount() == 0, "右鍵點在按鈕上也能取消");

        // 輸入繼承碼：先試壞的（格式錯 / 查無此碼）
        PlayerSave before = ctl.save();
        edt(() -> Checker.click(app.main().inputButton()));
        TextPanel in = (TextPanel) app.root().topOverlay();
        edt(() -> in.setText("CB1.壞掉的.123"));
        edt(() -> Checker.click(button(in, "確定")));
        waitUntil(() -> !in.errorText().equals("處理中…"), 5000);
        check(app.root().topOverlay() == in && in.errorText().contains("格式") && ctl.save().equals(before),
                "格式錯誤的繼承碼：顯示錯誤、面板不關、存檔不變 -> " + in.errorText());
        edt(() -> in.setText("CB-ZZZZ-9999"));
        edt(() -> Checker.click(button(in, "確定")));
        waitUntil(() -> in.errorText().contains("找不到"), 5000);
        check(app.root().topOverlay() == in && in.errorText().contains("找不到") && ctl.save().equals(before),
                "查無此碼：顯示錯誤、面板不關、存檔不變 -> " + in.errorText());
        edt(() -> rightClick(in));
        check(app.root().overlayCount() == 0, "右鍵取消");

        // 好的繼承碼：另一個玩家、已通關 level_1、換了牌組；雲端存著它「最新」的樣子
        PlayerSave other = data.newPlayerSave(new java.util.Random(7)).withName("異地玩家")
                .withLevelCleared(data.level("level_1"));
        List<String> heroDeck = new ArrayList<>(other.decks().get("hero"));
        heroDeck.set(0, "swift_stab");
        other = other.withDeck("hero", heroDeck);
        final PlayerSave expected = other;
        server.cloudSaves().put(other.transferCode(), SaveCodec.toJson(other));
        edt(() -> Checker.click(app.main().inputButton()));
        TextPanel in2 = (TextPanel) app.root().topOverlay();
        edt(() -> in2.setText("  " + expected.transferCode().toLowerCase() + " "));
        edt(() -> Checker.click(button(in2, "確定")));
        waitUntil(() -> app.root().overlayCount() == 0, 5000);
        check(app.root().overlayCount() == 0, "有效繼承碼（含前後空白、小寫）被接受，面板關閉");
        check(ctl.save().equals(expected), "存檔已被 Server 上的最新存檔完全覆蓋");
        check(app.main().playerLabel().getText().equals(expected.displayName()) && app.main().codeLabel().getText().equals(expected.transferCode()),
                "主畫面玩家名稱與繼承碼更新：" + app.main().playerLabel().getText());
        PlayerSave onDisk = DataLoader.loadSave(data, dir).save();
        check(onDisk.equals(expected), "player_save.json 內容同步為雲端存檔的內容");

        edt(() -> ctl.showLevelSelect());
        check(app.levels().canvas().stateTexts().get("level_2").equals("open")
                && app.levels().canvas().stateTexts().get("level_1").equals("cleared"), "選關場景立即反映繼承來的通關進度（L1 已通關、L2 解鎖）");
        edt(() -> ctl.showDeckBuild());
        check(app.deck().workingDeck().get(0).equals("swift_stab"), "隊伍整備立即反映繼承來的牌組");
        edt(() -> ctl.showMainMenu());
    }

    /** 新手教學：主畫面入口、跟著玩家操作逐步提示、可以打完、不存檔不上傳。 */
    private static void tutorialChecks(AppFactory.App app, AppController ctl, Path dir) throws Exception {
        section("新手教學");
        edt(() -> {
            ctl.showMainMenu();
            layoutAll(app.root());
        });
        boolean newPlayer = ctl.save().clearedLevels().isEmpty();
        check(app.main().tutorialHint().getText().contains("新手教學") == newPlayer,
                "主畫面的「先玩新手教學」提示只在還沒通關任何關卡時顯示（目前通關 " + ctl.save().clearedLevels().size()
                        + " 關，提示：「" + app.main().tutorialHint().getText().trim() + "」）");
        byte[] saveBefore = Files.readAllBytes(dir.resolve("player_save.json"));
        int historyBefore = online.history().size();

        edt(() -> Checker.click(app.main().tutorialButton()));
        check(ctl.isTutorial() && ctl.battle() != null && app.root().currentScene().equals(AppRoot.BATTLE), "按「新手教學」進入教學戰鬥");
        GameController battle = ctl.battle();
        GameScreen screen = app.root().battleScreen();
        TutorialLayer guide = edt(screen::guideLayer);
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        edt(() -> layoutAll(app.root()));
        check(edt(() -> {
            var c = battle.contextWhileAwaiting();
            return c.getAllies().size() == 1 && c.getAllies().get(0).getName().equals("勇者")
                    && c.getEnemies().size() == 1 && c.getEnemies().get(0).getMaxHp() == 20;
        }), "教學戰鬥：勇者一人（不讀玩家隊伍）對一隻 HP 20 的木偶");
        check(AppController.loadTutorialData(AppController.DEFAULT_TUTORIAL).loadWarnings().isEmpty(),
                "教學資料 resources/tutorial/ 可以載入，沒有警告");
        // 固定 seed 要讓說明成立：勇者的速度骰都比木偶快（可以搶成拼點）、手牌有說明裡比較的輕斬與放血刺
        check(edt(() -> {
            var c = battle.contextWhileAwaiting();
            int fastestEnemy = c.aliveDice(c.getEnemies()).stream().mapToInt(SpeedDice::getSpeed).max().orElse(0);
            return c.aliveDice(c.getAllies()).stream().allMatch(d -> d.getSpeed() > fastestEnemy);
        }), "固定 seed：勇者的速度骰都比木偶快");
        List<String> firstHand = edt(() -> battle.contextWhileAwaiting().getAllies().get(0).getHand().stream().map(Card::getName).toList());
        check(firstHand.contains("輕斬"), "固定 seed：第 1 回合手牌有輕斬（" + firstHand + "）");
        check(firstHand.contains("放血刺"), "固定 seed：第 1 回合手牌有放血刺");
        check(edt(guide::isGuideVisible) && edt(guide::guideText).contains("練習戰鬥")
                        && edt(guide::guideButtons).equals(List.of("[下一步]", "[結束教學]")),
                "第一則提示：說明這是練習戰鬥，有「下一步」「結束教學」");

        String[][] infoSteps = {{"速度骰", "框出勇者的速度骰"}, {"敵人的意圖", "框出木偶的速度骰"}, {"出牌（1/3）", "提示點自己的速度骰"}};
        for (String[] step : infoSteps) {
            edt(() -> guide.clickGuideButton("下一步"));
            edt(() -> layoutAll(app.root()));
            check(edt(guide::guideText).contains(step[0]) && edt(guide::highlightBounds) != null,
                    "下一步 -> 「" + step[0] + "」，" + step[1]);
        }
        check(edt(guide::guideText).contains("應戰"), "固定 seed：第 1 回合木偶瞄準勇者，提示「應戰」");

        // 照著提示操作：點骰子 -> 選攻擊牌 -> 點敵人的骰子
        SpeedDice mine = edt(() -> findAll(screen.getStateAPanel(), SpeedDiceButton.class).stream().map(SpeedDiceButton::getDie)
                .filter(d -> d.getOwner().getName().equals("勇者") && !d.isLoaded()).findFirst().orElseThrow());
        edt(() -> battle.onAllyDiceClicked(mine));
        edt(() -> layoutAll(app.root()));
        check(edt(guide::guideText).contains("出牌（2/3）") && edt(guide::highlightBounds) != null, "點速度骰 -> 「出牌（2/3）」框出手牌");
        AbstractButton attackCard = edt(() -> {
            List<AbstractButton> hand = findAll(screen.getStateBPanel(), AbstractButton.class).stream()
                    .filter(b -> b.getClass().getSimpleName().equals("HandCardButton")).toList();
            List<Card> cards = mine.getOwner().getHand();
            for (int i = 0; i < cards.size() && i < hand.size(); i++) {
                if (cards.get(i).getDice().stream().anyMatch(CombatDice::isAttack) && cards.get(i).getCost() <= mine.getOwner().getCost()) {
                    return hand.get(i);
                }
            }
            return null;
        });
        edt(() -> Checker.click(attackCard));
        edt(() -> layoutAll(app.root()));
        check(edt(guide::guideText).contains("出牌（3/3）") && edt(guide::guideText).contains("拼點") && edt(guide::highlightBounds) != null,
                "選牌 -> 「出牌（3/3）」說明拼點 / 單方面，框出敵人資訊");
        SpeedDiceButton enemyDie = edt(() -> findAll(screen.getStateBPanel(), SpeedDiceButton.class).stream()
                .filter(b -> !b.getDie().getOwner().getName().equals("勇者") && b.isEnabled()).findFirst().orElseThrow());
        edt(() -> Checker.click(enemyDie));
        waitUntil(() -> guide.guideText().contains("出牌完成"), 5000);
        check(edt(guide::guideText).contains("出牌完成") && mine.isLoaded(), "點敵人的骰子 -> 配置完成，提示「出牌完成」");
        edt(() -> guide.clickGuideButton("下一步"));
        edt(() -> layoutAll(app.root()));
        check(edt(guide::guideText).contains("開始交鋒") && edt(guide::highlightBounds) != null, "下一步 -> 框出「開始交鋒」");

        screen.setAnimationSpeed(80);
        edt(battle::onStartClash);
        check(edt(guide::guideText).contains("交鋒演出"), "開始交鋒 -> 說明交鋒演出");
        waitUntil(() -> guide.guideText().contains("戰鬥紀錄") || resultShown(app), 20000);
        check(edt(guide::guideText).contains("戰鬥紀錄"), "第 2 回合開始 -> 說明戰鬥紀錄");
        edt(() -> guide.clickGuideButton("下一步"));
        check(edt(guide::guideText).contains("換你了"), "下一步 -> 「換你了」");
        edt(() -> guide.clickGuideButton("開始自己打"));
        check(!edt(guide::isGuideVisible) && ctl.tutorialGuide().isFinished(), "按「開始自己打」-> 提示關閉，交給玩家");

        playUntilResult(app, true, 60000);
        check(resultShown(app), "教學戰鬥可以打完並顯示結算");
        ResultOverlay r = (ResultOverlay) app.root().topOverlay();
        edt(() -> Checker.click(findAll(r, WireButton.class).stream().filter(b -> b.getText().equals("返回")).findFirst().orElseThrow()));
        check(app.root().currentScene().equals(AppRoot.MAIN) && ctl.battle() == null, "結算「返回」-> 回到主畫面");
        check(Arrays.equals(saveBefore, Files.readAllBytes(dir.resolve("player_save.json"))) && online.history().size() == historyBefore,
                "教學不寫存檔、不留個人紀錄");

        // 隨時可以結束教學；撤退回主畫面
        edt(() -> Checker.click(app.main().tutorialButton()));
        GameScreen again = app.root().battleScreen();
        waitUntil(() -> again.getStateAPanel().getStartAction().isEnabled(), 5000);
        TutorialLayer guide2 = edt(again::guideLayer);
        edt(() -> guide2.clickGuideButton("結束教學"));
        check(!edt(guide2::isGuideVisible) && ctl.tutorialGuide().isFinished(), "第一則就按「結束教學」-> 提示關閉");
        edt(() -> Checker.click(again.getStateAPanel().getRetreatButton()));
        edt(() -> Checker.click(((ChoiceOverlay) app.root().topOverlay()).button("確定撤退")));
        check(app.root().currentScene().equals(AppRoot.MAIN) && ctl.battle() == null, "教學中撤退 -> 回到主畫面");
    }

    private static void deckBuildChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("隊伍整備：組牌規則與存檔");
        edt(() -> {
            ctl.showDeckBuild();
            layoutAll(app.root());
        });
        var deck = app.deck();
        check(deck.currentCharacter().equals("hero") && deck.workingDeck().size() == 12, "進入後顯示第一位角色，牌組 12 張");
        long unlocked = data.cards().stream().filter(c -> ctl.save().unlockedCardIds().contains(c.id())).count();
        check(deck.pool().itemCount() == unlocked, "右側只列出已解鎖卡牌：" + deck.pool().itemCount() + "/" + unlocked);
        List<CompactRow> rows = findAll(deck.deckList(), CompactRow.class);
        check(rows.size() == 12, "左側固定 12 列（含空位）");

        // 移除一張
        String removed = deck.workingDeck().get(11);
        edt(() -> leftRelease(findAll(deck.deckList(), CompactRow.class).get(11), new Point(5, 5)));
        check(deck.workingDeck().size() == 11 && !deck.saveButton().isEnabled(), "點牌組中的卡移除 -> 11 張，儲存鈕停用");

        // 加回（同名上限 3）：先再移除一張變成 10 張，補一張輕斬湊成 3 張，再點輕斬就會被擋
        edt(() -> leftRelease(findAll(deck.deckList(), CompactRow.class).get(10), new Point(5, 5)));
        long lightBefore = deck.workingDeck().stream().filter("light_slash"::equals).count();
        while (lightBefore < 3) {
            CardTile t = findAll(deck.pool(), CardTile.class).stream().filter(c -> c.card().id().equals("light_slash")).findFirst().orElseThrow();
            edt(() -> leftRelease(t, new Point(5, 5)));
            lightBefore = deck.workingDeck().stream().filter("light_slash"::equals).count();
        }
        int sizeBefore = deck.workingDeck().size();
        CardTile target = findAll(deck.pool(), CardTile.class).stream().filter(c -> c.card().id().equals("light_slash")).findFirst().orElseThrow();
        edt(() -> leftRelease(target, new Point(5, 5)));
        long afterLight = deck.workingDeck().stream().filter("light_slash"::equals).count();
        check(afterLight == 3 && deck.workingDeck().size() == sizeBefore && deck.statusLabel().getText().contains("最多"),
                "輕斬已有 3 張時再點不會加入，並提示：" + deck.statusLabel().getText());
        CardTile other = findAll(deck.pool(), CardTile.class).stream()
                .filter(c -> deck.workingDeck().stream().filter(c.card().id()::equals).count() < 3).findFirst().orElseThrow();
        while (deck.workingDeck().size() < 12) {
            CardTile t = findAll(deck.pool(), CardTile.class).stream()
                    .filter(c -> deck.workingDeck().stream().filter(c.card().id()::equals).count() < 3).findFirst().orElseThrow();
            edt(() -> leftRelease(t, new Point(5, 5)));
        }
        check(deck.workingDeck().size() == 12 && deck.saveButton().isEnabled(), "補滿到 12 張 -> 儲存鈕啟用");

        // 滿 12 張時不能再加
        CardTile any = findAll(deck.pool(), CardTile.class).stream()
                .filter(c -> deck.workingDeck().stream().filter(c.card().id()::equals).count() < 3).findFirst().orElseThrow();
        edt(() -> leftRelease(any, new Point(5, 5)));
        check(deck.workingDeck().size() == 12, "牌組已滿 12 張時不能再加");

        List<String> expected = new ArrayList<>(deck.workingDeck());
        edt(() -> Checker.click(deck.saveButton()));
        PlayerSave onDisk = DataLoader.loadSave(data, dir).save();
        check(onDisk.decks().get("hero").equals(expected) && ctl.save().decks().get("hero").equals(expected), "儲存牌組後寫入 player_save.json");
        check(deck.statusLabel().getText().contains("已儲存"), "顯示「已儲存」");

        // 切換角色：兩位角色各自可以放 3 張同名
        edt(() -> Checker.click(deck.tab("shield")));
        check(deck.currentCharacter().equals("shield") && deck.workingDeck().size() == 12, "切換到盾兵，顯示盾兵自己的牌組");
        check(ctl.save().decks().get("shield").equals(data.defaultDeck()), "盾兵的牌組沒有被勇者的修改影響（仍是共用預設牌組）");
        edt(() -> Checker.click(deck.tab("hero")));
        edt(() -> {
            // 未儲存就返回 -> 變更被捨棄
            deck.workingDeck().remove(0);
            ctl.showMainMenu();
            ctl.showDeckBuild();
        });
        check(deck.workingDeck().equals(expected), "未儲存的編輯離開後會捨棄，重新進入仍是已儲存的牌組");
        edt(() -> ctl.showMainMenu());
    }

    private static void sandboxChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("木偶訓練場：數值調整與開戰");
        byte[] saveBefore = Files.readAllBytes(dir.resolve("player_save.json"));
        edt(() -> {
            ctl.showSandboxSetup();
            layoutAll(app.root());
        });
        var sb = app.sandbox();
        check(sb.countStepper().value() == 2 && sb.hpStepper().value() == 30 && sb.diceStepper().value() == 2, "預設值取自原本的木偶資料");
        check(sb.deckIds().equals(data.character("puppet").deckCardIds()), "預設木偶牌組 = 原本的牌組");
        check(sb.pool().itemCount() == data.cards().size(), "卡池列出 cards.json 全部 " + data.cards().size() + " 張卡");

        edt(() -> { for (int i = 0; i < 5; i++) Checker.click(sb.countStepper().plusButton()); });
        check(sb.countStepper().value() == 4, "木偶數量上限 4");
        edt(() -> { for (int i = 0; i < 5; i++) Checker.click(sb.countStepper().minusButton()); });
        check(sb.countStepper().value() == 1, "木偶數量下限 1");
        edt(() -> { for (int i = 0; i < 30; i++) Checker.click(sb.hpStepper().minusButton()); });
        check(sb.hpStepper().value() == 10, "HP 下限 10");
        edt(() -> { for (int i = 0; i < 30; i++) Checker.click(sb.hpStepper().plusButton()); });
        check(sb.hpStepper().value() == 100, "HP 上限 100");
        edt(() -> { for (int i = 0; i < 20; i++) Checker.click(sb.speedMinStepper().plusButton()); });
        check(sb.speedMinStepper().value() <= sb.speedMaxStepper().value(), "速度下限推高時上限跟著被推高，min <= max 永遠成立");
        edt(() -> { for (int i = 0; i < 30; i++) Checker.click(sb.speedMaxStepper().minusButton()); });
        check(sb.speedMinStepper().value() <= sb.speedMaxStepper().value(), "速度上限壓低時下限跟著降低");
        edt(() -> { for (int i = 0; i < 5; i++) Checker.click(sb.diceStepper().plusButton()); });
        check(sb.diceStepper().value() == 3, "速度骰上限 3");
        edt(() -> Checker.click(sb.slashSegments().button(2)));
        edt(() -> Checker.click(sb.pierceSegments().button(0)));
        check(sb.slashSegments().value() == 1.5 && sb.pierceSegments().value() == 0.5 && sb.bluntSegments().value() == 1.0, "抗性可選 0.5 / 1.0 / 1.5");

        // 牌組
        edt(() -> sb.resetDeckForTest());
        CardTile swift = findAll(sb.pool(), CardTile.class).stream().filter(c -> c.card().id().equals("whirl_slash")).findFirst().orElseThrow();
        edt(() -> leftRelease(swift, new Point(5, 5)));
        check(sb.deckIds().contains("whirl_slash"), "尚未解鎖的卡也能加入木偶牌組（全部卡牌都可選）");
        edt(() -> sb.resetDeckForTest());
        check(sb.deckIds().equals(data.character("puppet").deckCardIds()), "「恢復預設牌組」一鍵還原");
        edt(() -> { for (int i = 0; i < 12; i++) sb.deckIds().clear(); });
        edt(() -> Checker.click(sb.startButton()));
        check(app.root().currentScene().equals(AppRoot.SANDBOX) && !sb.statusLabel().getText().isBlank(),
                "木偶牌組是空的時不能開始：" + sb.statusLabel().getText());
        edt(() -> sb.resetDeckForTest());

        // 開始測試 -> 進戰鬥
        edt(() -> Checker.click(sb.hpStepper().minusButton()));
        int hpSetting = sb.hpStepper().value();
        edt(() -> Checker.click(sb.startButton()));
        check(app.root().currentScene().equals(AppRoot.PARTY) && ctl.battle() == null && ctl.partyLevel() == null,
                "開始測試 -> 先進入戰前編隊（還沒開戰）");
        edt(() -> Checker.click(app.party().startButton()));
        check(app.root().currentScene().equals(AppRoot.BATTLE) && ctl.battle() != null && ctl.battleLevel() == null,
                "戰前編隊「進入戰鬥」-> 進入戰鬥（訓練場模式）");
        check(Files.readString(dir.resolve("player_save.json")).equals(new String(saveBefore, StandardCharsets.UTF_8)),
                "進入訓練場不會改動真實存檔檔案");
        var setup = data.createSandboxBattle(ctl.save(), ctl.sandbox());
        check(setup.enemies().size() == ctl.sandbox().puppetCount() && setup.allies().size() == data.playerCharacters().size(),
                "我方 = 存檔牌組的角色、敵方 = 自訂木偶數量");
        check(ctl.sandbox().hp() == hpSetting, "自訂 HP 被保存進設定（" + hpSetting + "）");
        edt(() -> ctl.showSandboxSetup());
    }

    private static void levelSelectChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("節點選關：前置條件與解鎖");
        // 使用乾淨存檔狀態：只通關 level_1
        PlayerSave s = data.newPlayerSave(new java.util.Random(1));
        adopt(ctl, s);
        edt(() -> {
            ctl.showLevelSelect();
            layoutAll(app.root());
        });
        var canvas = app.levels().canvas();
        var states = canvas.stateTexts();
        check(states.get("level_1").equals("open") && states.get("level_2").equals("locked") && states.get("level_4").equals("locked"),
                "新玩家：只有 level_1 解鎖，其餘上鎖：" + states);

        edt(() -> leftRelease(canvas, centerOf(canvas.rectOf("level_4"))));
        check(app.levels().selected().id().equals("level_4") && !app.levels().startButton().isEnabled()
                && app.levels().startNoteLabel().getText().contains("尚未解鎖"), "點擊未解鎖節點：只能查看，開始戰鬥停用並說明原因：" + app.levels().startNoteLabel().getText());
        edt(() -> leftRelease(canvas, centerOf(canvas.rectOf("level_1"))));
        check(app.levels().selected().id().equals("level_1") && app.levels().startButton().isEnabled(), "點擊已解鎖節點：開始戰鬥啟用");
        check(hasLabel(app.levels(), "木偶訓練 I"), "右上顯示關卡名稱");
        check(app.levels().rewardPanel().getComponentCount() == 1 && !findAll(app.levels().rewardPanel(), CardTile.class).isEmpty(), "顯示首通獎勵卡牌");
        check(hasLabel(app.levels().rewardPanel(), "尚未取得"), "未取得的獎勵標示「尚未取得」");
        waitUntil(() -> app.levels().viewButtons().size() >= 2, 5000);
        check(app.levels().isGlobalMode() && !app.levels().isOffline() && app.levels().viewButtons().size() == 2
                        && hasLabel(app.levels().meRow(), "尚無通關紀錄"),
                "全球排行：列出 Server 上本關的紀錄（範例 2 筆），底部固定列顯示「尚無通關紀錄」");
        check(app.levels().globalTab().getText().equals("全球排行") && app.levels().personalTab().getText().equals("個人紀錄"), "有「全球排行」「個人紀錄」兩個分頁");
        edt(() -> Checker.click(app.levels().personalTab()));
        check(!app.levels().isGlobalMode() && app.levels().viewButtons().isEmpty() && hasLabel(app.levels().boardPanel(), "尚無通關紀錄"),
                "個人紀錄分頁：新玩家尚無紀錄");
        edt(() -> Checker.click(app.levels().globalTab()));
        waitUntil(() -> app.levels().viewButtons().size() >= 2, 5000);

        // 查看隊伍
        edt(() -> Checker.click(app.levels().viewButtons().get(0)));
        check(app.root().topOverlay() instanceof PartyOverlay, "[查看隊伍] 開啟覆蓋面板");
        PartyOverlay party = (PartyOverlay) app.root().topOverlay();
        check(party.partyCards().size() == 2 && party.partyCards().get(0).definition().id().equals("hero"),
                "並排顯示簡化角色卡（兩位角色，固定數值由 GameData 依 characterId 查出）");
        check(party.partyCards().get(0).getPreferredSize().height < 150, "沒有圖檔時角色卡不留「[圖示]」空框（高度 " + party.partyCards().get(0).getPreferredSize().height + "）");
        check(party.deckRowCount() == 0, "尚未點選時不顯示牌組");
        edt(() -> leftRelease(party.partyCards().get(1), new Point(5, 5)));
        check(party.selectedMember() != null && party.deckRowCount() > 0 && party.deckTitleText().contains("12"), "點選角色卡 -> 顯示該角色的 12 張牌組：" + party.deckTitleText());
        edt(() -> rightClick(party));
        check(app.root().overlayCount() == 0, "右鍵任意處關閉覆蓋面板");

        // 解鎖後節點狀態
        adopt(ctl, ctl.save().withLevelCleared(data.level("level_1")));
        edt(() -> {
            ctl.showMainMenu();
            ctl.showLevelSelect();
            layoutAll(app.root());
        });
        states = canvas.stateTexts();
        check(states.get("level_1").equals("cleared") && states.get("level_2").equals("open") && states.get("level_3").equals("open")
                && states.get("level_4").equals("locked"), "通關 level_1 後：L2、L3 解鎖、L4 仍鎖（需要 L2 且 L3）：" + states);
        adopt(ctl, ctl.save().withLevelCleared(data.level("level_2")));
        edt(() -> { ctl.showMainMenu(); ctl.showLevelSelect(); });
        check(canvas.stateTexts().get("level_4").equals("locked"), "只通關 L2 時 L4 仍上鎖（AND 條件）");
        adopt(ctl, ctl.save().withLevelCleared(data.level("level_3")));
        edt(() -> { ctl.showMainMenu(); ctl.showLevelSelect(); });
        check(canvas.stateTexts().get("level_4").equals("open"), "L2 與 L3 都通關 -> L4 解鎖");
        // 還原到只通關 level_1 的存檔供後續使用
        adopt(ctl, data.newPlayerSave(new java.util.Random(1)));
        edt(() -> { ctl.showMainMenu(); ctl.showLevelSelect(); });
    }

    private static Point centerOf(Rectangle r) {
        return new Point(r.x + r.width / 2, r.y + r.height / 2);
    }

    private static void battleFlowChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("戰鬥結算與流程：通關、解鎖、上傳");
        check(!ctl.save().clearedLevels().contains("level_1"), "（前提）level_1 尚未通關");
        edt(() -> {
            app.levels().canvas().select("level_1", true);
            Checker.click(app.levels().startButton());
        });
        check(app.root().currentScene().equals(AppRoot.PARTY) && ctl.battle() == null, "選關 -> 開始戰鬥 -> 先進入戰前編隊");
        edt(() -> Checker.click(app.party().startButton()));
        check(app.root().currentScene().equals(AppRoot.BATTLE) && ctl.battle() != null && ctl.battleLevel().id().equals("level_1"),
                "戰前編隊 -> 進入戰鬥 -> 戰鬥畫面");
        GameController first = ctl.battle();
        playUntilResult(app, true, 90000);
        check(resultShown(app), "戰鬥結束後顯示 Result Overlay（不是 JOptionPane）");
        ResultOverlay r = (ResultOverlay) app.root().topOverlay();
        String texts = labelsOf(r);
        check(texts.contains("戰鬥勝利"), "顯示「戰鬥勝利」：" + texts);
        check(texts.contains("回合數：" + first.getTurns()) && first.getTurns() >= 1, "顯示回合數 " + first.getTurns());
        check(texts.contains("新解鎖卡牌：" + data.card("swift_stab").name()), "首次通關顯示「新解鎖卡牌：XXX」");
        PlayerSave onDisk = DataLoader.loadSave(data, dir).save();
        check(onDisk.clearedLevels().contains("level_1") && onDisk.unlockedCardIds().contains("swift_stab"),
                "勝利後自動寫入存檔（通關紀錄 + 獎勵卡牌）");
        check(findAll(r, WireButton.class).stream().noneMatch(b -> "上傳成績".equals(b.getText()))
                        && findAll(r, WireButton.class).stream().map(WireButton::getText).toList().equals(List.of("重新挑戰", "返回")),
                "結算面板沒有「上傳成績」，只有「重新挑戰」「返回」");
        final String myCode = ctl.save().transferCode();
        waitUntil(() -> r.feedbackText().contains("已記錄個人紀錄"), 6000);
        check(r.feedbackText().contains("已記錄個人紀錄") && r.feedbackText().contains("全球"), "自動上傳完成並顯示回饋：" + r.feedbackText());
        var myBoard = server.leaderboard().query("level_1", 50, myCode);
        check(myBoard.mine() != null && myBoard.mine().turns() == first.getTurns() && myBoard.mine().displayName().equals(ctl.save().displayName()),
                "Server 全球排行榜已自動收到這次成績（" + myBoard.mine() + "）");
        check(myBoard.mine().party().size() == 2 && myBoard.mine().party().stream().allMatch(p -> p.deckCardIds().size() == 12
                        && data.character(p.characterId()) != null),
                "排行榜紀錄的隊伍只含 characterId 與 12 張牌組");
        var recs = online.history().forLevel(myCode, "level_1");
        check(recs.size() == 1 && recs.get(0).turns() == first.getTurns() && recs.get(0).synced(), "本機個人紀錄多了一筆（已同步）");
        // GUI 實際通關 = 重播的端對端測試（錄製 -> 上傳 -> Server 重算 -> 上榜）
        var serverRow = server.leaderboard().entries("level_1").stream()
                .filter(e -> e.ownerId().equals(TransferCodes.ownerId(myCode))).findFirst().orElse(null);
        check(serverRow != null && serverRow.verified() && serverRow.dataVersion().equals(data.fingerprint()),
                "GUI 通關的成績經過 Server 重播驗證：verified = true、dataVersion = 資料指紋");
        check(recs.get(0).replay() != null && recs.get(0).replay().turnCount() == first.getTurns()
                        && recs.get(0).replay().rules() == GameVersion.RULES_VERSION,
                "個人紀錄保存了這場的重播（" + recs.get(0).replay().turnCount() + " 回合、seed " + recs.get(0).replay().seed() + "）");

                // 重新挑戰
        edt(() -> Checker.click(button(r, "重新挑戰")));
        GameController second = ctl.battle();
        check(second != null && second != first && app.root().overlayCount() == 0 && app.root().currentScene().equals(AppRoot.BATTLE),
                "重新挑戰：關閉結算、開新的一場同設定戰鬥");
        check(first.awaitBattleThreadEnd(3000) && !first.isBattleThreadAlive(), "舊戰鬥的背景執行緒已結束");
        playUntilResult(app, false, 90000);
        ResultOverlay lose = resultShown(app) ? (ResultOverlay) app.root().topOverlay() : null;
        check(lose != null && labelsOf(lose).contains("戰鬥失敗"), "不出手直到全滅 -> 顯示「戰鬥失敗」");
        check(lose != null && online.history().forLevel(myCode, "level_1").size() == 1 && lose.feedbackText().isBlank(),
                "戰敗不記個人紀錄、不上傳");
        PlayerSave afterLose = DataLoader.loadSave(data, dir).save();
        check(afterLose.equals(ctl.save()), "戰敗不改變存檔");

        // 返回 -> 選關，節點狀態已更新
        edt(() -> Checker.click(button(lose, "返回")));
        check(app.root().currentScene().equals(AppRoot.LEVELS) && ctl.battle() == null, "官方關卡「返回」-> 選關畫面，戰鬥已釋放");
        check(app.levels().canvas().stateTexts().get("level_1").equals("cleared") && app.levels().canvas().stateTexts().get("level_2").equals("open"),
                "選關畫面已刷新：L1 已通關、L2 解鎖");
        waitUntil(() -> app.levels().viewButtons().size() >= 4, 5000);
        var after = server.leaderboard().query("level_1", 10, myCode);
        check(after.top().size() == 3 && app.levels().viewButtons().size() == 4 && hasLabel(app.levels().meRow(), "#" + after.myRank())
                        && hasLabel(app.levels().meRow(), after.mine().turns() + " 回合") && hasLabel(app.levels().meRow(), ctl.save().displayName()),
                "全球排行：前 N 名 + 分隔線 + 底部固定「#名次 Name#Tag X 回合 [查看隊伍]」");
        edt(() -> Checker.click(app.levels().personalTab()));
        check(app.levels().viewButtons().size() == 1 && hasLabel(app.levels().boardPanel(), first.getTurns() + " 回合"),
                "個人紀錄分頁：顯示本機通關紀錄（回合數 + 查看隊伍）");
        edt(() -> Checker.click(app.levels().globalTab()));

        // 訓練場：勝利不寫存檔、沒有上傳、返回訓練場設定
        byte[] saveBytes = Files.readAllBytes(dir.resolve("player_save.json"));
        edt(() -> {
            ctl.showSandboxSetup();
            Checker.click(app.sandbox().countStepper().minusButton());
            for (int i = 0; i < 30; i++) {
                Checker.click(app.sandbox().hpStepper().minusButton());
            }
            Checker.click(app.sandbox().startButton());
            Checker.click(app.party().startButton());
        });
        check(ctl.battle() != null && ctl.battleLevel() == null, "訓練場開戰");
        playUntilResult(app, true, 90000);
        ResultOverlay sr = resultShown(app) ? (ResultOverlay) app.root().topOverlay() : null;
        check(sr != null && labelsOf(sr).contains("戰鬥勝利"), "10 HP 的單隻木偶 -> 戰鬥勝利");
        check(sr != null && !labelsOf(sr).contains("新解鎖卡牌") && sr.feedbackText().isBlank() && online.history().size() == 1,
                "訓練場勝利：沒有新解鎖卡牌、不上傳、不記個人紀錄");
        check(Files.readAllBytes(dir.resolve("player_save.json")).length == saveBytes.length
                && new String(Files.readAllBytes(dir.resolve("player_save.json")), StandardCharsets.UTF_8).equals(new String(saveBytes, StandardCharsets.UTF_8)),
                "訓練場不寫入真實存檔");
        edt(() -> Checker.click(button(sr, "返回")));
        check(app.root().currentScene().equals(AppRoot.SANDBOX), "訓練場「返回」-> 木偶訓練場設定畫面");
        check(app.sandbox().hpStepper().value() == 10, "設定保留上一次的內容（HP 10）");
    }

    // ------------------------------------------------------------------
    private static void deckGuardAndPartyChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("隊伍整備：未儲存防呆 與 出戰隊伍");
        edt(() -> {
            ctl.showDeckBuild();
            layoutAll(app.root());
        });
        var deck = app.deck();
        List<String> saved = new ArrayList<>(ctl.save().decks().get("hero"));
        check(deck.currentCharacter().equals("hero") && !deck.isDirty(), "進入整備：勇者、沒有未儲存變更");
        edt(() -> Checker.click(deck.tab("shield")));
        check(deck.currentCharacter().equals("shield") && app.root().overlayCount() == 0, "沒有變更時切換角色：直接切換，不跳確認");
        edt(() -> Checker.click(deck.tab("hero")));

        // 編輯一張 -> dirty；切換角色被擋下
        edt(() -> leftRelease(findAll(deck.deckList(), CompactRow.class).get(11), new Point(5, 5)));
        check(deck.isDirty() && deck.workingDeck().size() == 11, "移除一張 -> 有未儲存變更");
        edt(() -> Checker.click(deck.tab("shield")));
        check(app.root().overlayCount() == 1 && app.root().topOverlay() instanceof ChoiceOverlay && deck.currentCharacter().equals("hero"),
                "有變更時切換角色 -> 跳出三選一確認，尚未切換");
        ChoiceOverlay ov = (ChoiceOverlay) app.root().topOverlay();
        check(ov.button("儲存並繼續") != null && ov.button("捨棄變更") != null && ov.button("取消（留在原處）") != null, "三個選項齊全");
        edt(() -> Checker.click(ov.button("取消（留在原處）")));
        check(app.root().overlayCount() == 0 && deck.currentCharacter().equals("hero") && deck.workingDeck().size() == 11,
                "取消 -> 留在原處、編輯內容保留");
        edt(() -> Checker.click(deck.tab("shield")));
        edt(() -> rightClick(app.root().topOverlay()));
        check(app.root().overlayCount() == 0 && deck.currentCharacter().equals("hero"), "右鍵 = 取消");

        // 儲存並繼續：不足 12 張 -> 不儲存、不切換
        edt(() -> Checker.click(deck.tab("shield")));
        ChoiceOverlay ov2 = (ChoiceOverlay) app.root().topOverlay();
        edt(() -> Checker.click(ov2.button("儲存並繼續")));
        check(app.root().overlayCount() == 0 && deck.currentCharacter().equals("hero") && deck.statusLabel().getText().contains("12")
                        && ctl.save().decks().get("hero").equals(saved),
                "未滿 12 張按「儲存並繼續」：不儲存、不切換，並提示 -> " + deck.statusLabel().getText());
        // 補回 12 張 -> 儲存並繼續
        while (deck.workingDeck().size() < 12) {
            CardTile t = findAll(deck.pool(), CardTile.class).stream()
                    .filter(c -> deck.workingDeck().stream().filter(c.card().id()::equals).count() < 3).findFirst().orElseThrow();
            edt(() -> leftRelease(t, new Point(5, 5)));
        }
        List<String> edited = new ArrayList<>(deck.workingDeck());
        edt(() -> Checker.click(deck.tab("shield")));
        ChoiceOverlay ov3 = (ChoiceOverlay) app.root().topOverlay();
        edt(() -> Checker.click(ov3.button("儲存並繼續")));
        check(deck.currentCharacter().equals("shield") && app.root().overlayCount() == 0
                        && DataLoader.loadSave(data, dir).save().decks().get("hero").equals(edited),
                "12 張時「儲存並繼續」：先存檔、再切換角色");

        // 捨棄變更（返回）
        edt(() -> Checker.click(deck.tab("hero")));
        List<String> before = new ArrayList<>(deck.workingDeck());
        edt(() -> leftRelease(findAll(deck.deckList(), CompactRow.class).get(0), new Point(5, 5)));
        check(deck.isDirty(), "再改一次 -> dirty");
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().topOverlay() instanceof ChoiceOverlay && app.root().currentScene().equals(AppRoot.DECK), "有變更按「← 返回」-> 跳出確認，仍在整備畫面");
        ChoiceOverlay ov4 = (ChoiceOverlay) app.root().topOverlay();
        edt(() -> Checker.click(ov4.button("捨棄變更")));
        check(app.root().currentScene().equals(AppRoot.MAIN) && ctl.save().decks().get("hero").equals(before), "捨棄變更 -> 回主選單，存檔維持原樣");
        edt(() -> {
            ctl.showDeckBuild();
            layoutAll(app.root());
        });
        check(deck.workingDeck().equals(before) && !deck.isDirty(), "重新進入：顯示已儲存的牌組");
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().overlayCount() == 0 && app.root().currentScene().equals(AppRoot.MAIN), "沒有變更時「← 返回」直接離開");

        partySetupChecks(app, ctl, dir, data);
    }

    private static void partySetupChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("戰前編隊 PartySetupScene");
        var party = app.party();
        var deck = app.deck();
        check(ctl.save().activePartyIds().equals(List.of("hero", "shield")), "（前提）預設全員出戰");

        // 選關 -> 戰前編隊
        edt(() -> {
            ctl.showLevelSelect();
            app.levels().canvas().select("level_1", true);
            Checker.click(app.levels().startButton());
            layoutAll(app.root());
        });
        check(app.root().currentScene().equals(AppRoot.PARTY) && ctl.partyLevel() != null && ctl.partyLevel().id().equals("level_1"),
                "選關「開始戰鬥」-> 戰前編隊（還沒開戰）");
        check(party.titleLabel().getText().equals(data.level("level_1").name()) && party.subtitleLabel().getText().contains("敵方"),
                "頂部顯示關卡名稱與敵方陣容：" + party.titleLabel().getText() + "／" + party.subtitleLabel().getText());
        check(party.slotCount() == 4 && "hero".equals(party.slotCharacter(0)) && "shield".equals(party.slotCharacter(1))
                && party.slotCharacter(2) == null && party.slotCharacter(3) == null, "4 個槽位：前 2 格有角色、後 2 格是空位");
        check(party.countLabel().getText().contains("2 / 4") && party.startButton().isEnabled(), "出戰人數：2 / 4，「進入戰鬥」可按");
        check(party.rosterIds().equals(List.of("hero", "shield")) && party.rosterActive("hero") && party.rosterActive("shield"),
                "下方清單列出所有我方角色，已出戰者標示出戰中");

        // 撤下 / 加入 / 至少 1 人
        edt(() -> Checker.click(party.slotRemoveButton(1)));
        check(ctl.save().activePartyIds().equals(List.of("hero")) && party.slotCharacter(1) == null && !party.rosterActive("shield")
                        && party.countLabel().getText().contains("1 / 4"), "按槽位 [×] 撤下盾兵 -> 剩勇者");
        check(DataLoader.loadSave(data, dir).save().activePartyIds().equals(List.of("hero")), "隊伍變動立刻寫進存檔");
        edt(() -> Checker.click(party.slotRemoveButton(0)));
        check(ctl.save().activePartyIds().equals(List.of("hero")) && party.statusLabel().getText().contains("至少"),
                "撤下最後一名會被擋下並提示：" + party.statusLabel().getText());
        edt(() -> party.clickRoster("hero"));
        check(ctl.save().activePartyIds().equals(List.of("hero")) && party.startButton().isEnabled(), "點清單中唯一的出戰角色也不能撤下");
        edt(() -> party.clickRoster("shield"));
        check(ctl.save().activePartyIds().equals(List.of("hero", "shield")) && "shield".equals(party.slotCharacter(1)),
                "點清單中未出戰的角色 -> 自動填入空槽位");
        edt(() -> leftRelease(party.slotBody(1), new Point(10, 10)));
        check(ctl.save().activePartyIds().equals(List.of("hero")), "點擊槽位上的角色本體也能撤下");
        edt(() -> party.clickRoster("shield"));

        // 編輯牌組 -> 返回回到戰前編隊
        edt(() -> Checker.click(party.slotEditButton(1)));
        check(app.root().currentScene().equals(AppRoot.DECK) && deck.currentCharacter().equals("shield"),
                "[編輯牌組] -> 隊伍整備，並直接選中該角色（盾兵）");
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().currentScene().equals(AppRoot.PARTY) && ctl.partyLevel().id().equals("level_1")
                        && party.titleLabel().getText().equals(data.level("level_1").name()),
                "整備按「← 返回」-> 回到戰前編隊（仍是 level_1）");
        edt(() -> Checker.click(party.slotEditButton(0)));
        check(deck.currentCharacter().equals("hero"), "第一格 [編輯牌組] -> 選中勇者");
        edt(() -> leftRelease(findAll(deck.deckList(), CompactRow.class).get(0), new Point(5, 5)));
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().overlayCount() == 1 && app.root().topOverlay() instanceof ChoiceOverlay && app.root().currentScene().equals(AppRoot.DECK),
                "編輯牌組有未儲存變更時按返回 -> 仍跳出防呆確認");
        edt(() -> Checker.click(((ChoiceOverlay) app.root().topOverlay()).button("捨棄變更")));
        check(app.root().currentScene().equals(AppRoot.PARTY), "捨棄變更後回到戰前編隊");

        // 返回 -> 選關；整備的返回目標
        edt(() -> Checker.click(button(party, "← 返回")));
        check(app.root().currentScene().equals(AppRoot.LEVELS), "戰前編隊「← 返回」-> 回選關");
        edt(() -> Checker.click(button(app.levels(), "前往隊伍整備")));
        check(app.root().currentScene().equals(AppRoot.DECK), "選關 -> 前往隊伍整備");
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().currentScene().equals(AppRoot.LEVELS), "從選關進整備，返回回到選關");
        edt(() -> {
            ctl.showMainMenu();
            ctl.showDeckBuild();
        });
        edt(() -> Checker.click(button(deck, "← 返回")));
        check(app.root().currentScene().equals(AppRoot.MAIN), "從主畫面進整備，返回回到主畫面");

        // 進入戰鬥只部署出戰角色
        edt(() -> ctl.saveActiveParty(List.of("hero")));
        edt(() -> {
            ctl.showLevelSelect();
            app.levels().canvas().select("level_1", true);
            Checker.click(app.levels().startButton());
            Checker.click(party.startButton());
        });
        check(app.root().currentScene().equals(AppRoot.BATTLE) && ctl.battle() != null
                        && data.createBattle(ctl.battleLevel(), ctl.save()).allies().size() == 1,
                "只派勇者 -> 進入戰鬥，只部署 1 名我方");
        edt(() -> ctl.showLevelSelect());
        check(ctl.battle() == null, "（離開戰鬥）");

        // 訓練場流程
        edt(() -> {
            ctl.showSandboxSetup();
            Checker.click(app.sandbox().startButton());
        });
        check(app.root().currentScene().equals(AppRoot.PARTY) && ctl.partyLevel() == null
                        && party.titleLabel().getText().contains("訓練場") && party.subtitleLabel().getText().contains("木偶"),
                "訓練場「開始測試」-> 戰前編隊（顯示木偶訓練場）");
        edt(() -> Checker.click(button(party, "← 返回")));
        check(app.root().currentScene().equals(AppRoot.SANDBOX), "戰前編隊返回 -> 木偶訓練場設定");
        edt(() -> {
            Checker.click(app.sandbox().startButton());
            party.clickRoster("shield");
            Checker.click(party.startButton());
        });
        check(app.root().currentScene().equals(AppRoot.BATTLE) && ctl.battleLevel() == null
                        && data.createSandboxBattle(ctl.save(), ctl.sandbox()).allies().size() == 2, "訓練場：加入盾兵後進入戰鬥，部署 2 名我方");
        edt(() -> ctl.showMainMenu());

        // 4 人上限（資料裡只有 2 名我方角色，所以另建一份有 5 名我方角色的暫存資料）
        Path dir2 = copyData(TestEnv.cleanDataDir());
        String extra = "";
        for (int i = 1; i <= 3; i++) {
            // 我方角色放在 players 陣列、不寫 faction / deckCardIds（共用 defaultDeck）
            extra += "    { \"id\": \"extra" + i + "\", \"name\": \"新兵" + i + "\", \"iconPath\": \"\",\n"
                    + "      \"hp\": 20, \"speedMin\": 2, \"speedMax\": 5, \"diceCount\": 2,\n"
                    + "      \"slashRes\": 1.0, \"pierceRes\": 1.0, \"bluntRes\": 1.0, \"maxCost\": 5, \"startCost\": 3, \"costRegen\": 2 },\n";
        }
        Path chars = dir2.resolve("characters.json");
        Files.writeString(chars, Files.readString(chars, StandardCharsets.UTF_8).replaceFirst("\"players\": \\[", "\"players\": [\n" + java.util.regex.Matcher.quoteReplacement(extra)), StandardCharsets.UTF_8);
        GameData data2 = DataLoader.load(dir2);
        PlayerSave save2 = DataLoader.loadSave(data2, dir2).save();
        AtomicReference<AppFactory.App> app2 = new AtomicReference<>();
        edt(() -> app2.set(AppFactory.create(data2, dir2, save2, online)));
        AppController ctl2 = app2.get().controller();
        var party2 = app2.get().party();
        check(data2.playerCharacters().size() == 5, "（準備）暫存資料有 5 名我方角色");
        List<String> ids5 = data2.playerCharacters().stream().map(c -> c.id()).toList();
        edt(() -> ctl2.saveActiveParty(ids5.subList(0, 4)));
        edt(() -> {
            ctl2.showLevelSelect();
            app2.get().levels().canvas().select("level_1", true);
            Checker.click(app2.get().levels().startButton());
        });
        check(ctl2.save().activePartyIds().size() == 4 && party2.countLabel().getText().contains("4 / 4") && party2.startButton().isEnabled(),
                "5 名我方角色、派 4 人：4 / 4");
        String fifth = party2.rosterIds().stream().filter(id -> !party2.rosterActive(id)).findFirst().orElseThrow();
        edt(() -> party2.clickRoster(fifth));
        check(ctl2.save().activePartyIds().size() == 4 && !party2.rosterActive(fifth) && party2.statusLabel().getText().contains("最多"),
                "已滿 4 人再加入 -> 被擋下並提示：" + party2.statusLabel().getText());
        edt(() -> Checker.click(party2.slotRemoveButton(3)));
        check(ctl2.save().activePartyIds().size() == 3 && party2.slotCharacter(3) == null && party2.countLabel().getText().contains("3 / 4"),
                "撤下 1 人 -> 3 / 4，第 4 格變空位");
        edt(() -> party2.clickRoster(fifth));
        check(ctl2.save().activePartyIds().size() == 4 && party2.rosterActive(fifth), "再加入 -> 回到 4 / 4");
        edt(() -> ctl2.disposeBattle());

        // 未解鎖的角色（關卡的角色獎勵）在編隊畫面以灰框顯示「通關 X 後取得」，不能選
        Path dir3 = copyData(TestEnv.cleanDataDir());
        Path chars3 = dir3.resolve("characters.json");
        Files.writeString(chars3, Files.readString(chars3, StandardCharsets.UTF_8).replaceFirst("\"players\": \\[",
                java.util.regex.Matcher.quoteReplacement("\"players\": [\n    { \"id\": \"archer\", \"name\": \"弓手\", \"hp\": 24, \"speedMin\": 3, \"speedMax\": 6, \"diceCount\": 2 },")),
                StandardCharsets.UTF_8);
        Path lv3 = dir3.resolve("levels.json");
        Files.writeString(lv3, Files.readString(lv3, StandardCharsets.UTF_8).replace("\"rewardCardIds\": [\"crushing_blow\"]",
                "\"rewardCardIds\": [\"crushing_blow\"], \"rewardCharacterIds\": [\"archer\"]"), StandardCharsets.UTF_8);
        GameData data3 = DataLoader.load(dir3);
        PlayerSave save3 = DataLoader.loadSave(data3, dir3).save();
        AtomicReference<AppFactory.App> app3 = new AtomicReference<>();
        edt(() -> app3.set(AppFactory.create(data3, dir3, save3, online)));
        var party3 = app3.get().party();
        edt(() -> {
            app3.get().controller().showLevelSelect();
            app3.get().levels().canvas().select("level_1", true);
            Checker.click(app3.get().levels().startButton());
        });
        check(party3.rosterIds().contains("archer") && party3.rosterLocked("archer") && !party3.rosterLocked("hero")
                        && party3.rosterLockText("archer").equals("通關 重擊木偶 後取得"),
                "編隊畫面列出全部 players：未解鎖的弓手灰框顯示「通關 重擊木偶 後取得」");
        edt(() -> party3.clickRoster("archer"));
        check(!app3.get().controller().save().activePartyIds().contains("archer") && party3.statusLabel().getText().contains("尚未解鎖"),
                "點未解鎖的角色 -> 不能選，並提示：" + party3.statusLabel().getText());
        edt(() -> {
            app3.get().controller().showMainMenu();
            app3.get().controller().showDeckBuild();
        });
        check(!app3.get().deck().tabIds().contains("archer") && app3.get().deck().tabIds().contains("hero"),
                "隊伍整備只列出已解鎖的角色");
    }

    private static void retreatChecks(AppFactory.App app, AppController ctl, Path dir, GameData data) throws Exception {
        section("撤退流程");
        byte[] saveBefore = Files.readAllBytes(dir.resolve("player_save.json"));
        int historyBefore = online.history().size();
        long boardBefore = server.leaderboard().query("level_1", 50, ctl.save().transferCode()).top().size();

        edt(() -> ctl.startLevel(data.level("level_2")));
        check(ctl.battle() != null && app.root().currentScene().equals(AppRoot.BATTLE), "進入 level_2 戰鬥");
        GameController battle = ctl.battle();
        GameScreen screen = app.root().battleScreen();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check(edt(() -> screen.getStateAPanel().getRetreatButton().isEnabled()), "狀態 A 未鎖定：[撤退] 可按");
        edt(() -> Checker.click(screen.getStateAPanel().getRetreatButton()));
        check(app.root().topOverlay() instanceof ChoiceOverlay && ((ChoiceOverlay) app.root().topOverlay()).button("確定撤退") != null,
                "按 [撤退] -> 確認覆蓋層（置中「確定撤退」）");
        edt(() -> rightClick(app.root().topOverlay()));
        check(app.root().overlayCount() == 0 && ctl.battle() == battle && app.root().currentScene().equals(AppRoot.BATTLE),
                "右鍵取消 -> 回到戰鬥、戰鬥照常進行");
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        edt(() -> Checker.click(screen.getStateAPanel().getRetreatButton()));
        edt(() -> Checker.click(((ChoiceOverlay) app.root().topOverlay()).button("確定撤退")));
        check(app.root().currentScene().equals(AppRoot.LEVELS) && ctl.battle() == null && app.root().overlayCount() == 0,
                "確定撤退 -> 回到選關畫面");
        check(battle.awaitBattleThreadEnd(3000) && !battle.isBattleThreadAlive(), "戰鬥背景執行緒已乾淨結束");
        check(Arrays.equals(saveBefore, Files.readAllBytes(dir.resolve("player_save.json"))), "撤退不寫存檔");
        check(online.history().size() == historyBefore, "撤退不留個人紀錄");
        Thread.sleep(200);
        check(server.leaderboard().query("level_1", 50, ctl.save().transferCode()).top().size() == boardBefore
                        && server.leaderboard().query("level_2", 50, ctl.save().transferCode()).mine() == null, "撤退不上傳成績");

        // 訓練場撤退 -> 回設定畫面
        edt(() -> {
            ctl.showSandboxSetup();
            Checker.click(app.sandbox().startButton());
            Checker.click(app.party().startButton());
        });
        GameController sb = ctl.battle();
        GameScreen sbScreen = app.root().battleScreen();
        waitUntil(() -> sbScreen.getStateAPanel().getStartAction().isEnabled(), 5000);
        edt(() -> Checker.click(sbScreen.getStateAPanel().getRetreatButton()));
        edt(() -> Checker.click(((ChoiceOverlay) app.root().topOverlay()).button("確定撤退")));
        check(app.root().currentScene().equals(AppRoot.SANDBOX) && ctl.battle() == null && sb.awaitBattleThreadEnd(3000),
                "訓練場撤退 -> 回木偶訓練場設定畫面");
        check(Arrays.equals(saveBefore, Files.readAllBytes(dir.resolve("player_save.json"))), "訓練場撤退同樣不寫存檔");
    }

    private static void releaseChecks(AppFactory.App app, AppController ctl) throws Exception {
        section("反覆進出戰鬥的資源釋放");
        List<GameController> all = new ArrayList<>();
        PlayerSave s = ctl.save();
        edt(() -> ctl.showLevelSelect());
        for (int i = 0; i < 6; i++) {
            final int round = i;
            edt(() -> {
                app.levels().canvas().select("level_1", true);
                Checker.click(app.levels().startButton());
                Checker.click(app.party().startButton());
            });
            GameController c = ctl.battle();
            all.add(c);
            // 輪流在不同時間點離開：等輸入時 / 已配置 / 交鋒動畫進行中 / 結算面板上
            GameScreen screen = app.root().battleScreen();
            screen.setAnimationSpeed(0.3);                      // 放慢，才有時間在動畫中途離開
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 8000);
            if (round % 3 >= 1) {
                edt(c::onStartClash);
                waitUntil(screen::isAnimating, 5000);
                check(screen.isAnimating(), "第 " + (round + 1) + " 次：動畫進行中離開戰鬥");
            }
            edt(() -> ctl.showMainMenu());
            check(c.awaitBattleThreadEnd(3000), "第 " + (round + 1) + " 次離開：背景執行緒已結束");
            check(!screen.isAnimating(), "第 " + (round + 1) + " 次離開：動畫已被中止（Timer 停止）");
            edt(() -> ctl.showLevelSelect());
        }
        check(liveBattleThreads() == 0, "6 次進出後活著的 battle-thread 數 = " + liveBattleThreads());
        check(all.stream().distinct().count() == 6, "每場戰鬥都是全新的 GameController");
        check(ctl.battle() == null && app.root().battleScreen() == null, "離開後沒有殘留的戰鬥畫面");

        // 被丟棄的控制器之後收到任何回呼都不會有反應
        GameController old = all.get(0);
        check(edt(() -> { old.onStartClash(); old.onCancelRequested(); return true; }), "舊控制器被丟棄後收到操作不會有任何作用也不拋例外");
        check(ctl.save().equals(s), "進出戰鬥不會改動存檔");
        Thread.sleep(200);
        check(EDT_ERROR.get() == null, "沒有因舊戰鬥回呼而產生的 EDT 例外");
    }
}
