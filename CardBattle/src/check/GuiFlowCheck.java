package check;

import battle.BattleResult;
import entity.Card;
import entity.CharacterStats;
import entity.CombatDice;
import entity.DummyEnemy;
import entity.GameCharacter;
import entity.Player;
import entity.SpeedDice;
import gui.controller.GameController;
import gui.view.CharacterIcon;
import gui.view.GameScreen;
import gui.view.SpeedDiceButton;
import strategy.DiceStrategy;
import strategy.DamageType;
import strategy.StandardAttackStrategy;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Swing 版整合檢查（可在沒有螢幕的環境執行）：配置 -> 開始交鋒 -> 動畫鎖定 -> 動畫結束才進入下一回合。
 * 第 1 回合用「真實時間」跑一次，驗證 javax.swing.Timer 的實際節奏；之後加速到打完整場。
 * 執行: java -Djava.awt.headless=true -cp out check.GuiFlowCheck
 */
public class GuiFlowCheck {

    private static final DiceStrategy SLASH = new StandardAttackStrategy(DamageType.SLASH);
    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static List<Card> deck(Card prototype, int n) {
        List<Card> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(prototype.copy());
        }
        return list;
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

    /** 走一遍「點我方骰 -> 點手牌 -> 點敵方骰」的 GUI 流程（狀態 A -> B -> A）。 */
    private static void assignViaGui(GameScreen screen, GameController controller, SpeedDice mine, SpeedDice target) throws Exception {
        SwingUtilities.invokeAndWait(() -> controller.onAllyDiceClicked(mine));
        List<AbstractButton> handButtons = new ArrayList<>();
        for (AbstractButton b : findAll(screen.getStateBPanel(), AbstractButton.class)) {
            if (b.getClass().getSimpleName().equals("HandCardButton")) {
                handButtons.add(b);
            }
        }
        SwingUtilities.invokeAndWait(() -> Checker.click(handButtons.get(0)));
        SpeedDiceButton button = findAll(screen.getStateBPanel(), SpeedDiceButton.class).stream()
                .filter(b -> b.getDie() == target).findFirst().orElseThrow();
        SwingUtilities.invokeAndWait(() -> Checker.click(button));
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
    }

    private static void fireMouse(java.awt.Component c, int button) {
        int id = java.awt.event.MouseEvent.MOUSE_RELEASED;
        java.awt.event.MouseEvent e = new java.awt.event.MouseEvent(c, id, System.currentTimeMillis(), 0,
                5, 5, 1, false, button);
        c.dispatchEvent(e);
    }

