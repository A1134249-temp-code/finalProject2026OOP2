package gui.controller;

import battle.BattleContext;
import battle.BattleLogger;
import battle.BattleResult;
import data.BattleSetup;
import entity.Card;
import entity.CharacterStats;
import entity.GameCharacter;
import entity.SpeedDice;
import gui.view.CharacterDetailData;
import gui.view.ClashCinemaPanel;
import gui.view.ClashScript;
import gui.view.DetailOverlay;
import gui.view.GameScreen;
import gui.view.StateAPanel;
import gui.view.StateBPanel;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Controller：連接 View 與 Model，並負責狀態 A / B / C 的切換。
 *
 *  - 戰鬥跑在背景執行緒；輪到玩家時，由 GuiCommandSource 通知這裡更新畫面。
 *  - View 的操作事件（點骰子、選牌、右鍵…）在這裡翻譯成 Model 看得懂的「指令字串」，
 *    透過 GuiCommandSource 送進去。GUI 從頭到尾不直接修改 Model。
 *  - 所有 View 的呼叫都發生在 EDT；Model 只有在「等待玩家輸入」的期間才會被 EDT 讀取。
 */
public class GameController implements StateAPanel.Listener, StateBPanel.Listener {

    /** 目前畫面狀態。C 是浮在 A 上面的覆蓋層。 */
    private enum UiState { A, B, C }

    /** 給新手教學的事件（都在 EDT 發出）：玩家做了什麼、戰鬥進行到哪。 */
    public enum GuideEvent {
        /** 輪到玩家配置（每回合開始、以及每次配置 / 取消後重新等待輸入）。 */
        SELECTION_READY,
        /** 點了我方骰子，進入卡牌配置畫面。 */
        STATE_B_OPENED,
        /** 在配置畫面選了一張牌。 */
        CARD_SELECTED,
        /** 選好目標，送出配置。 */
        ASSIGNED,
        /** 在配置畫面按右鍵取消、回到全局畫面。 */
        CANCELLED,
        /** 按下開始交鋒。 */
        CLASH_STARTED,
        /** 戰鬥結束。 */
        FINISHED
    }

    private Consumer<GuideEvent> guide = e -> { };

    private final GameScreen screen;
    private final StateAPanel stateA;
    private final StateBPanel stateB;
    private final Consumer<BattleResult> onBattleFinished;
    private final CombatLogRecorder recorder = new CombatLogRecorder(BattleLogger.CONSOLE);
    private final GuiCommandSource commandSource = new GuiCommandSource(this::onAwaitingInput);
    private battle.ReplayRecorder replayRecorder;
    private long seed;

    private BattleContext context;
    private Map<GameCharacter, CharacterStats> statsByCharacter = Map.of();
    private Map<GameCharacter, String> iconPaths = Map.of();
    private boolean awaitingInput;                  // 只在 EDT 讀寫
    private boolean clashPending;                   // 已送出 confirm，等 Model 結算完後要播交鋒動畫（只在 EDT 讀寫）
    private UiState uiState = UiState.A;
    private boolean disposed;                       // 只在 EDT 讀寫
    private Thread battleThread;
    private Runnable retreatHandler = () -> { };

    /**
     * @param onBattleFinished 戰鬥結束時在 EDT 呼叫（例如跳出結果視窗）
     */
    public GameController(GameScreen screen, Consumer<BattleResult> onBattleFinished) {
        this.screen = screen;
        this.stateA = screen.getStateAPanel();
        this.stateB = screen.getStateBPanel();
        this.onBattleFinished = onBattleFinished;
        stateA.setListener(this);
        stateB.setListener(this);
        stateA.setStartEnabled(false);              // 等第一次輪到玩家時才啟用
    }

    public void startBattle(List<GameCharacter> allies, List<GameCharacter> enemies, long seed) {
        startBattle(allies, enemies, seed, Map.of());
    }

    /**
     * 建立戰鬥並在背景執行緒啟動。必須在 EDT 呼叫。
     *
     * @param statsByCharacter 角色的基礎數值（GameCharacter 沒有公開速度範圍，狀態 C 需要由 GUI 端提供）
     */
    public void startBattle(List<GameCharacter> allies, List<GameCharacter> enemies, long seed,
                            Map<GameCharacter, CharacterStats> statsByCharacter) {
        startBattle(allies, enemies, seed, statsByCharacter, Map.of());
    }