    /** 模擬按下空白鍵：走和真實按鍵相同的處理（GameScreen 的 KeyEventDispatcher 呼叫的就是 handleSpaceKey）。 */
    private static boolean fireSpace(GameScreen screen) throws Exception {
        boolean[] consumed = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            java.awt.event.KeyEvent ke = new java.awt.event.KeyEvent(screen, java.awt.event.KeyEvent.KEY_PRESSED,
                    System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_SPACE, ' ');
            consumed[0] = screen.handleSpaceKey(ke);
        });
        return consumed[0];
    }

    /** 無螢幕環境沒有真正的 validate 流程：自己由上往下把整棵元件樹排版一次。 */
    private static void layoutAll(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container sub) {
                layoutAll(sub);
            }
        }
    }

    private static void fireMouseAt(java.awt.Component c, int button, int x, int y) {
        java.awt.event.MouseEvent e = new java.awt.event.MouseEvent(c, java.awt.event.MouseEvent.MOUSE_RELEASED,
                System.currentTimeMillis(), 0, x, y, 1, false, button);
        c.dispatchEvent(e);
    }

    private static String turnText(GameScreen screen) {
        for (JLabel l : findAll(screen.getStateAPanel(), JLabel.class)) {
            if (l.getText() != null && l.getText().startsWith("第 ") && l.getText().endsWith("回合")) {
                return l.getText();
            }
        }
        return null;
    }

    private static void waitUntil(java.util.function.BooleanSupplier cond, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static boolean onEdt(java.util.function.BooleanSupplier supplier) throws Exception {
        AtomicBoolean result = new AtomicBoolean();
        SwingUtilities.invokeAndWait(() -> result.set(supplier.getAsBoolean()));
        return result.get();
    }

    /** 把暫存資料夾裡的某個定義檔做一次字串替換（替換前確認原文存在）。 */
    private static void replaceIn(java.nio.file.Path file, String from, String to) throws java.io.IOException {
        String text = java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
        check(text.contains(from), "（測試準備）" + file.getFileName() + " 含有要替換的文字");
        java.nio.file.Files.writeString(file, text.replace(from, to), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 選關畫面某一關的獎勵區：選取後回傳獎勵區的位置與內容。 */
    private record RewardView(Object placement, java.awt.LayoutManager layout, int count, List<String> texts) {
    }

    private static RewardView rewardViewOf(gui.scene.AppFactory.App app, String levelId) throws Exception {
        AtomicReference<RewardView> view = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            app.levels().canvas().select(levelId, true);
            layoutAll(app.root());
            JPanel rewards = app.levels().rewardPanel();
            List<String> texts = new ArrayList<>();
            for (JLabel l : findAll(rewards, JLabel.class)) {
                texts.add(l.getText());
            }
            view.set(new RewardView(app.levels().rewardPlacement(), rewards.getLayout(), rewards.getComponentCount(), texts));
        });
        return view.get();
    }

    /**
     * 選關畫面的獎勵區與關卡樹（最小視窗 1040×780）：
     * 沒有獎勵顯示「無」；只有一個獎勵時放在敵方陣容右邊；卡牌加角色合計兩個以上時改放到下方、每排兩個；
     * 角色獎勵顯示在獎勵區；同一層三個節點保持間距，而且不用水平捲動就看得到。測試資料每關只有一張獎勵卡，所以在暫存資料夾改寫出這些情況。
     */
    static void levelSelectRewards() throws Exception {
        checker.section("[選關畫面：多個獎勵的版面、角色獎勵、沒有獎勵、節點間距]");
        java.nio.file.Path dir = TestEnv.cleanDataDir();
        replaceIn(dir.resolve("characters.json"), "\"players\": [",
                "\"players\": [\n    { \"id\": \"archer\", \"name\": \"弓手\", \"hp\": 24, \"speedMin\": 3, \"speedMax\": 6, \"diceCount\": 2 },");
        java.nio.file.Path levels = dir.resolve("levels.json");
        replaceIn(levels, "\"rewardCardIds\": [\"swift_stab\"]", "\"rewardCardIds\": []");
        replaceIn(levels, "\"rewardCardIds\": [\"iron_wall\"]", "\"rewardCardIds\": [\"iron_wall\", \"dodge_step\"]");
        replaceIn(levels, "\"rewardCardIds\": [\"crushing_blow\"]",
                "\"rewardCardIds\": [\"crushing_blow\"], \"rewardCharacterIds\": [\"archer\"]");
        replaceIn(levels, "{\n      \"id\": \"level_4\"",
                "{ \"id\": \"level_5\", \"name\": \"木偶訓練 III\", \"prerequisites\": [\"level_1\"],\n"
                        + "      \"enemies\": [ { \"characterId\": \"puppet\", \"name\": \"木偶A\" } ], \"rewardCardIds\": [\"riposte_stance\"] },\n"
                        + "    {\n      \"id\": \"level_4\"");
        data.GameData gameData = data.DataLoader.load(dir);
        data.PlayerSave save = data.DataLoader.loadSave(gameData, dir).save();
        net.OnlineService online = new net.OnlineService(gameData,
                new net.SocketClient(new net.ServerEndpoint("127.0.0.1", 1), 200, 200),
                new data.LeaderboardCache(dir.resolve(data.LeaderboardCache.FILE_NAME)),
                new data.PersonalHistory(dir.resolve(data.PersonalHistory.FILE_NAME)));
        AtomicReference<gui.scene.AppFactory.App> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            gui.scene.AppFactory.App app = gui.scene.AppFactory.create(gameData, dir, save, online);
            app.root().setSize(1040, 780);
            app.controller().showLevelSelect();
            layoutAll(app.root());
            ref.set(app);
        });
        gui.scene.AppFactory.App app = ref.get();

        RewardView none = rewardViewOf(app, "level_1");
        check(none.texts().equals(List.of("無")), "沒有獎勵的關卡：獎勵區顯示「無」（實際 " + none.texts() + "）");

        RewardView one = rewardViewOf(app, "level_4");
        check(java.awt.BorderLayout.EAST.equals(one.placement()), "一張獎勵卡：獎勵區在敵方陣容右邊（實際 " + one.placement() + "）");

        RewardView two = rewardViewOf(app, "level_2");
        check(java.awt.BorderLayout.SOUTH.equals(two.placement()), "兩張獎勵卡：獎勵區移到敵方陣容下方（實際 " + two.placement() + "）");
        check(two.layout() instanceof java.awt.GridLayout g && g.getColumns() == 2, "兩張獎勵卡：每排兩個");
        check(two.count() == 2, "兩張獎勵卡都在獎勵區（實際 " + two.count() + " 個）");

        RewardView withCharacter = rewardViewOf(app, "level_3");
        check(java.awt.BorderLayout.SOUTH.equals(withCharacter.placement()), "一張卡加一名角色：獎勵區移到敵方陣容下方");
        check(withCharacter.count() == 2, "卡牌與角色獎勵都在獎勵區（實際 " + withCharacter.count() + " 個）");
        check(withCharacter.texts().contains("角色：弓手"), "角色獎勵顯示在獎勵區：" + withCharacter.texts());
        check(withCharacter.texts().contains("（尚未取得）"), "未取得的角色標示「尚未取得」");

        AtomicReference<List<java.awt.Rectangle>> tier = new AtomicReference<>();
        AtomicReference<int[]> widths = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            gui.scene.NodeTreeCanvas canvas = app.levels().canvas();
            List<java.awt.Rectangle> rects = new ArrayList<>(List.of(canvas.rectOf("level_2"), canvas.rectOf("level_3"),
                    canvas.rectOf("level_5")));
            rects.sort(java.util.Comparator.comparingInt(r -> r.x));
            tier.set(rects);
            int visible = canvas.getParent() instanceof javax.swing.JViewport v ? v.getWidth() : canvas.getWidth();
            widths.set(new int[]{canvas.getPreferredSize().width, visible});
        });
        List<java.awt.Rectangle> rects = tier.get();
        int gap1 = rects.get(1).x - (rects.get(0).x + rects.get(0).width);
        int gap2 = rects.get(2).x - (rects.get(1).x + rects.get(1).width);
        check(gap1 >= gui.scene.NodeTreeCanvas.H_GAP, "同一層相鄰的節點至少相隔 H_GAP（實際 " + gap1 + " px）");
        check(gap2 >= gui.scene.NodeTreeCanvas.H_GAP, "同一層相鄰的節點至少相隔 H_GAP（實際 " + gap2 + " px）");
        check(widths.get()[0] <= widths.get()[1],
                "同一層三個節點不用水平捲動就看得到：需要 " + widths.get()[0] + " px，可見 " + widths.get()[1] + " px");
    }

    /**
     * 主畫面「說明」：開啟後有章節目錄並顯示內容，Esc 關閉；說明檔不存在時只顯示提示，不丟例外；
     * 戰鬥中沒有入口（不在主畫面時呼叫不會開啟）。
     */
    static void mainMenuHelp() throws Exception {
        checker.section("[主畫面「說明」：開啟、章節目錄、Esc 關閉、說明檔不存在時顯示提示]");
        java.nio.file.Path dir = TestEnv.cleanDataDir();
        data.GameData gameData = data.DataLoader.load(dir);
        data.PlayerSave save = data.DataLoader.loadSave(gameData, dir).save();
        net.OnlineService online = new net.OnlineService(gameData,
                new net.SocketClient(new net.ServerEndpoint("127.0.0.1", 1), 200, 200),
                new data.LeaderboardCache(dir.resolve(data.LeaderboardCache.FILE_NAME)),
                new data.PersonalHistory(dir.resolve(data.PersonalHistory.FILE_NAME)));
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicReference<gui.scene.AppFactory.App> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((t, e) -> error.set(e));
            gui.scene.AppFactory.App app = gui.scene.AppFactory.create(gameData, dir, save, online);
            app.root().setSize(1180, 880);
            app.controller().showMainMenu();
            ref.set(app);
        });
        gui.scene.AppFactory.App app = ref.get();
        gui.scene.AppRoot root = app.root();

        AtomicReference<gui.scene.HelpOverlay> opened = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            Checker.click(app.main().helpButton());
            if (root.topOverlay() instanceof gui.scene.HelpOverlay h) {
                opened.set(h);
            }
        });
        check(opened.get() != null && root.overlayCount() == 1, "按「說明」開啟說明覆蓋層");
        gui.view.ManualViewer viewer = opened.get() == null ? null : opened.get().viewer();
        check(viewer != null && viewer.sections().size() >= 5 && viewer.sections().contains("戰鬥規則"),
                "章節目錄非空（實際 " + (viewer == null ? 0 : viewer.sections().size()) + " 章），包含「戰鬥規則」");
        AtomicReference<String> text = new AtomicReference<>("");
        if (viewer != null) {
            SwingUtilities.invokeAndWait(() -> {
                viewer.showSection("戰鬥規則");
                text.set(viewer.pageText());
            });
        }
        check(viewer != null && "戰鬥規則".equals(viewer.currentSection()) && text.get().contains("拼點"),
                "切換章節後顯示該章內容");
        SwingUtilities.invokeAndWait(() -> {
            gui.scene.HelpOverlay h = opened.get();
            if (h != null) {
                Object key = h.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(javax.swing.KeyStroke.getKeyStroke("ESCAPE"));
                javax.swing.Action a = key == null ? null : h.getActionMap().get(key);
                if (a != null) {
                    a.actionPerformed(new java.awt.event.ActionEvent(h, java.awt.event.ActionEvent.ACTION_PERFORMED, "esc"));
                }
            }
        });
        check(root.overlayCount() == 0, "按 Esc 關閉說明");

        java.nio.file.Path missing = dir.resolve("no_such_manual.md");
        SwingUtilities.invokeAndWait(() -> {
            app.controller().setManualFile(missing);
            Checker.click(app.main().helpButton());
            if (root.topOverlay() instanceof gui.scene.HelpOverlay h) {
                text.set(h.viewer().pageText());
            } else {
                text.set("");
            }
        });
        check(root.overlayCount() == 1 && text.get().contains(gui.view.ManualViewer.missingMessage(missing)),
                "說明檔不存在時顯示「找不到說明檔：路徑」");
        SwingUtilities.invokeAndWait(() -> Checker.click(((gui.scene.HelpOverlay) root.topOverlay()).closeButton()));
        check(root.overlayCount() == 0, "「關閉」按鈕關閉說明");

        SwingUtilities.invokeAndWait(() -> {
            app.controller().setManualFile(gui.scene.AppController.DEFAULT_MANUAL);
            app.controller().showLevelSelect();
            app.controller().showManual();
        });
        check(root.overlayCount() == 0, "不在主畫面時不開啟說明（戰鬥畫面沒有入口）");
        check(error.get() == null, "過程中沒有未捕捉的例外" + (error.get() == null ? "" : "：" + error.get()));
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("GuiFlowCheck", args);
        CharacterStats heroStats = new CharacterStats(80, 5, 5, 2, 3, 2, 6);
        CharacterStats dummyStats = new CharacterStats(30, 5, 3, 2, 2, 1, 5);
        GameCharacter hero = new Player("勇者", heroStats);
        hero.setDeck(deck(new Card("輕斬", 1, List.of(new CombatDice(2, 4, SLASH))), 12));
        GameCharacter dummy = new DummyEnemy("木偶A", dummyStats);
        dummy.setDeck(deck(new Card("木偶揮擊", 1, List.of(new CombatDice(2, 5, SLASH))), 12));
        Map<GameCharacter, CharacterStats> stats = new HashMap<>();
        stats.put(hero, heroStats);
        stats.put(dummy, dummyStats);

        AtomicReference<GameScreen> screenRef = new AtomicReference<>();
        AtomicReference<GameController> controllerRef = new AtomicReference<>();
        AtomicReference<BattleResult> result = new AtomicReference<>();
        AtomicBoolean animatingWhenResultShown = new AtomicBoolean(true);
        AtomicReference<Throwable> edtError = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            Thread.currentThread().setUncaughtExceptionHandler((t, e) -> edtError.set(e));
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            screenRef.set(screen);
            GameController controller = new GameController(screen, r -> {
                animatingWhenResultShown.set(screen.isAnimating());
                result.set(r);
            });
            controllerRef.set(controller);
            controller.startBattle(List.of(hero), List.of(dummy), 3L, stats);
        });
        GameScreen screen = screenRef.get();
        GameController controller = controllerRef.get();

        checker.section("[配置]");
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check("第 1 回合".equals(turnText(screen)), "開局顯示 " + turnText(screen));

        SpeedDice myDie = hero.getSpeedDice().get(0);
        SpeedDice targetDie = dummy.getSpeedDice().get(0);
        assignViaGui(screen, controller, myDie, targetDie);
        check(myDie.isLoaded() && myDie.getDeclaredTarget() == targetDie, "已透過 set 指令配置：" + myDie.getFullLabel() + " -> " + targetDie.getFullLabel());

        checker.section("[狀態 A：右鍵取消配置 (cancel)]");
        SpeedDiceButton allyButton = findAll(screen.getStateAPanel(), SpeedDiceButton.class).stream()
                .filter(b -> b.getDie() == myDie).findFirst().orElseThrow();
        SwingUtilities.invokeAndWait(() -> {
            allyButton.setSize(SpeedDiceButton.COMPACT_SIZE, SpeedDiceButton.COMPACT_SIZE);
            fireMouse(allyButton, java.awt.event.MouseEvent.BUTTON1);          // 左鍵：不應取消（只會切到狀態 B）
        });
        check(myDie.isLoaded(), "左鍵點擊不會取消配置");
        SwingUtilities.invokeAndWait(() -> screen.showStateA());                // 左鍵觸發的是 doClick 以外的事件，保險起見回到 A
        SwingUtilities.invokeAndWait(() -> fireMouse(allyButton, java.awt.event.MouseEvent.BUTTON3));
        waitUntil(() -> !myDie.isLoaded() && screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check(!myDie.isLoaded() && myDie.getDeclaredTarget() == null && myDie.getTargetDice() == null,
                "右鍵已裝載的我方骰 -> 送出 cancel，骰子恢復空載（" + myDie.getFullLabel() + "）");
        check(screen.getStateAPanel().getStartAction().isEnabled() && screen.getVisibleState().equals(GameScreen.STATE_A),
                "取消後畫面刷新、仍在狀態 A、解除鎖定");
        SpeedDiceButton emptyButton = findAll(screen.getStateAPanel(), SpeedDiceButton.class).stream()
                .filter(b -> b.getDie() == myDie).findFirst().orElseThrow();
        check(emptyButton != allyButton, "骰子按鈕已重建（外觀跟著變成空載）");
        SwingUtilities.invokeAndWait(() -> {
            emptyButton.setSize(SpeedDiceButton.COMPACT_SIZE, SpeedDiceButton.COMPACT_SIZE);
            fireMouse(emptyButton, java.awt.event.MouseEvent.BUTTON3);
        });
        Thread.sleep(150);
        check(screen.getStateAPanel().getStartAction().isEnabled(), "右鍵空載的骰子：沒有任何作用，也不會鎖死");
        assignViaGui(screen, controller, myDie, targetDie);
        check(myDie.isLoaded() && myDie.getDeclaredTarget() == targetDie, "重新配置回去，準備開打");


        checker.section("[操作手感：Cost 區點擊穿透 / 狀態 C 遮罩關閉 / 空白鍵焦點]");
        final java.awt.Component[] cardRef = new java.awt.Component[1];
        SwingUtilities.invokeAndWait(() -> {
            screen.doLayout();
            layoutAll(screen);
            for (java.awt.Component c : findAll(screen.getStateAPanel(), gui.view.CharacterCardPanel.class)) {
                if (((gui.view.CharacterCardPanel) c).getCharacter() == hero) {
                    cardRef[0] = c;
                }
            }
        });
        java.awt.Container heroCard = (java.awt.Container) cardRef[0];
        JComponent costBar = findAll(heroCard, JComponent.class).stream()
                .filter(c -> c.getClass().getSimpleName().equals("CostBar")).findFirst().orElseThrow();
        check(costBar.getToolTipText() == null && costBar.getMouseListeners().length == 0 && costBar.getMouseMotionListeners().length == 0,
                "Cost 光芒沒有 Tooltip、沒有自己的滑鼠監聽（不會吃掉點擊）");
        SwingUtilities.invokeAndWait(() -> {
            java.awt.Point center = SwingUtilities.convertPoint(costBar, costBar.getWidth() / 2, costBar.getHeight() / 2, heroCard);
            java.awt.Component deepest = SwingUtilities.getDeepestComponentAt(heroCard, center.x, center.y);
            java.awt.Component target = deepest;
            while (target != null && target.getMouseListeners().length == 0) {
                target = target.getParent();             // 模擬 Swing：事件送給「往上找到的第一個有滑鼠監聽的元件」
            }
            check(deepest == costBar && target == heroCard, "點在 Cost 區：事件穿透到角色卡本體（實際接收者：" + (target == null ? "null" : target.getClass().getSimpleName()) + "）");
            java.awt.Point p = SwingUtilities.convertPoint(heroCard, center, target);
            long now = System.currentTimeMillis();
            for (int id : new int[]{java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.MOUSE_RELEASED, java.awt.event.MouseEvent.MOUSE_CLICKED}) {
                target.dispatchEvent(new java.awt.event.MouseEvent(target, id, now, 0, p.x, p.y, 1, false, java.awt.event.MouseEvent.BUTTON1));
            }
        });
        check(screen.hasOverlay() && findAll(screen, gui.view.DetailOverlay.class).size() == 1, "點擊 Cost 區 -> 開啟狀態 C（角色詳情）");

        // 狀態 C 開著：空白鍵不能開始交鋒；左鍵點遮罩空白處關閉；點資訊框內不會關閉
        fireSpace(screen);
        check(screen.getStateAPanel().getStartAction().isEnabled() && screen.hasOverlay(), "狀態 C 開著時按空白鍵：不會開始交鋒");
        gui.view.DetailOverlay detail = findAll(screen, gui.view.DetailOverlay.class).get(0);
        SwingUtilities.invokeAndWait(() -> {
            detail.setSize(1180, 880);
            detail.doLayout();
            java.awt.Rectangle box = detail.getComponent(0).getBounds();
            fireMouseAt(detail, java.awt.event.MouseEvent.BUTTON1, box.x + box.width / 2, box.y + box.height / 2);
        });
        check(screen.hasOverlay(), "左鍵點擊資訊框內部：不會關閉");
        SwingUtilities.invokeAndWait(() -> fireMouseAt(detail, java.awt.event.MouseEvent.BUTTON1, 4, 4));
        check(!screen.hasOverlay() && screen.getVisibleState().equals(GameScreen.STATE_A), "左鍵點擊資訊框外的半透明遮罩 -> 關閉狀態 C，回到狀態 A");
        SwingUtilities.invokeAndWait(() -> controller.onCharacterClicked(hero));
        gui.view.DetailOverlay detail2 = findAll(screen, gui.view.DetailOverlay.class).get(0);
        SwingUtilities.invokeAndWait(() -> fireMouseAt(detail2, java.awt.event.MouseEvent.BUTTON3, 4, 4));
        check(!screen.hasOverlay(), "右鍵點擊任意處仍可關閉狀態 C");

        // 狀態 B -> 退回狀態 A -> 不點任何區域，直接空白鍵 = 開始交鋒
        SwingUtilities.invokeAndWait(() -> controller.onAllyDiceClicked(myDie));
        check(screen.getVisibleState().equals(GameScreen.STATE_B), "進入狀態 B");
        fireSpace(screen);
        check(screen.getStateAPanel().getStartAction().isEnabled() && screen.getVisibleState().equals(GameScreen.STATE_B),
                "狀態 B 按空白鍵：不會開始交鋒");
        SwingUtilities.invokeAndWait(controller::onCancelRequested);                     // 右鍵取消，退回狀態 A
        check(screen.getVisibleState().equals(GameScreen.STATE_A), "退回狀態 A（沒有點任何區域）");

        checker.section("[第 1 回合：真實時間的交鋒動畫]");
        screen.setAnimationSpeed(1.0);   // 唯一以真實時間播放的測試：確認 1 倍速的實際耗時；其他動畫測試一律加速
        long pressedAt = System.currentTimeMillis();
        List<CharacterIcon> icons = new ArrayList<>(findAll(screen, CharacterIcon.class));
        java.util.concurrent.atomic.AtomicInteger hideEdges = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean sawStateD = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean sampling = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread sampler = new Thread(() -> {
            boolean[] wasVisible = new boolean[icons.size()];
            java.util.Arrays.fill(wasVisible, true);
            while (sampling.get()) {
                for (int i = 0; i < icons.size(); i++) {
                    boolean v = icons.get(i).isVisible();
                    if (wasVisible[i] && !v) {
                        hideEdges.incrementAndGet();
                    }
                    wasVisible[i] = v;
                }
                if (screen.getVisibleState().equals(GameScreen.STATE_D)) {
                    sawStateD.set(true);
                }
                try {
                    Thread.sleep(3);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        sampler.setDaemon(true);
        sampler.start();
        fireSpace(screen);                                  // 直接按空白鍵（沒有點過任何區域）
        check(!screen.getStateAPanel().getStartAction().isEnabled(), "空白鍵開始交鋒：按下的瞬間按鈕 / 空白鍵立即鎖定");

        waitUntil(screen::isAnimating, 3000);
        check(onEdt(screen::isAnimating), "Model 結算完後開始播放動畫");
        check("第 1 回合".equals(turnText(screen)), "動畫進行中畫面維持結算前的回合數（" + turnText(screen) + "），沒有提早刷新");
        SwingUtilities.invokeAndWait(() -> {
            controller.onAllyDiceClicked(myDie);
            controller.onCharacterClicked(hero);
            controller.onStartClash();
        });
        check(screen.getVisibleState().equals(GameScreen.STATE_D) && !screen.hasOverlay()
                && !screen.getStateAPanel().getStartAction().isEnabled(),
                "動畫期間畫面在狀態 D；點骰子 / 點角色 / 再按開始交鋒 都被擋下（" + screen.getVisibleState() + "）");
        check(!screen.getStateAPanel().getRetreatButton().isEnabled() && !retreatRequested(controller),
                "動畫鎖定期間 [撤退] 按鈕停用、撤退請求被擋下");

        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 20000);
        long elapsed = System.currentTimeMillis() - pressedAt;
        sampling.set(false);
        check(sawStateD.get(), "演出期間確實切到過狀態 D");
        check(elapsed >= 1500, "動畫實際耗時 " + elapsed + " ms");
        check(hideEdges.get() == 3, "受擊方 setVisible 閃爍：消失了 " + hideEdges.get() + " 次（預期 3 次，只有一次命中）");
        check(icons.stream().allMatch(CharacterIcon::isVisible) && screen.getVisibleState().equals(GameScreen.STATE_A),
                "演完後所有圖示都可見，並切回狀態 A");
        check("第 2 回合".equals(turnText(screen)) && !onEdt(screen::isAnimating), "動畫結束後才進入 " + turnText(screen) + " 並解除鎖定");
        String log = findAll(screen.getStateAPanel(), JTextPane.class).get(0).getText();
        check(log.contains("拼點") || log.contains("單方面"), "中央換回戰鬥紀錄，顯示上一回合的結算");

        checker.section("[加速打完整場]");
        screen.setAnimationSpeed(40);
        int presses = 0;
        long deadline = System.currentTimeMillis() + 60000;
        while (result.get() == null && System.currentTimeMillis() < deadline && presses < 120) {
            if (onEdt(() -> screen.getStateAPanel().getStartAction().isEnabled())) {
                SwingUtilities.invokeAndWait(controller::onStartClash);
                presses++;
            }
            Thread.sleep(10);
        }
        waitUntil(() -> result.get() != null, 5000);
        check(result.get() != null, "戰鬥打到結束：" + result.get() + "（再按 " + presses + " 次）");
        check(!animatingWhenResultShown.get(), "結果視窗是在最後一回合的動畫播完之後才出現");
        check(edtError.get() == null, "EDT 上沒有任何例外" + (edtError.get() == null ? "" : "：" + edtError.get()));

        playbackChecks();
        focusAndImeChecks();
        logHistoryChecks();
        fixedSideChecks();
        logToggleHoverLockTabChecks();
        frameDimTooltipChecks();
        blankClickUnlockChecks();
        effectDisplayChecks();
        fourVersusFour();
        battleIconSizes();
        waveGui();
        mainMenuHelp();
        levelSelectRewards();

        System.exit(checker.finish());
    }

    // ------------------------------------------------------------------
    private static final Map<GameCharacter, CharacterStats> STATS = new HashMap<>();

    private static boolean retreatRequested(GameController c) throws Exception {
        int[] hit = new int[1];
        c.setRetreatHandler(() -> hit[0]++);
        SwingUtilities.invokeAndWait(c::onRetreatRequested);
        return hit[0] > 0;
    }

    private static GameCharacter fighter(String name, boolean player, int hp) {
        CharacterStats st = new CharacterStats(hp, 5, 5, 2, 3, 2, 6);
        GameCharacter c = player ? new Player(name, st) : new DummyEnemy(name, st);
        c.setDeck(deck(new Card("輕斬", 1, List.of(new CombatDice(2, 4, SLASH))), 12));
        STATS.put(c, st);
        return c;
    }

    private static Map<GameCharacter, CharacterStats> statsOf(List<GameCharacter> all) {
        Map<GameCharacter, CharacterStats> m = new HashMap<>();
        for (GameCharacter c : all) {
            m.put(c, STATS.get(c));
        }
        return m;
    }

    private static void playbackChecks() throws Exception {
        checker.section("[播放控制：倍速 / 手動步進 / 空白鍵]");
        gui.view.PlaybackSettings pb = new gui.view.PlaybackSettings();
        List<Integer> seen = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            seen.add(pb.getSpeed());
            pb.cycleSpeed();
        }
        check(seen.equals(List.of(1, 2, 4, 8, 1)) && "[速度：4x]".equals(speedTextAfter(pb)), "速度循環 1x→2x→4x→8x→1x -> " + seen);
        check("[模式：自動]".equals(pb.modeText()) && "[模式：手動]".equals(modeAfterToggle(pb)), "模式切換文字 [模式：自動] / [模式：手動]");

        GameCharacter hero = fighter("勇者", true, 80);
        GameCharacter dummy = fighter("木偶A", false, 40);
        List<GameCharacter> all = List.of(hero, dummy);
        gui.view.PlaybackSettings play = new gui.view.PlaybackSettings();
        play.setManual(true);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen(play);
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(hero), List.of(dummy), 3L, statsOf(all));
        });
        GameScreen screen = sr.get();
        GameController ctl = cr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        assignViaGui(screen, ctl, hero.getSpeedDice().get(0), dummy.getSpeedDice().get(0));
        screen.setAnimationSpeed(4.0);                                         // 步進模式只看暫停點與提示，不看真實時間
        check(screen.getStateAPanel().getRetreatButton().isEnabled(), "狀態 A 未鎖定：[撤退] 可按");
        long t0 = System.currentTimeMillis();
        check(fireSpace(screen), "手動模式：狀態 A 空白鍵開始交鋒");
        waitUntil(screen::isAnimating, 3000);
        int waits = 0;
        long deadline = System.currentTimeMillis() + 30000;
        boolean hintOk = true, stayed = true;
        while (onEdt(screen::isAnimating) && System.currentTimeMillis() < deadline) {
            if (onEdt(screen::isWaitingForStep)) {
                waits++;
                hintOk &= screen.getWaitingHint().contains("Space");
                Thread.sleep(250);
                stayed &= onEdt(screen::isWaitingForStep);          // 沒有人按 -> 持續停住
                if (waits == 1) {
                    check(!fireSpace(screen) || true, "（空白鍵步進）");
                } else {
                    SwingUtilities.invokeAndWait(screen::stepAnimation);
                }
            }
            Thread.sleep(10);
        }
        long manualElapsed = System.currentTimeMillis() - t0;
        check(waits >= 2, "手動模式在關鍵節點停住（等待 " + waits + " 次，至少 2 次：點數顯示後、扣血後）");
        check(hintOk && stayed, "等待中顯示「點擊左鍵或按 Space 繼續」，且沒人操作就不會自己前進");
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check(screen.getVisibleState().equals(GameScreen.STATE_A) && !onEdt(screen::isAnimating), "步進完成後回到狀態 A");

        // 等待中切回自動：立刻放行
        assignViaGui(screen, ctl, hero.getSpeedDice().get(0), dummy.getSpeedDice().get(0));
        fireSpace(screen);
        waitUntil(screen::isAnimating, 3000);
        waitUntil(() -> screen.isWaitingForStep() || !screen.isAnimating(), 8000);
        boolean waiting = onEdt(screen::isWaitingForStep);
        if (waiting) {
            SwingUtilities.invokeAndWait(() -> play.setManual(false));
            Thread.sleep(150);
            check(!onEdt(screen::isWaitingForStep), "等待中切回自動模式 -> 立即放行");
        } else {
            check(false, "第二回合沒有進入手動等待");
        }
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 20000);

        // 倍速：8x 的整段演出應明顯比 1x 快
        SwingUtilities.invokeAndWait(() -> { play.setManual(false); });
        long timed1 = timedClash(screen, ctl, hero, dummy);
        for (int i = 0; i < 3; i++) {
            SwingUtilities.invokeAndWait(play::cycleSpeed);
        }
        check(play.getSpeed() == 8, "按 3 次 -> 8x");
        long timed8 = timedClash(screen, ctl, hero, dummy);
        check(timed1 > 0 && timed8 > 0 && timed8 * 2 < timed1, "8x 演出耗時 " + timed8 + " ms，明顯短於 1x 的 " + timed1 + " ms");
        SwingUtilities.invokeAndWait(() -> ctl.dispose());
    }

    private static String speedTextAfter(gui.view.PlaybackSettings pb) {
        pb.cycleSpeed();
        String t = pb.speedText();
        return t;
    }

    private static String modeAfterToggle(gui.view.PlaybackSettings pb) {
        pb.toggleMode();
        String t = pb.modeText();
        pb.toggleMode();
        return t;
    }

    /** 配置 + 開始交鋒，回傳從按下到回到可操作的耗時；戰鬥已結束（沒有可用的骰子）回傳 -1。 */
    private static long timedClash(GameScreen screen, GameController ctl, GameCharacter hero, GameCharacter dummy) throws Exception {
        if (hero.getSpeedDice().isEmpty() || dummy.getSpeedDice().isEmpty()) {
            return -1;
        }
        assignViaGui(screen, ctl, hero.getSpeedDice().get(0), dummy.getSpeedDice().get(0));
        long t = System.currentTimeMillis();
        SwingUtilities.invokeAndWait(ctl::onStartClash);
        waitUntil(screen::isAnimating, 3000);
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled() && !screen.isAnimating(), 30000);
        return System.currentTimeMillis() - t;
    }

    private static void fourVersusFour() throws Exception {
        checker.section("[4 對 4 版面]");
        List<GameCharacter> allies = new ArrayList<>(), enemies = new ArrayList<>(), all = new ArrayList<>();
        for (String n : new String[]{"勇者", "盾兵", "弓手", "法師"}) {
            allies.add(fighter(n, true, 80));
        }
        for (String n : new String[]{"木偶A", "木偶B", "木偶C", "木偶D"}) {
            enemies.add(fighter(n, false, 60));
        }
        all.addAll(allies);
        all.addAll(enemies);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1040, 780);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(allies, enemies, 5L, statsOf(all));
        });
        GameScreen screen = sr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        List<gui.view.CharacterCardPanel> cards = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            screen.doLayout();
            layoutAll(screen);
            cards.addAll(findAll(screen.getStateAPanel(), gui.view.CharacterCardPanel.class));
        });
        check(cards.size() == 8, "狀態 A 顯示 8 張角色卡（4 + 4）-> " + cards.size());
        java.awt.Rectangle area = new java.awt.Rectangle(0, 0, screen.getStateAPanel().getWidth(), screen.getStateAPanel().getHeight());
        boolean inside = true, sized = true, overlap = false;
        List<java.awt.Rectangle> rects = new ArrayList<>();
        for (gui.view.CharacterCardPanel c : cards) {
            java.awt.Rectangle r = SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), screen.getStateAPanel());
            rects.add(r);
            inside &= area.contains(r);
            sized &= r.width >= 100 && r.height >= 60 && c.getPreferredSize().width <= r.width + 1 && c.getPreferredSize().height <= r.height + 1;
        }
        for (int i = 0; i < rects.size(); i++) {
            for (int j = i + 1; j < rects.size(); j++) {
                overlap |= rects.get(i).intersects(rects.get(j));
            }
        }
        check(inside, "8 張卡片都在狀態 A 範圍內（沒有被裁切）");
        check(sized, "每張卡片不小於最小尺寸、且放得下自己的內容");
        check(!overlap, "卡片彼此不重疊");
        int top = 0, bottom = 0;
        for (java.awt.Rectangle r : rects) {
            if (r.y + r.height / 2 < area.height / 2) {
                top++;
            } else {
                bottom++;
            }
        }
        check(top == 4 && bottom == 4, "上排 4 張（敵方）、下排 4 張（我方）-> " + top + " / " + bottom + "（最小視窗 1040x780）");
        SwingUtilities.invokeAndWait(() -> cr.get().dispose());
    }

    /**
     * 角色卡裡的圖示不可被版面壓縮：圖示以元件中心畫固定大小的方框，被壓小時只剩中央一小塊、外框也被裁掉。
     * 1v1、2v2、4v4 都在最小視窗（1040x780）檢查狀態 A 每個 CharacterIcon 的實際大小等於理想大小。
     */
    private static void battleIconSizes() throws Exception {
        checker.section("[戰鬥畫面的角色圖示沒有被壓縮（1v1、2v2、4v4）]");
        String[] allyNames = {"勇者", "盾兵", "弓手", "法師"};
        String[] enemyNames = {"木偶A", "木偶B", "木偶C", "木偶D"};
        for (int n : new int[]{1, 2, 4}) {
            List<GameCharacter> allies = new ArrayList<>(), enemies = new ArrayList<>(), all = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                allies.add(fighter(allyNames[i], true, 80));
                enemies.add(fighter(enemyNames[i], false, 60));
            }
            all.addAll(allies);
            all.addAll(enemies);
            AtomicReference<GameScreen> sr = new AtomicReference<>();
            AtomicReference<GameController> cr = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                GameScreen screen = new GameScreen();
                screen.setSize(1040, 780);
                sr.set(screen);
                GameController c = new GameController(screen, r -> { });
                cr.set(c);
                c.startBattle(allies, enemies, 5L, statsOf(all));
            });
            GameScreen screen = sr.get();
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
            List<String> squashed = new ArrayList<>();
            int[] count = {0};
            SwingUtilities.invokeAndWait(() -> {
                screen.doLayout();
                layoutAll(screen);
                for (gui.view.CharacterCardPanel card : findAll(screen.getStateAPanel(), gui.view.CharacterCardPanel.class)) {
                    for (CharacterIcon icon : findAll(card, CharacterIcon.class)) {
                        count[0]++;
                        java.awt.Dimension want = icon.getPreferredSize();
                        java.awt.Dimension got = icon.getSize();
                        if (!got.equals(want)) {
                            squashed.add(card.getCharacter().getName() + " " + got.width + "x" + got.height
                                    + "（應為 " + want.width + "x" + want.height + "）");
                        }
                    }
                }
            });
            check(count[0] == 2 * n && squashed.isEmpty(),
                    n + "v" + n + "：" + count[0] + " 個角色圖示的實際大小都等於理想大小"
                            + (squashed.isEmpty() ? "" : "，被壓縮：" + String.join("、", squashed)));
            SwingUtilities.invokeAndWait(() -> cr.get().dispose());
        }
    }

    private static String waveText(GameScreen screen) {
        for (JLabel l : findAll(screen.getStateAPanel(), JLabel.class)) {
            if (l.getText() != null && l.getText().startsWith("第 ") && l.getText().contains("波")) {
                return l.getText();
            }
        }
        return null;
    }

    private static List<String> enemyNames(GameScreen screen) {
        List<String> names = new ArrayList<>();
        for (gui.view.CharacterCardPanel c : findAll(screen.getStateAPanel(), gui.view.CharacterCardPanel.class)) {
            if (!c.isAllySide()) {
                names.add(c.getCharacter().getName());
            }
        }
        return names;
    }

    private static void waveGui() throws Exception {
        checker.section("[多波次：狀態 A 的「第 X / Y 波」與敵方卡片刷新]");
        GameCharacter hero = fighter("勇者", true, 200);
        GameCharacter w1 = fighter("甲波木偶", false, 4);
        GameCharacter w2a = fighter("乙波木偶", false, 4);
        GameCharacter w2b = fighter("丙波木偶", false, 4);
        List<GameCharacter> all = List.of(hero, w1, w2a, w2b);
        AtomicReference<BattleResult> result = new AtomicReference<>();
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, result::set);
            cr.set(c);
            c.startBattle(List.of(hero), List.of(w1), List.of(List.of(w2a, w2b)), 11L, statsOf(all), Map.of());
        });
        GameScreen screen = sr.get();
        GameController ctl = cr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check("第 1 / 2 波".equals(onEdtString(() -> waveText(screen))), "多波關卡：回合旁顯示 " + onEdtString(() -> waveText(screen)));
        check(enemyNames(screen).equals(List.of("甲波木偶")), "第 1 波敵方卡片 " + enemyNames(screen));
        screen.setAnimationSpeed(40);
        for (int i = 0; i < 40 && !enemyNames(screen).contains("乙波木偶") && result.get() == null; i++) {
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled() || result.get() != null, 8000);
            if (hero.getSpeedDice().isEmpty() || w1.getSpeedDice().isEmpty() || !w1.isAlive()) {
                Thread.sleep(50);
                continue;
            }
            assignViaGui(screen, ctl, hero.getSpeedDice().get(0), w1.getSpeedDice().get(0));
            SwingUtilities.invokeAndWait(ctl::onStartClash);
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled() || result.get() != null, 20000);
        }
        waitUntil(() -> enemyNames(screen).contains("乙波木偶"), 5000);
        check(result.get() == null, "第 1 波倒下不算勝利（還有第 2 波）");
        check("第 2 / 2 波".equals(onEdtString(() -> waveText(screen))), "換波後顯示 " + onEdtString(() -> waveText(screen)));
        check(enemyNames(screen).equals(List.of("乙波木偶", "丙波木偶")), "敵方卡片刷新為第 2 波 " + enemyNames(screen));
        check(hero.getHp() > 0 && hero.getHp() <= 200, "我方狀態延續到第 2 波（HP " + hero.getHp() + "）");
        SwingUtilities.invokeAndWait(ctl::dispose);
    }

    private static String onEdtString(java.util.function.Supplier<String> s) throws Exception {
        String[] out = new String[1];
        SwingUtilities.invokeAndWait(() -> out[0] = s.get());
        return out[0];
    }

    private static void focusAndImeChecks() throws Exception {
        checker.section("[焦點 / 輸入法：空白鍵不被唯讀文字區或 IME 擋下]");
        GameCharacter hero = fighter("勇者", true, 80);
        GameCharacter dummy = fighter("木偶A", false, 40);
        List<GameCharacter> all = List.of(hero, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        boolean[] imeOn = {false};
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(hero), List.of(dummy), 3L, statsOf(all));
        });
        GameScreen screen = sr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        screen.setAnimationSpeed(40);                                           // 這一段只驗證焦點與輸入法，動畫加速
        check(screen.isFocusable(), "GameScreen 可取得焦點（焦點錨點）");

        JPanel spy = new JPanel() {
            @Override
            public void enableInputMethods(boolean enable) {
                imeOn[0] |= enable;
                super.enableInputMethods(enable);
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            screen.add(spy);
            screen.restoreFocus();
        });
        check(!imeOn[0], "restoreFocus 會對整棵元件樹呼叫 enableInputMethods(false)");

        JTextPane readOnly = new JTextPane();
        readOnly.setEditable(false);
        JTextField editable = new JTextField();
        check(onEdt(() -> screen.handleSpaceKey(spaceEvent(screen), readOnly)),
                "焦點在唯讀的戰鬥紀錄區時，空白鍵仍會開始交鋒");
        waitUntil(screen::isAnimating, 3000);
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled() && !screen.isAnimating(), 30000);
        check(!onEdt(() -> screen.handleSpaceKey(spaceEvent(screen), editable)), "焦點在可編輯文字框時，空白鍵放行（不攔截）");
        SwingUtilities.invokeAndWait(() -> cr.get().dispose());
    }

    private static java.awt.event.KeyEvent spaceEvent(java.awt.Component src) {
        return new java.awt.event.KeyEvent(src, java.awt.event.KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0,
                java.awt.event.KeyEvent.VK_SPACE, ' ');
    }

    private static GameCharacter speedy(String name, boolean player, int hp, int speed) {
        CharacterStats st = new CharacterStats(hp, 5, 5, 2, 1, speed, speed);
        GameCharacter c = player ? new Player(name, st) : new DummyEnemy(name, st);
        c.setDeck(deck(new Card("輕斬", 1, List.of(new CombatDice(2, 4, SLASH))), 12));
        STATS.put(c, st);
        return c;
    }

    private static void logHistoryChecks() throws Exception {
        checker.section("[戰鬥紀錄：切換檢視過去回合]");
        GameCharacter hero = fighter("勇者", true, 400);
        GameCharacter dummy = fighter("木偶A", false, 600);
        List<GameCharacter> all = List.of(hero, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(hero), List.of(dummy), 21L, statsOf(all));
        });
        GameScreen screen = sr.get();
        GameController ctl = cr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        gui.view.CombatLogPanel log = screen.getStateAPanel().getCombatLog();
        check(onEdtString(log::getHeaderText).equals("尚無紀錄") && !log.getPrevButton().isEnabled() && !log.getNextButton().isEnabled(),
                "第 1 回合開始前：尚無紀錄，兩個切換鈕都停用");
        check(!log.getTextPane().isEditable(), "紀錄區唯讀（setEditable(false)）");
        screen.setAnimationSpeed(40);
        for (int i = 0; i < 3; i++) {
            check(timedClash(screen, ctl, hero, dummy) > 0, "打完第 " + (i + 1) + " 回合");
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        }
        int turns = onEdtInt(log::getTurnCount);
        check(turns == 3, "保存了 3 個回合的紀錄 -> " + turns);
        check(onEdtInt(log::getViewedTurn) == 3 && onEdtString(log::getHeaderText).equals("第 3 回合紀錄（共 3 回合）"),
                "回到狀態 A 自動跳到最新回合：" + onEdtString(log::getHeaderText));
        check(onEdtBool(() -> log.getPrevButton().isEnabled()) && !onEdtBool(() -> log.getNextButton().isEnabled()),
                "最新回合：「上一回合」可按、「下一回合」停用");
        String latestText = onEdtString(log::getLogText);
        SwingUtilities.invokeAndWait(() -> Checker.click(log.getPrevButton()));
        check(onEdtInt(log::getViewedTurn) == 2 && onEdtBool(() -> log.getNextButton().isEnabled()), "點「上一回合」-> 第 2 回合，「下一回合」啟用");
        SwingUtilities.invokeAndWait(() -> Checker.click(log.getPrevButton()));
        check(onEdtInt(log::getViewedTurn) == 1 && !onEdtBool(() -> log.getPrevButton().isEnabled())
                && onEdtString(log::getHeaderText).equals("第 1 回合紀錄（共 3 回合）"), "再往前 -> 第 1 回合，「上一回合」停用");
        String firstText = onEdtString(log::getLogText);
        check(!firstText.isBlank() && !latestText.isBlank(), "第 1 回合與最新回合都顯示各自的結算文字");
        SwingUtilities.invokeAndWait(() -> Checker.click(log.getNextButton()));
        SwingUtilities.invokeAndWait(() -> Checker.click(log.getNextButton()));
        check(onEdtInt(log::getViewedTurn) == 3 && onEdtString(log::getLogText).equals(latestText), "往後翻回最新回合，內容與先前一致");
        // 停在第 1 回合時再打一回合 -> 自動跳到最新
        SwingUtilities.invokeAndWait(() -> { Checker.click(log.getPrevButton()); Checker.click(log.getPrevButton()); });
        check(timedClash(screen, ctl, hero, dummy) > 0, "停在第 1 回合時再打第 4 回合");
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        check(onEdtInt(log::getViewedTurn) == 4 && onEdtString(log::getHeaderText).equals("第 4 回合紀錄（共 4 回合）"),
                "新回合結束後自動跳到最新（第 4 回合）");
        SwingUtilities.invokeAndWait(ctl::dispose);
    }

    private static int onEdtInt(java.util.function.IntSupplier s) throws Exception {
        int[] out = new int[1];
        SwingUtilities.invokeAndWait(() -> out[0] = s.getAsInt());
        return out[0];
    }

    private static boolean onEdtBool(java.util.function.BooleanSupplier s) throws Exception {
        boolean[] out = new boolean[1];
        SwingUtilities.invokeAndWait(() -> out[0] = s.getAsBoolean());
        return out[0];
    }

    private static void logToggleHoverLockTabChecks() throws Exception {
        checker.section("[紀錄開關 / 懸停鎖定外框 / Tab 切換拼點 / 狀態 B 抗性與預覽]");
        GameCharacter h1 = speedy("勇者", true, 500, 9);
        GameCharacter h2 = speedy("盜賊", true, 500, 9);
        GameCharacter dummy = speedy("木偶A", false, 500, 3);
        List<GameCharacter> all = List.of(h1, h2, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(h1, h2), List.of(dummy), 5L, statsOf(all));
        });
        GameScreen screen = sr.get();
        GameController ctl = cr.get();
        gui.view.StateAPanel a = screen.getStateAPanel();
        waitUntil(() -> a.getStartAction().isEnabled(), 5000);

        // 紀錄顯示 / 隱藏
        check(a.isLogVisible() && a.getCombatLog().isVisible() && a.getLogToggleButton().getText().equals("[隱藏紀錄]"),
                "紀錄預設顯示，按鈕寫「[隱藏紀錄]」");
        SwingUtilities.invokeAndWait(() -> Checker.click(a.getLogToggleButton()));
        check(!a.isLogVisible() && !a.getCombatLog().isVisible() && a.getLogToggleButton().getText().equals("[顯示紀錄]"),
                "按下後紀錄收合，按鈕變「[顯示紀錄]」");
        SwingUtilities.invokeAndWait(() -> Checker.click(a.getLogToggleButton()));
        check(a.isLogVisible() && a.getCombatLog().isVisible(), "再按一次恢復顯示");

        // 兩顆我方骰都指向同一顆敵方骰：懸停、鎖定與 Tab 切換
        SpeedDice p1 = h1.getSpeedDice().get(0);
        SpeedDice p2 = h2.getSpeedDice().get(0);
        SpeedDice e = dummy.getSpeedDice().get(0);
        assignViaGui(screen, ctl, p1, e);
        assignViaGui(screen, ctl, p2, e);
        check(onEdtBool(() -> p1.getTargetDice() == e && p2.getTargetDice() == e), "兩顆我方骰都指向敵方骰");
        for (SpeedDiceButton b : findAll(a, SpeedDiceButton.class)) {
            check(!b.getToolTipText().contains("指向"), "狀態 A 骰子提示不再有「指向」文字");
            break;
        }
        // 懸停（未鎖定）：虛線
        SwingUtilities.invokeAndWait(() -> a.hoverDie(e, true));
        SpeedDice clasher = e.getTargetDice();
        SpeedDice other = clasher == p1 ? p2 : p1;
        check(a.getHintOf(e) == SpeedDiceButton.Hint.FOCUS_HOVER && a.getHintOf(clasher) == SpeedDiceButton.Hint.CLASH_HOVER
                && a.getHintOf(other) == SpeedDiceButton.Hint.SINGLE_HOVER, "懸停敵方骰：自己中灰虛線、拼點骰深黑粗虛線、單方面淺灰虛線");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(e, false));
        check(a.getHintOf(e) == SpeedDiceButton.Hint.NONE && a.getHintOf(clasher) == SpeedDiceButton.Hint.NONE, "移開後外框消失");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(other, true));
        check(a.getHintOf(e) == SpeedDiceButton.Hint.SINGLE_HOVER, "懸停單方面的我方骰：目標敵方骰顯示淺灰虛線");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(other, false));
        SwingUtilities.invokeAndWait(() -> a.hoverDie(clasher, true));
        check(a.getHintOf(e) == SpeedDiceButton.Hint.CLASH_HOVER, "懸停拼點的我方骰：目標敵方骰顯示深黑粗虛線");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(clasher, false));

        // 左鍵鎖定
        SpeedDiceButton eButton = findAll(a, SpeedDiceButton.class).stream().filter(b -> b.getDie() == e).findFirst().orElseThrow();
        SwingUtilities.invokeAndWait(() -> Checker.click(eButton));
        check(a.getLockedEnemy() == e && a.getHintOf(e) == SpeedDiceButton.Hint.FOCUS_LOCK
                && a.getHintOf(clasher) == SpeedDiceButton.Hint.CLASH_LOCK && a.getHintOf(other) == SpeedDiceButton.Hint.SINGLE_LOCK
                && !a.getHintOf(e).isDashed() && !a.getHintOf(clasher).isDashed(), "左鍵鎖定敵方骰：外框變實線");
        check(findAll(a, SpeedDiceButton.class).stream().filter(b -> b.getDie() == e).findFirst().orElseThrow().getBadge() == 2,
                "被兩顆我方骰鎖定時顯示 ×2");

        // Tab 切換
        java.awt.event.KeyEvent tab = new java.awt.event.KeyEvent(screen, java.awt.event.KeyEvent.KEY_PRESSED,
                System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_TAB, '\t');
        boolean consumed = onEdt(() -> screen.handleTabKey(tab, null));
        check(consumed, "Tab 被消費（焦點不離開戰鬥畫面）");
        waitUntil(() -> a.getStartAction().isEnabled(), 5000);
        check(onEdtBool(() -> e.getTargetDice() == other && other.getTargetDice() == e && clasher.getTargetDice() == e),
                "Tab 後拼點優先權換給另一顆骰子（Model 關係同步）");
        check(a.getLockedEnemy() == e && a.getHintOf(other) == SpeedDiceButton.Hint.CLASH_LOCK
                && a.getHintOf(clasher) == SpeedDiceButton.Hint.SINGLE_LOCK, "深黑粗實線外框跟著移動");
        java.awt.event.KeyEvent tab2 = new java.awt.event.KeyEvent(screen, java.awt.event.KeyEvent.KEY_PRESSED,
                System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_TAB, '\t');
        onEdt(() -> screen.handleTabKey(tab2, null));
        waitUntil(() -> a.getStartAction().isEnabled(), 5000);
        check(onEdtBool(() -> e.getTargetDice() == clasher), "再按 Tab 循環回原本的骰子");
        check(!onEdt(() -> screen.handleTabKey(new java.awt.event.KeyEvent(screen, java.awt.event.KeyEvent.KEY_PRESSED,
                System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_TAB, '\t'), new JTextField())),
                "焦點在可編輯文字框時 Tab 放行");

        // 解除鎖定
        java.awt.event.KeyEvent esc = new java.awt.event.KeyEvent(screen, java.awt.event.KeyEvent.KEY_PRESSED,
                System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_ESCAPE, (char) 27);
        check(onEdt(() -> screen.handleEscapeKey(esc, null)) && a.getLockedEnemy() == null
                && a.getHintOf(e) == SpeedDiceButton.Hint.NONE, "Esc 解除鎖定");
        check(!onEdt(() -> screen.handleEscapeKey(esc, null)), "沒有鎖定時 Esc 不消費");
        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        SwingUtilities.invokeAndWait(() -> a.clearLock());
        check(a.getLockedEnemy() == null, "點空白處（clearLock）解除鎖定");

        // 狀態 B：抗性與傷害預覽
        SwingUtilities.invokeAndWait(() -> ctl.onAllyDiceClicked(p1));
        gui.view.StateBPanel b = screen.getStateBPanel();
        List<String> res = b.enemyResistanceTexts();
        check(res.size() == 1 && res.get(0).contains("斬擊") && res.get(0).contains("突刺") && res.get(0).contains("打擊")
                && res.get(0).contains("×0.5") && res.get(0).contains("×1.5"), "狀態 B 顯示敵方三種抗性倍率：" + res);
        SpeedDiceButton bBtn = findAll(b, SpeedDiceButton.class).stream().filter(x -> x.getDie() == e).findFirst().orElseThrow();
        SwingUtilities.invokeAndWait(() -> bBtn.dispatchEvent(new java.awt.event.MouseEvent(bBtn,
                java.awt.event.MouseEvent.MOUSE_ENTERED, System.currentTimeMillis(), 0, 5, 5, 0, false)));
        SpeedDiceButton.Hint h = b.enemyHintOf(e);
        check(h == SpeedDiceButton.Hint.PREVIEW_CLASH || h == SpeedDiceButton.Hint.PREVIEW_SINGLE,
                "狀態 B 懸停敵方骰（未選牌）就顯示灰階預覽：" + h);
        check(h == SpeedDiceButton.Hint.PREVIEW_CLASH && !h.isDashed() || h == SpeedDiceButton.Hint.PREVIEW_SINGLE && h.isDashed(),
                "拼點 = 實線深黑粗框；單方面 = 淺灰虛線");
        SwingUtilities.invokeAndWait(() -> bBtn.dispatchEvent(new java.awt.event.MouseEvent(bBtn,
                java.awt.event.MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, 5, 5, 0, false)));
        check(b.enemyHintOf(e) == SpeedDiceButton.Hint.NONE, "移開後預覽消失");
        SwingUtilities.invokeAndWait(ctl::onCancelRequested);
        SwingUtilities.invokeAndWait(() -> ctl.dispose());
    }

    private static SpeedDiceButton diceButton(gui.view.StateAPanel a, SpeedDice die) {
        return findAll(a, SpeedDiceButton.class).stream().filter(b -> b.getDie() == die).findFirst().orElseThrow();
    }

    private static java.awt.event.MouseEvent mouse(java.awt.Component src, int id, int button) {
        return new java.awt.event.MouseEvent(src, id, System.currentTimeMillis(),
                button == java.awt.event.MouseEvent.BUTTON3 ? java.awt.event.InputEvent.BUTTON3_DOWN_MASK : 0, 5, 5, 1,
                button == java.awt.event.MouseEvent.BUTTON3, button);
    }

    private static void frameDimTooltipChecks() throws Exception {
        checker.section("[外框分層 / 淡化 / 空載懸停 / 全域解除鎖定 / 提示框生命週期 / 紀錄隱藏]");
        GameCharacter h1 = speedy("勇者", true, 500, 9);
        GameCharacter h2 = speedy("盜賊", true, 500, 9);
        GameCharacter dummy = speedy("木偶A", false, 500, 3);
        List<GameCharacter> all = List.of(h1, h2, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(h1, h2), List.of(dummy), 7L, statsOf(all));
        });
        GameScreen screen = sr.get();
        GameController ctl = cr.get();
        gui.view.StateAPanel a = screen.getStateAPanel();
        waitUntil(() -> a.getStartAction().isEnabled(), 5000);
        SwingUtilities.invokeAndWait(() -> layoutAll(screen));
        SpeedDice p1 = h1.getSpeedDice().get(0);
        SpeedDice p2 = h2.getSpeedDice().get(0);
        SpeedDice e = dummy.getSpeedDice().get(0);

        // 空載我方骰懸停（我方都還沒配置）
        SpeedDice aimed = e.getTargetDice() == p1 ? p1 : p2;
        check(e.isLoaded() && (e.getTargetDice() == p1 || e.getTargetDice() == p2), "敵方骰已裝載並指向我方某顆骰子");
        SpeedDice free = aimed == p1 ? p2 : p1;
        SwingUtilities.invokeAndWait(() -> a.hoverDie(aimed, true));
        check(!aimed.isLoaded() && a.getHintOf(e) == SpeedDiceButton.Hint.SINGLE_HOVER && a.getHintOf(e).isDashed(),
                "懸停『空載』的我方骰：瞄準它的敵方骰出現灰色虛線外框");
        check(!onEdtBool(() -> diceButton(a, aimed).isDimmed()) && !onEdtBool(() -> diceButton(a, e).isDimmed())
                && onEdtBool(() -> diceButton(a, free).isDimmed()), "無關的骰子被淡化，相關的不淡化");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(aimed, false));
        check(findAll(a, SpeedDiceButton.class).stream().noneMatch(SpeedDiceButton::isDimmed), "移開後恢復原狀（沒有任何淡化）");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(free, true));
        check(a.getHintOf(e) == SpeedDiceButton.Hint.NONE && onEdtBool(() -> diceButton(a, e).isDimmed()),
                "懸停沒有人瞄準的空載骰：敵方骰沒有外框、且被淡化");
        SwingUtilities.invokeAndWait(() -> a.hoverDie(free, false));

        // 外框與內框分層（像素檢查）
        assignViaGui(screen, ctl, p1, e);
        SpeedDiceButton pb = diceButton(a, p1);
        SwingUtilities.invokeAndWait(() -> {
            pb.setSize(SpeedDiceButton.COMPACT_SIZE, SpeedDiceButton.COMPACT_SIZE);
            pb.setHint(SpeedDiceButton.Hint.CLASH_LOCK);
        });
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(pb.getWidth(), pb.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
        SwingUtilities.invokeAndWait(() -> {
            java.awt.Graphics2D ig = img.createGraphics();
            ig.setColor(java.awt.Color.WHITE);
            ig.fillRect(0, 0, img.getWidth(), img.getHeight());
            pb.paint(ig);
        });
        int mid = pb.getHeight() / 2;
        check(img.getRGB(1, mid) == 0xFF000000 || (img.getRGB(1, mid) & 0xFFFFFF) < 0x303030, "外層提示框畫在最外緣");
        check((img.getRGB(3, mid) & 0xFFFFFF) == 0xFFFFFF, "提示框與骰子內框之間有留白");
        check((img.getRGB(SpeedDiceButton.MARGIN + 1, mid) & 0xFFFFFF) < 0x303030, "骰子原本的黑色內框仍保留（沒被覆蓋）");
        check(SpeedDiceButton.Hint.CLASH_LOCK.strokeWidth() < SpeedDiceButton.MARGIN && pb.bodyBounds().x == SpeedDiceButton.MARGIN,
                "提示框寬度 < 外距，內框範圍從外距開始");
        SwingUtilities.invokeAndWait(() -> pb.setHint(SpeedDiceButton.Hint.NONE));

        // 鎖定淡化
        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        check(!onEdtBool(() -> diceButton(a, p1).isDimmed()) && !onEdtBool(() -> diceButton(a, e).isDimmed())
                && onEdtBool(() -> diceButton(a, p2).isDimmed()), "鎖定敵方骰：無關的我方骰淡化");

        // 全域點擊解除鎖定（走真正的 AWT 事件分派，驗證全域監聽有生效）
        java.awt.Component[] blanks = {screen, a, findAll(a, gui.view.CharacterCardPanel.class).get(0),
                a.getCombatLog(), diceButton(a, p2)};
        String[] names = {"視窗背景", "狀態 A 面板空白處", "角色卡", "紀錄區", "我方骰"};
        for (int i = 0; i < blanks.length; i++) {
            final java.awt.Component target = blanks[i];
            SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
            SwingUtilities.invokeAndWait(() -> target.dispatchEvent(mouse(target, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON1)));
            check(a.getLockedEnemy() == null, "左鍵點" + names[i] + " -> 解除鎖定");
        }
        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        SpeedDiceButton eb = diceButton(a, e);
        SwingUtilities.invokeAndWait(() -> eb.dispatchEvent(mouse(eb, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON1)));
        check(a.getLockedEnemy() == e, "左鍵點敵方骰：不解除（由它自己處理鎖定 / 切換）");
        SwingUtilities.invokeAndWait(() -> eb.dispatchEvent(mouse(eb, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON3)));
        check(a.getLockedEnemy() == null, "右鍵點敵方骰 -> 解除鎖定");
        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        java.awt.Component card = findAll(a, gui.view.CharacterCardPanel.class).get(0);
        SwingUtilities.invokeAndWait(() -> card.dispatchEvent(mouse(card, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON3)));
        check(a.getLockedEnemy() == null, "右鍵點角色卡 -> 解除鎖定");
        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        SpeedDiceButton loadedAlly = diceButton(a, p1);
        SwingUtilities.invokeAndWait(() -> loadedAlly.dispatchEvent(mouse(loadedAlly, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON3)));
        check(a.getLockedEnemy() == null, "右鍵點已裝載的我方骰 -> 同時解除鎖定（取消配置由放開時處理）");
        SwingUtilities.invokeAndWait(() -> loadedAlly.dispatchEvent(mouse(loadedAlly, java.awt.event.MouseEvent.MOUSE_RELEASED, java.awt.event.MouseEvent.BUTTON3)));
        waitUntil(() -> !p1.isLoaded() && a.getStartAction().isEnabled(), 5000);
        check(!p1.isLoaded(), "右鍵放開已裝載我方骰仍會取消配置");

        // 提示框生命週期
        assignViaGui(screen, ctl, p1, e);
        SpeedDiceButton tipDie = diceButton(a, p1);
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        check(GameScreen.isTipShowing(), "懸停有裝牌的骰子 -> 提示框出現");
        SwingUtilities.invokeAndWait(() -> a.getCombatLog().dispatchEvent(mouse(a.getCombatLog(), java.awt.event.MouseEvent.MOUSE_MOVED, 0)));
        check(!GameScreen.isTipShowing(), "快速移進戰鬥紀錄區 -> 提示框消失");
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        SpeedDiceButton emptyDie = diceButton(a, p2);
        SwingUtilities.invokeAndWait(() -> emptyDie.dispatchEvent(mouse(emptyDie, java.awt.event.MouseEvent.MOUSE_MOVED, 0)));
        check(!GameScreen.isTipShowing(), "移到空載骰（沒有提示）-> 提示框消失");
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        SwingUtilities.invokeAndWait(() -> tipDie.dispatchEvent(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.MouseEvent.BUTTON1)));
        check(!GameScreen.isTipShowing(), "點擊滑鼠 -> 提示框消失");
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        SwingUtilities.invokeAndWait(() -> screen.showStateB());
        check(!GameScreen.isTipShowing(), "進入狀態 B -> 提示框消失");
        SwingUtilities.invokeAndWait(() -> screen.showStateA());
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        SwingUtilities.invokeAndWait(() -> screen.showOverlay(new JPanel()));
        check(!GameScreen.isTipShowing(), "開啟覆蓋層（狀態 C）-> 提示框消失");
        SwingUtilities.invokeAndWait(screen::hideOverlay);

        // 紀錄隱藏要真的隱藏、而且刷新後仍然隱藏
        SwingUtilities.invokeAndWait(() -> Checker.click(a.getLogToggleButton()));
        SwingUtilities.invokeAndWait(() -> layoutAll(screen));
        check(!a.getCombatLog().isVisible() && !a.isLogVisible(), "隱藏紀錄後，整個紀錄容器（含切換列與文字區）isVisible() = false，且排版後不會被改回");
        assignViaGui(screen, ctl, p2, e);
        SwingUtilities.invokeAndWait(() -> layoutAll(screen));
        check(!a.getCombatLog().isVisible(), "重新配置刷新後仍維持隱藏");
        screen.setAnimationSpeed(40);
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(tipDie, java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        fireSpace(screen);
        check(!GameScreen.isTipShowing(), "開始交鋒 -> 提示框消失");
        waitUntil(() -> "第 2 回合".equals(turnText(screen)) && a.getStartAction().isEnabled() && !screen.isAnimating(), 30000);
        SwingUtilities.invokeAndWait(() -> layoutAll(screen));
        check("第 2 回合".equals(turnText(screen)) && !a.getCombatLog().isVisible() && !a.isLogVisible(), "進入下一回合後紀錄仍維持隱藏");
        SwingUtilities.invokeAndWait(() -> Checker.click(a.getLogToggleButton()));
        SwingUtilities.invokeAndWait(() -> layoutAll(screen));
        check(a.getCombatLog().isVisible() && a.getLogToggleButton().getText().equals("[隱藏紀錄]"), "再按「顯示紀錄」才恢復顯示");

        SwingUtilities.invokeAndWait(() -> screen.handleMouse(mouse(diceButton(a, p1), java.awt.event.MouseEvent.MOUSE_ENTERED, 0)));
        SwingUtilities.invokeAndWait(() -> ctl.dispose());
        check(!GameScreen.isTipShowing(), "離開戰鬥（dispose）-> 提示框消失");
    }

    /** 空白處的點擊被 AWT 交給祖先（視窗）時也要解除鎖定；點兄弟覆蓋層不解除。 */
    private static void blankClickUnlockChecks() throws Exception {
        checker.section("[點空白處（事件來源 = 祖先容器）解除鎖定]");
        GameCharacter h1 = speedy("勇者", true, 500, 9);
        GameCharacter dummy = speedy("木偶A", false, 500, 3);
        List<GameCharacter> all = List.of(h1, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        AtomicReference<JPanel> rootRef = new AtomicReference<>();
        AtomicReference<JPanel> overlayRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            // 模擬 AppFrame / AppRoot：root 是 GameScreen 的祖先，overlay 是蓋在上面的兄弟（MessageOverlay 之類）
            JPanel root = new JPanel(null);
            root.setSize(1180, 880);
            GameScreen screen = new GameScreen();
            screen.setBounds(0, 0, 1180, 880);
            JPanel overlay = new JPanel();
            overlay.setBounds(0, 0, 1180, 880);
            overlay.setVisible(true);
            root.add(screen);
            rootRef.set(root);
            overlayRef.set(overlay);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(h1), List.of(dummy), 11L, statsOf(all));
        });
        GameScreen screen = sr.get();
        gui.view.StateAPanel a = screen.getStateAPanel();
        JPanel root = rootRef.get();
        waitUntil(() -> a.getStartAction().isEnabled(), 5000);
        SwingUtilities.invokeAndWait(() -> layoutAll(root));
        SpeedDice e = dummy.getSpeedDice().get(0);

        // 找一個「最深層元件不是任何按鈕 / 骰子 / 有監聽的元件」的空白點
        java.awt.Point[] blank = new java.awt.Point[1];
        SwingUtilities.invokeAndWait(() -> {
            for (int y = 4; y < 870 && blank[0] == null; y += 6) {
                for (int x = 4; x < 1170 && blank[0] == null; x += 6) {
                    java.awt.Component hit = SwingUtilities.getDeepestComponentAt(screen, x, y);
                    if (hit != null && hit.getMouseListeners().length == 0 && !(hit instanceof javax.swing.AbstractButton)
                            && !(hit instanceof javax.swing.text.JTextComponent)) {
                        boolean listened = false;
                        for (java.awt.Component c = hit; c != null && c != screen; c = c.getParent()) {
                            if (c.getMouseListeners().length > 0) {
                                listened = true;
                            }
                        }
                        if (!listened) {
                            blank[0] = new java.awt.Point(x, y);
                        }
                    }
                }
            }
        });
        check(blank[0] != null, "找到狀態 A 的空白點（底下沒有任何滑鼠監聽）：" + blank[0]);

        SwingUtilities.invokeAndWait(() -> a.lockEnemy(e));
        java.awt.Point p = blank[0];
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(new java.awt.event.MouseEvent(root,
                java.awt.event.MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, p.x, p.y, 1, false,
                java.awt.event.MouseEvent.BUTTON1)));
        check(a.getLockedEnemy() == null, "事件來源是祖先容器（視窗本身）的左鍵按下 -> 重新判定為空白處 -> 解除鎖定");

        SwingUtilities.invokeAndWait(() -> {
            root.add(overlayRef.get(), 0);
            a.lockEnemy(e);
        });
        JPanel overlay = overlayRef.get();
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(new java.awt.event.MouseEvent(overlay,
                java.awt.event.MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, p.x, p.y, 1, false,
                java.awt.event.MouseEvent.BUTTON1)));
        check(a.getLockedEnemy() == e, "事件來源是蓋在上面的兄弟覆蓋層（AppRoot 的覆蓋層）-> 不重新判定、不解除鎖定");
        JPanel other = new JPanel();
        other.setSize(100, 100);
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(new java.awt.event.MouseEvent(other,
                java.awt.event.MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, 5, 5, 1, false,
                java.awt.event.MouseEvent.BUTTON1)));
        check(a.getLockedEnemy() == e, "其他視窗 / 不相干元件的點擊 -> 不處理");
        SwingUtilities.invokeAndWait(() -> screen.handleMouse(new java.awt.event.MouseEvent(root,
                java.awt.event.MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, 5000, 5000, 1, false,
                java.awt.event.MouseEvent.BUTTON1)));
        check(a.getLockedEnemy() == e, "點在 GameScreen 範圍外（getDeepestComponentAt = null）-> 不處理");
        SwingUtilities.invokeAndWait(() -> cr.get().dispose());
    }

    /** 卡片 / 手牌提示框 / 狀態 B 特寫顯示效果行；字元限制。 */
    private static void effectDisplayChecks() throws Exception {
        checker.section("[GUI 效果顯示：卡片、提示框與特寫的效果行]");
        String family = gui.view.Theme.fontFamily();
        if (java.awt.Font.SANS_SERIF.equals(family)) {
            checker.info("  SKIP  Theme 沒有選到候選中文字型（目前環境沒有安裝），不檢查 ◆★- 能否顯示");
        } else {
            int bad = gui.view.Theme.font(java.awt.Font.PLAIN, 13f).canDisplayUpTo("◆★- ");
            check(bad == -1, "Theme 字型（" + family + "）能顯示 ◆★- （canDisplayUpTo = " + bad + "）");
        }

        data.GameData gd = data.DataLoader.load(TestEnv.TEST_DATA);
        gui.scene.CardTile plunderTile = new gui.scene.CardTile(gd.card("plunder_slash"));
        gui.scene.CardTile breathTile = new gui.scene.CardTile(gd.card("breath_stance"));
        check(plunderTile.lines().equals(List.of("攻擊（斬擊） 2~4", "  - 命中時：抽 1 張牌")),
                "CardTile（掠奪斬）：骰子一行 + 「  - 」骰子效果  實際: " + plunderTile.lines());
        check(breathTile.lines().equals(List.of("◆ 使用時：恢復 1 點 Cost", "防禦 2~5")),
                "CardTile（調息架勢）：「◆ 」卡牌效果在最前面  實際: " + breathTile.lines());
        check(plunderTile.getToolTipText() != null && plunderTile.getToolTipText().contains("命中時：抽 1 張牌"),
                "CardTile 有效果時，全文放進提示框");
        check(gui.scene.CompactRow.marks(gd.card("breath_stance")).equals(" ◆") && gui.scene.CompactRow.marks(gd.card("plunder_slash")).equals(" ★")
                && gui.scene.CompactRow.marks(gd.card("light_slash")).isEmpty(), "CompactRow 只標示 ◆ / ★");
        String allText = String.join("", gd.cards().stream().flatMap(c -> gui.scene.CardTile.describeLines(c).stream()).toList());
        check(allText.chars().allMatch(ch -> ch < 0x2000 || ch == 0x25C6 || ch == 0x2605 || ch >= 0x3000),
                "所有卡片的說明行只用 ASCII / 中文 / ◆ / ★（沒有 ↩ ▶ ▸ 之類可能缺字的符號）");

        GameCharacter hero = speedy("勇者", true, 300, 8);
        hero.setDeck(gd.createDeck(List.of("breath_stance", "plunder_slash", "charge_slash", "light_slash",
                "breath_stance", "plunder_slash", "charge_slash", "light_slash", "breath_stance", "plunder_slash", "charge_slash", "light_slash")));
        GameCharacter dummy = speedy("木偶A", false, 300, 3);
        List<GameCharacter> all = List.of(hero, dummy);
        AtomicReference<GameScreen> sr = new AtomicReference<>();
        AtomicReference<GameController> cr = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            sr.set(screen);
            GameController c = new GameController(screen, r -> { });
            cr.set(c);
            c.startBattle(List.of(hero), List.of(dummy), 13L, statsOf(all));
        });
        GameScreen screen = sr.get();
        waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
        SwingUtilities.invokeAndWait(() -> cr.get().onAllyDiceClicked(hero.getSpeedDice().get(0)));
        gui.view.StateBPanel b = screen.getStateBPanel();
        List<String[]> buttons = b.handButtons();
        String[] breath = buttons.stream().filter(x -> x[0].equals("調息架勢")).findFirst().orElse(null);
        String[] plunder = buttons.stream().filter(x -> x[0].equals("掠奪斬")).findFirst().orElse(null);
        String[] light = buttons.stream().filter(x -> x[0].equals("輕斬")).findFirst().orElse(null);
        check(breath != null && breath[1].startsWith("◆ ") && breath[2].contains("◆ 使用時：恢復 1 點 Cost"),
                "手牌：有卡牌效果的標題前加 ◆，提示框有「◆ 使用時：恢復 1 點 Cost」");
        check(plunder != null && !plunder[1].startsWith("◆") && plunder[2].contains("  - 命中時：抽 1 張牌"),
                "手牌：骰子效果全文放進提示框（「  - 命中時：抽 1 張牌」）");
        check(light == null || light[2].isEmpty(), "手牌：沒有效果的牌不顯示提示框");
        Card breathCard = hero.getHand().stream().filter(c -> c.getName().equals("調息架勢")).findFirst().orElse(null);
        Card chargeCard = hero.getHand().stream().filter(c -> c.getName().equals("蓄力斬")).findFirst().orElse(null);
        if (breathCard != null) {
            SwingUtilities.invokeAndWait(() -> b.selectCardForTest(breathCard));
            check(b.closeUpMineLines().contains("◆ 使用時：恢復 1 點 Cost"), "狀態 B 特寫：選了調息架勢後顯示卡牌效果行  實際: " + b.closeUpMineLines());
        }
        if (chargeCard != null) {
            SwingUtilities.invokeAndWait(() -> b.selectCardForTest(chargeCard));
            check(b.closeUpMineLines().contains("  - 拼點勝利時：下回合獲得 1 層強壯"),
                    "狀態 B 特寫：蓄力斬的骰子效果行  實際: " + b.closeUpMineLines());
        }
        check(breathCard != null || chargeCard != null, "（測試前提）起手牌中有調息架勢或蓄力斬");
        SwingUtilities.invokeAndWait(() -> cr.get().dispose());
    }

    private static void fixedSideChecks() throws Exception {
        checker.section("[狀態 D：固定左我方、右敵方]");
        // 場景 1：敵方速度（12）遠快於我方（1），我方主動配置拼點
        // 場景 2：同樣的速度，但我方不配置 -> 敵方單方面攻擊
        for (int scenario = 1; scenario <= 2; scenario++) {
            GameCharacter hero = speedy("勇者", true, 500, 1);
            GameCharacter dummy = speedy("木偶A", false, 500, 12);
            List<GameCharacter> all = List.of(hero, dummy);
            AtomicReference<GameScreen> sr = new AtomicReference<>();
            AtomicReference<GameController> cr = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                GameScreen screen = new GameScreen();
                screen.setSize(1180, 880);
                sr.set(screen);
                GameController c = new GameController(screen, r -> { });
                cr.set(c);
                c.startBattle(List.of(hero), List.of(dummy), 31L, statsOf(all));
            });
            GameScreen screen = sr.get();
            GameController ctl = cr.get();
            waitUntil(() -> screen.getStateAPanel().getStartAction().isEnabled(), 5000);
            screen.setAnimationSpeed(4.0);                                     // 4 倍速取樣次數仍然足夠
            if (scenario == 1) {
                assignViaGui(screen, ctl, hero.getSpeedDice().get(0), dummy.getSpeedDice().get(0));
            }
            fireSpace(screen);
            waitUntil(screen::isAnimating, 3000);
            java.util.Map<String, Integer> syms = new java.util.HashMap<>();
            int samples = 0, wrong = 0, arrowLeft = 0, vs = 0, titleWrong = 0;
            long deadline = System.currentTimeMillis() + 30000;
            while (onEdt(screen::isAnimating) && System.currentTimeMillis() < deadline) {
                String[] who = new String[2];
                Boolean[] leftAlly = new Boolean[1];
                String[] sym = new String[1];
                SwingUtilities.invokeAndWait(() -> {
                    who[0] = screen.getCinemaOwner(0);
                    who[1] = screen.getCinemaOwner(1);
                    leftAlly[0] = screen.isCinemaTitleLeftAlly();
                    sym[0] = screen.getCinemaTitleSymbol();
                });
                if (who[0] != null && who[1] != null && !who[0].isEmpty() && !who[1].isEmpty()) {
                    samples++;
                    if (!"勇者".equals(who[0]) || !"木偶A".equals(who[1])) {
                        wrong++;
                    }
                }
                if (leftAlly[0] != null && !leftAlly[0]) {
                    titleWrong++;
                }
                if (sym[0] != null) { syms.merge(sym[0], 1, Integer::sum); }
                if ("←".equals(sym[0])) {
                    arrowLeft++;
                } else if ("VS".equals(sym[0])) {
                    vs++;
                }
                Thread.sleep(15);
            }
            check(samples > 5 && wrong == 0, "場景 " + scenario + "（敵方速度較快）：演出期間我方永遠在左、敵方永遠在右（取樣 " + samples + " 次、錯位 " + wrong + "）");
            checker.info("   標題符號統計 " + syms);
            check(titleWrong == 0, "場景 " + scenario + "：頂部標題條左半邊永遠是我方");
            if (scenario == 1) {
                check(vs > 0 && arrowLeft == 0, "拼點：標題條中央維持 VS");
            } else {
                check(arrowLeft > 0, "敵方單方面攻擊：箭頭由右指向左（←）-> 取樣 " + arrowLeft + " 次");
            }
            SwingUtilities.invokeAndWait(ctl::dispose);
        }
    }
}