    /** 以 DataLoader 組好的戰局開戰（角色、牌組、數值、圖示路徑都來自 JSON）。必須在 EDT 呼叫。 */
    public void startBattle(BattleSetup setup, long seed) {
        startBattle(setup.allies(), setup.enemies(), setup.laterWaves(), seed, setup.stats(), setup.iconPaths());
    }

    /** @param iconPaths 角色 -> 圖示路徑（相對於 resources/images/）；沒有的角色顯示線框佔位圖示 */
    public void startBattle(List<GameCharacter> allies, List<GameCharacter> enemies, long seed,
                            Map<GameCharacter, CharacterStats> statsByCharacter,
                            Map<GameCharacter, String> iconPaths) {
        startBattle(allies, enemies, List.of(), seed, statsByCharacter, iconPaths);
    }

    /** 多波次版本：enemies = 第 1 波，laterWaves = 之後各波。 */
    public void startBattle(List<GameCharacter> allies, List<GameCharacter> enemies, List<List<GameCharacter>> laterWaves,
                            long seed, Map<GameCharacter, CharacterStats> statsByCharacter,
                            Map<GameCharacter, String> iconPaths) {
        this.statsByCharacter = Map.copyOf(statsByCharacter);
        this.iconPaths = Map.copyOf(iconPaths);
        stateA.setIconPathProvider(c -> this.iconPaths.getOrDefault(c, ""));
        this.seed = seed;
        this.replayRecorder = new battle.ReplayRecorder(commandSource);     // 錄製每回合的最終配置（重播驗證用）
        this.context = new BattleContext(allies, enemies, laterWaves, recorder, new Random(seed), replayRecorder);
        BattleContext battle = context;

        Thread thread = new Thread(() -> {
            try {
                BattleResult result = battle.run();
                SwingUtilities.invokeLater(() -> finishBattle(result));
            } catch (GuiCommandSource.BattleAbortedException ignored) {
                // 戰鬥被丟棄（離開戰鬥 / 視窗關閉），安靜結束
            }
        }, "battle-thread");
        thread.setDaemon(true);                     // 視窗關閉後不會卡住 JVM
        battleThread = thread;
        thread.start();
    }

    /** 點擊「[撤退]」時要做的事（由外層決定：跳確認覆蓋層、確認後丟棄戰鬥並返回選關）。 */
    public void setRetreatHandler(Runnable handler) {
        this.retreatHandler = handler == null ? () -> { } : handler;
    }

    @Override
    public void onRetreatRequested() {
        // 只有狀態 A、Model 在等輸入（沒有動畫 / 結算鎖定）、沒有覆蓋層時才能撤退
        if (disposed || !awaitingInput || uiState != UiState.A || screen.hasOverlay()) {
            return;
        }
        retreatHandler.run();
    }

    /** 新手教學訂閱戰鬥事件；null = 取消訂閱。 */
    public void setGuideListener(Consumer<GuideEvent> listener) {
        this.guide = listener == null ? e -> { } : listener;
    }

    /** 通知教學；教學丟出例外時只記錄下來，不影響戰鬥流程。 */
    private void notifyGuide(GuideEvent e) {
        try {
            guide.accept(e);
        } catch (RuntimeException ex) {
            System.err.println("[新手教學] 處理事件 " + e + " 時發生錯誤：" + ex);
        }
    }

    /** 新手教學讀取盤面用：只有輪到玩家輸入時（Model 不會變動）才回傳戰鬥，其他時候回傳 null。 */
    public BattleContext contextWhileAwaiting() {
        return awaitingInput && !disposed ? context : null;
    }

    /** 這場戰鬥目前的回合數（戰鬥結束後即為總回合數）。 */
    /** 這場戰鬥的 seed（寫進重播紀錄）。 */
    public long getSeed() {
        return seed;
    }

    /** 這場戰鬥的重播（每回合的最終配置）。只在戰鬥結束後呼叫。 */
    public battle.Replay replay(String dataVersion, int rulesVersion) {
        return replayRecorder == null ? null : replayRecorder.toReplay(seed, dataVersion, rulesVersion);
    }

    public int getTurns() {
        return context == null ? 0 : context.getTurn();
    }

    /**
     * 乾淨地丟棄這場戰鬥（必須在 EDT 呼叫，可重複呼叫）：
     * 關閉指令來源、中斷背景執行緒、靜默中止動畫；之後所有回呼都會被忽略，
     * 所以不論戰鬥正在等輸入、正在播動畫或已經結束，都不會殘留舊戰鬥的執行緒或 Timer。
     */
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        awaitingInput = false;
        commandSource.close();
        if (battleThread != null) {
            battleThread.interrupt();
        }
        screen.dispose();
        stateA.setListener(null);
        stateB.setListener(null);
    }

    /** 檢查用：背景戰鬥執行緒是否還活著。 */
    public boolean isBattleThreadAlive() {
        return battleThread != null && battleThread.isAlive();
    }

    /** 檢查用：等背景執行緒結束（最多 timeoutMs 毫秒），回傳是否已結束。 */
    public boolean awaitBattleThreadEnd(long timeoutMs) {
        Thread t = battleThread;
        if (t == null) {
            return true;
        }
        try {
            t.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return !t.isAlive();
    }

    // ------------------------------------------------------------------
    // Model -> View
    // ------------------------------------------------------------------
    /** 戰鬥執行緒正在等待玩家輸入（EDT 上執行）。 */
    private void onAwaitingInput(BattleContext ctx) {
        if (disposed) {
            return;
        }
        if (clashPending) {
            // Model 已經結算完這回合並進入下一回合的配置階段。先把剛才的交鋒演出來，演完才刷新畫面、解除鎖定。
            clashPending = false;
            playClash(() -> resumeSelection(ctx));
        } else {
            resumeSelection(ctx);
        }
    }

    /** 進入（或回到）玩家的配置階段：刷新畫面、顯示戰鬥紀錄、解除鎖定。 */
    private void resumeSelection(BattleContext ctx) {
        refreshStateA(ctx);
        stateA.showCombatLogView();
        awaitingInput = true;
        stateA.setStartEnabled(uiState == UiState.A);
        notifyGuide(GuideEvent.SELECTION_READY);
    }

    /**
     * 狀態 D 交鋒演出：從剛結算完的戰鬥紀錄解析出分鏡腳本，用 Timer 逐步演出，演完切回狀態 A。
     * 演出用的資料都是按下開始交鋒時拍好的快照，所以不會讀到 Model 的新狀態。
     */
    private void playClash(Runnable afterAnimation) {
        if (disposed) {
            return;
        }
        ClashScript script = ClashLogParser.parse(recorder.latest().lines());
        screen.playClash(script, afterAnimation);
    }

    private void refreshStateA(BattleContext ctx) {
        stateA.updateUI(ctx);
        Set<String> allyNames = ctx.getAllies().stream().map(GameCharacter::getName).collect(Collectors.toSet());
        List<gui.view.CombatLogPanel.Entry> entries = new java.util.ArrayList<>();
        for (CombatLogRecorder.Snapshot snap : recorder.history()) {
            entries.add(new gui.view.CombatLogPanel.Entry(snap.turn(), snap.lines()));
        }
        stateA.setCombatLog(entries, allyNames::contains);
    }

    private void finishBattle(BattleResult result) {
        if (disposed) {
            return;
        }
        awaitingInput = false;
        if (uiState == UiState.C) {
            closeDetail();
        }
        screen.showStateA();
        uiState = UiState.A;
        stateA.setStartEnabled(false);

        Runnable showResult = () -> {
            if (disposed) {
                return;
            }
            refreshStateA(context);                 // 戰鬥已結束，Model 不會再變動，可以安全顯示最終狀態
            stateA.showCombatLogView();
            notifyGuide(GuideEvent.FINISHED);
            onBattleFinished.accept(result);
        };
        if (clashPending) {                         // 最後一回合的交鋒也要演完才顯示結果
            clashPending = false;
            playClash(showResult);
        } else {
            showResult.run();
        }
    }

    // ------------------------------------------------------------------
    // 狀態 A 的事件
    // ------------------------------------------------------------------
    @Override
    public void onStartClash() {
        // 只有「狀態 A、且 Model 正在等輸入」才能開始交鋒（也擋掉 C 覆蓋層開著時按空白鍵）
        if (!awaitingInput || uiState != UiState.A) {
            return;
        }
        awaitingInput = false;
        stateA.setStartEnabled(false);              // 鎖定互動：動畫與結算期間不接受任何操作
        stateA.showClashPlan(context);              // 把「結算前」的預期交鋒拍成快照（時間軸列會當作狀態 D 的標題）
        screen.prepareCinema(ClashCinemaPanel.snapshot(context, c -> iconPaths.getOrDefault(c, "")));   // 卡牌資訊、血量也在 Model 變動前拍好快照
        clashPending = true;
        notifyGuide(GuideEvent.CLASH_STARTED);
        commandSource.post("confirm");
    }

    /** 左鍵點擊我方速度骰子 -> 切換到狀態 B。 */
    @Override
    public void onAllyDiceClicked(SpeedDice die) {
        if (!awaitingInput || uiState != UiState.A || !die.getOwner().isAlive()) {
            return;
        }
        stateB.open(context, die);
        screen.showStateB();
        uiState = UiState.B;
        notifyGuide(GuideEvent.STATE_B_OPENED);
    }

    /** 右鍵點擊「已裝載」的我方速度骰子 -> 送出 cancel 指令讓它恢復空載（Model 本來就支援，GUI 只是送指令）。 */
    @Override
    public void onAllyDiceRightClicked(SpeedDice die) {
        if (!awaitingInput || uiState != UiState.A || !die.isLoaded()) {
            return;
        }
        awaitingInput = false;                      // 等 Model 處理完、重新輪到玩家時才會刷新畫面並解除鎖定
        stateA.setStartEnabled(false);
        commandSource.post("cancel " + ref(die));   // 例如：cancel 勇者.P2
    }

    @Override
    public void onEnemyDiceClicked(SpeedDice die) {
        // 狀態 A 中點擊敵方骰子沒有動作（敵方骰子只在狀態 B 當作目標）
    }

    /** 鎖定敵方骰時按 Tab：對下一顆候選骰重新送出 set（同卡同目標），讓它成為最後操作者而取得拼點。 */
    @Override
    public void onClashPriorityRequested(SpeedDice mine, SpeedDice enemy) {
        if (!awaitingInput || uiState != UiState.A || !mine.isLoaded()) {
            return;
        }
        int handNumber = mine.getOwner().getHand().indexOf(mine.getEquippedCard()) + 1;
        if (handNumber < 1) {
            return;
        }
        awaitingInput = false;
        stateA.setStartEnabled(false);
        commandSource.post("set " + ref(mine) + " " + handNumber + " " + ref(enemy));
    }

    /** 點擊角色（圖示 / 血條 / 容器本體）-> 狀態 C 角色詳情。 */
    @Override
    public void onCharacterClicked(GameCharacter character) {
        if (!awaitingInput || uiState != UiState.A) {
            return;                                 // 結算中 Model 正在變動，不能讀取
        }
        CharacterStats stats = statsByCharacter.get(character);
        CharacterDetailData data = CharacterDetailData.from(character, context.isAlly(character),
                stats == null ? -1 : stats.speedMin(), stats == null ? -1 : stats.speedMax());
        screen.showOverlay(new DetailOverlay(data, this::closeDetail));
        uiState = UiState.C;
    }

    private void closeDetail() {
        screen.hideOverlay();
        if (uiState == UiState.C) {
            uiState = UiState.A;
        }
    }

    // ------------------------------------------------------------------
    // 狀態 B 的事件
    // ------------------------------------------------------------------
    /** 選好「我方骰子 + 手牌 + 敵方目標」-> 組成 set 指令送進 Model，並退回狀態 A。 */
    @Override
    public void onAssignRequested(SpeedDice mine, Card card, SpeedDice target) {
        if (!awaitingInput || uiState != UiState.B) {
            return;
        }
        int handNumber = mine.getOwner().getHand().indexOf(card) + 1;       // 指令使用 1 起算的手牌編號
        if (handNumber < 1) {
            return;
        }
        String command = "set " + ref(mine) + " " + handNumber + " " + ref(target);

        awaitingInput = false;                      // 等 Model 處理完、下一次輪到玩家時才會重新啟用
        screen.showStateA();
        uiState = UiState.A;
        stateA.setStartEnabled(false);
        notifyGuide(GuideEvent.ASSIGNED);
        commandSource.post(command);                // 例如：set 勇者.P2 1 木偶A.E1
    }

    @Override
    public void onCardSelected(Card card) {
        if (uiState == UiState.B && card != null) {
            notifyGuide(GuideEvent.CARD_SELECTED);
        }
    }

    /** 右鍵取消 -> 不送出任何指令，直接退回狀態 A。 */
    @Override
    public void onCancelRequested() {
        if (uiState != UiState.B) {
            return;
        }
        screen.showStateA();
        uiState = UiState.A;
        notifyGuide(GuideEvent.CANCELLED);
    }

    /** 指令中的骰子寫法：「角色名.骰子編號」（與 Console 版相同，可唯一指出一顆骰子）。 */
    private String ref(SpeedDice die) {
        return die.getOwner().getName() + "." + die.getLabel();
    }
}
