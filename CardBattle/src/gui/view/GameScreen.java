package gui.view;

import entity.SpeedDice;

import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 整個遊戲畫面（視窗的內容）：JLayeredPane 根容器。
 *  - 底層 (DEFAULT_LAYER)：CardLayout，切換「狀態 A 全局觀測 / 狀態 B 卡牌配置」。
 *  - 上層 (MODAL_LAYER)：覆蓋面板，用於「狀態 C 角色詳情」。
 * 不繼承 JFrame，所以也能在沒有視窗的環境下建立與測試。
 */
public class GameScreen extends RootLayeredPane {

    public static final String STATE_A = "STATE_A";
    public static final String STATE_B = "STATE_B";
    public static final String STATE_D = "STATE_D";

    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardHost = new JPanel(cardLayout);
    private final StateAPanel stateA = new StateAPanel();
    private final StateBPanel stateB = new StateBPanel();
    private final ClashCinemaPanel cinema = new ClashCinemaPanel();

    private final AnimationLayer animationLayer = new AnimationLayer();

    private String visibleState = STATE_A;
    private JComponent overlay;
    private CinemaAnimator animator;
    private ClashCinemaPanel.Snapshot cinemaSnapshot = ClashCinemaPanel.Snapshot.EMPTY;
    private double animationSpeed = 1.0;
    private java.util.function.BooleanSupplier inputBlocker = () -> false;
    private final PlaybackSettings playback;
    private final java.awt.KeyEventDispatcher spaceDispatcher = this::dispatchKey;
    private final java.awt.event.AWTEventListener mouseWatcher = this::watchMouse;

    public GameScreen() {
        this(new PlaybackSettings());
    }

    /** playback：演出設定（自動 / 手動、倍速），可由外面傳入讓連續多場戰鬥共用同一份。 */
    public GameScreen(PlaybackSettings playback) {
        this.playback = playback;
        WireframeToolTip.installDefaults();
        setFocusable(true);
        enableInputMethods(false);
        stateA.setPlayback(playback);
        cinema.setPlayback(playback);
        // 手動模式：在演出畫面按左鍵 = 繼續下一步
        cinema.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    stepAnimation();
                }
            }
        });
        // 空白鍵：全域攔截（不依賴焦點在哪個元件），離開戰鬥畫面時在 dispose() 移除
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(spaceDispatcher);
        setFocusTraversalKeysEnabled(false);
        // 在空白處按下滑鼠 = 解除鎖定檢視
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(mouseWatcher,
                java.awt.AWTEvent.MOUSE_EVENT_MASK | java.awt.AWTEvent.MOUSE_MOTION_EVENT_MASK);
        cardHost.setBackground(Theme.BG);
        cardHost.add(stateA, STATE_A);
        cardHost.add(stateB, STATE_B);
        cardHost.add(cinema, STATE_D);
        add(cardHost, JLayeredPane.DEFAULT_LAYER);
        add(animationLayer, JLayeredPane.PALETTE_LAYER);       // 在主畫面之上、詳情覆蓋層（MODAL）之下
    }

    /**
     * 按下「開始交鋒」的瞬間呼叫（Model 正在等待輸入、不會變動）：把狀態 D 需要的資料拍成快照。
     * 必須在 {@link StateAPanel#showClashPlan} 之後呼叫（標題列取自那條時間軸）。
     */
    public void prepareCinema(ClashCinemaPanel.Snapshot snapshot) {
        this.cinemaSnapshot = snapshot;
    }

    /**
     * 狀態 D：切到交鋒演出畫面，依分鏡腳本逐組播放；全部播完後切回狀態 A，再呼叫 onFinished。
     * 必須在 EDT 呼叫。
     */
    public void playClash(ClashScript script, Runnable onFinished) {
        if (animator != null) {
            animator.cancel();
        }
        cinema.prepare(cinemaSnapshot);
        showStateD();
        CinemaAnimator running = createAnimator();
        animator = running;
        cinema.setWaitingHint(false);
        running.start(script, () -> animationSpeed * playback.getSpeed(), playback::isManual,
                cinema::setWaitingHint, () -> {
            animator = null;
            cinema.setWaitingHint(false);
            showStateA();                       // 演完回到狀態 A，下一步由 Controller 刷新並解除鎖定
            onFinished.run();
        });
    }

    /** 丟棄這個戰鬥畫面：靜默中止進行中的動畫與 Timer，且不觸發任何回呼。 */
    public void dispose() {
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(spaceDispatcher);
        java.awt.Toolkit.getDefaultToolkit().removeAWTEventListener(mouseWatcher);
        hoveredDie = null;
        WireframeToolTip.hideAll();
        if (animator != null) {
            CinemaAnimator running = animator;
            animator = null;
            running.abort();
        }
    }

    public boolean isAnimating() {
        return animator != null && animator.isRunning();
    }

    /** 動畫速度倍率（1.0 = 正常；檢查程式可調大以縮短等待）。 */
    public void setAnimationSpeed(double speed) {
        this.animationSpeed = speed;
    }

    /** 套件可見：檢查用，可手動推進時間的動畫引擎。 */
    CinemaAnimator createAnimator() {
        return new CinemaAnimator(cinema, stateA.getPlanTimeline(), animationLayer);
    }

    ClashCinemaPanel getCinemaPanel() {
        return cinema;
    }

    AnimationLayer getAnimationLayer() {
        return animationLayer;
    }

    public StateAPanel getStateAPanel() {
        return stateA;
    }

    public StateBPanel getStateBPanel() {
        return stateB;
    }

    public void showStateA() {
        visibleState = STATE_A;
        cardLayout.show(cardHost, STATE_A);
        restoreFocus();
    }

    /** 外部（AppRoot）的額外攔截條件，例如有全域覆蓋面板開著、目前不是戰鬥場景。 */
    public void setInputBlocker(java.util.function.BooleanSupplier blocker) {
        this.inputBlocker = blocker == null ? () -> false : blocker;
    }

    public PlaybackSettings getPlayback() {
        return playback;
    }

    /** 手動模式：演出正在等待玩家時放行下一步。回傳是否真的有推進。 */
    public boolean stepAnimation() {
        return animator != null && animator.step();
    }

    /** 檢查用：演出是否正停在手動模式的關鍵節點。 */
    public boolean isWaitingForStep() {
        return animator != null && animator.isWaiting();
    }

    public String getWaitingHint() {
        return cinema.getHintText();
    }

    /**
     * 空白鍵處理（由全域 KeyEventDispatcher 呼叫，也開放給檢查程式直接測試）。回傳 true = 事件已消費。
     * 只在這些條件都成立時處理：KEY_PRESSED 的 Space（沒有修飾鍵）、戰鬥場景、沒有任何覆蓋層、焦點不在文字元件。
     *  - 狀態 A 且未鎖定：開始交鋒；狀態 A 已鎖定：只吃掉事件（避免誤觸其他按鈕）。
     *  - 狀態 D 且手動模式等待中：演出下一步。
     */
    public boolean handleSpaceKey(java.awt.event.KeyEvent e) {
        return handleKey(e, java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner());
    }

    /** Space / Tab / Esc 的統一入口（全域 dispatcher 與檢查程式共用）。 */
    public boolean handleKey(java.awt.event.KeyEvent e, java.awt.Component focus) {
        if (e.getKeyCode() == java.awt.event.KeyEvent.VK_TAB) {
            return handleTabKey(e, focus);
        }
        if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) {
            return handleEscapeKey(e, focus);
        }
        return handleSpaceKey(e, focus);
    }

    private boolean keyActive(java.awt.event.KeyEvent e, java.awt.Component focus, int code) {
        if (e.getID() != java.awt.event.KeyEvent.KEY_PRESSED || e.getKeyCode() != code
                || hasOverlay() || inputBlocker.getAsBoolean()) {
            return false;
        }
        return !(focus instanceof javax.swing.text.JTextComponent tc && tc.isEditable());
    }

    /** Tab：戰鬥畫面內一律吃掉（焦點不離開）；狀態 A 鎖定敵方骰時，循環切換拼點骰（Shift+Tab 反向）。 */
    public boolean handleTabKey(java.awt.event.KeyEvent e, java.awt.Component focus) {
        if (!keyActive(e, focus, java.awt.event.KeyEvent.VK_TAB) || (e.getModifiersEx() & ~java.awt.event.InputEvent.SHIFT_DOWN_MASK) != 0) {
            return false;
        }
        if (STATE_A.equals(visibleState) && !isAnimating()) {
            stateA.cycleLockedClash(!e.isShiftDown());
        }
        return true;
    }

    /** Esc：有鎖定檢視時解除（並吃掉事件），否則不處理。 */
    public boolean handleEscapeKey(java.awt.event.KeyEvent e, java.awt.Component focus) {
        if (!keyActive(e, focus, java.awt.event.KeyEvent.VK_ESCAPE) || e.getModifiersEx() != 0) {
            return false;
        }
        return STATE_A.equals(visibleState) && stateA.clearLock();
    }

    /** 檢查用：懸停提示框是否可能正在顯示（無螢幕環境無法真的跳出視窗，所以用狀態旗標追蹤）。 */
    public static boolean isTipShowing() {
        return WireframeToolTip.isArmed();
    }

    private SpeedDiceButton hoveredDie;          // 目前滑鼠所在的速度骰（提示框只屬於它）

    /**
     * 全域滑鼠監聽（戰鬥畫面存活期間）：
     *  1. 速度骰懸停提示框的生命週期：滑鼠不在「被懸停的那顆骰子」上（移到紀錄區、背景、空載骰、提示框自己…）、或按下滑鼠，立刻收掉。
     *  2. 狀態 A 鎖定敵方骰時：左鍵點在「不是敵方速度骰」的任何位置、或右鍵點任何位置，都解除鎖定（不吃掉原本的點擊）。
     */
    private void watchMouse(java.awt.AWTEvent ev) {
        if (!(ev instanceof java.awt.event.MouseEvent me)) {
            return;
        }
        handleMouse(me);
    }

    /** 公開給檢查程式：直接餵入一個滑鼠事件。 */
    /**
     * 這裡的 isShowing()：GameScreen 到祖先 src 之間每一層都是可見的。
     * （src 收到了真正的滑鼠事件，代表它所在的視窗正在顯示；這樣寫在無螢幕的檢查環境也能判定。）
     */
    private boolean isShownWithin(java.awt.Component ancestor) {
        for (java.awt.Component c = this; c != null; c = c.getParent()) {
            if (!c.isVisible()) {
                return false;
            }
            if (c == ancestor) {
                return true;
            }
        }
        return false;
    }

    public void handleMouse(java.awt.event.MouseEvent me) {
        int id = me.getID();
        java.awt.Component src = me.getComponent();
        // 點在「沒有滑鼠監聽」的空白處時，AWT 把事件交給最近有監聽的祖先（通常是視窗本身），
        // src 不在 GameScreen 底下。只有 src 是 GameScreen 的「祖先」時，才依游標位置重新判定實際點到的元件；
        // src 是兄弟（例如 AppRoot 的覆蓋層）或其他視窗時一律不處理，避免誤解除鎖定。
        if (id == java.awt.event.MouseEvent.MOUSE_PRESSED && src != null && isShownWithin(src)
                && !javax.swing.SwingUtilities.isDescendingFrom(src, this)
                && javax.swing.SwingUtilities.isDescendingFrom(this, src)) {
            java.awt.Point p = javax.swing.SwingUtilities.convertPoint(src, me.getPoint(), this);
            java.awt.Component hit = javax.swing.SwingUtilities.getDeepestComponentAt(this, p.x, p.y);
            if (hit != null) {
                src = hit;
            }
        }
        if (id == java.awt.event.MouseEvent.MOUSE_PRESSED) {
            hoveredDie = null;
            WireframeToolTip.hideAll();                         // 點擊滑鼠：一律先收掉提示框
        } else if (id == java.awt.event.MouseEvent.MOUSE_MOVED || id == java.awt.event.MouseEvent.MOUSE_DRAGGED
                || id == java.awt.event.MouseEvent.MOUSE_ENTERED || id == java.awt.event.MouseEvent.MOUSE_EXITED) {
            SpeedDiceButton onDie = (src instanceof SpeedDiceButton b && id != java.awt.event.MouseEvent.MOUSE_EXITED
                    && b.getToolTipText() != null) ? b : null;
            if (onDie != hoveredDie) {
                hoveredDie = onDie;
                WireframeToolTip.hideAll();                     // 離開了被懸停的骰子（或換到別顆）
            }
            if (onDie != null) {
                WireframeToolTip.arm();
            }
        }
        if (id != java.awt.event.MouseEvent.MOUSE_PRESSED || stateA.getLockedEnemy() == null
                || !STATE_A.equals(visibleState) || hasOverlay() || src == null
                || !javax.swing.SwingUtilities.isDescendingFrom(src, this)) {
            return;
        }
        boolean right = javax.swing.SwingUtilities.isRightMouseButton(me);
        boolean left = javax.swing.SwingUtilities.isLeftMouseButton(me);
        boolean onEnemyDie = src instanceof SpeedDiceButton b && stateA.isEnemyDie(b.getDie());
        if (right || (left && !onEnemyDie)) {
            stateA.clearLock();
        }
    }

    /** focus：目前持有焦點的元件（開放給檢查程式模擬各種焦點狀況）。 */
    public boolean handleSpaceKey(java.awt.event.KeyEvent e, java.awt.Component focus) {
        if (e.getID() != java.awt.event.KeyEvent.KEY_PRESSED || e.getKeyCode() != java.awt.event.KeyEvent.VK_SPACE
                || e.getModifiersEx() != 0 || hasOverlay() || inputBlocker.getAsBoolean()) {
            return false;
        }
        if (focus instanceof javax.swing.text.JTextComponent tc && tc.isEditable()) {       // 只有真正可編輯的文字元件才放行（唯讀的戰鬥紀錄區不擋）
            return false;
        }
        if (STATE_A.equals(visibleState)) {
            if (!isAnimating() && stateA.getStartAction().isEnabled()) {
                stateA.getStartAction().actionPerformed(new java.awt.event.ActionEvent(this,
                        java.awt.event.ActionEvent.ACTION_PERFORMED, "space"));
            }
            return true;
        }
        if (STATE_D.equals(visibleState)) {
            stepAnimation();
            return true;
        }
        return false;
    }

    private boolean dispatchKey(java.awt.event.KeyEvent e) {
        java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(this);
        if (!isShowing() || window == null || !window.isVisible()) {
            return false;                       // 視窗不可見（例如不是目前的場景）時不處理
        }
        return handleKey(e, java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner());
    }

    /** 把鍵盤焦點拉回戰鬥畫面本身（切換狀態 / 關閉覆蓋層後呼叫）。 */
    public void restoreFocus() {
        disableInputMethods(this);
        requestFocusInWindow();
        javax.swing.SwingUtilities.invokeLater(this::requestFocusInWindow);     // 版面更新後再要一次，確保隱藏的元件沒有搶走
    }

    /** 戰鬥期間沒有任何編輯用元件：關閉輸入法，避免 Windows 中文輸入法（IME）攔截空白鍵。遞迴套用到整棵元件樹（卡片等會動態重建，所以每次還原焦點都再做一次）。 */
    public static void disableInputMethods(java.awt.Component c) {
        c.enableInputMethods(false);
        if (c instanceof java.awt.Container box) {
            for (java.awt.Component child : box.getComponents()) {
                disableInputMethods(child);
            }
        }
    }

    // ---- 檢查用：狀態 D 目前的左右陣營 ----
    /** side：0 = 左、1 = 右；回傳該側角色名稱（沒有時為 null）。 */
    public String getCinemaOwner(int side) { return cinema.ownerOf(side); }
    public String getCinemaTitleSymbol() { return cinema.titleSymbol(); }
    public Boolean isCinemaTitleLeftAlly() { return cinema.titleLeftAlly(); }

    public void showStateB() {
        visibleState = STATE_B;
        WireframeToolTip.hideAll();
        cardLayout.show(cardHost, STATE_B);
        restoreFocus();
    }

    public void showStateD() {
        visibleState = STATE_D;
        WireframeToolTip.hideAll();
        cardLayout.show(cardHost, STATE_D);
    }

    /** 目前底層顯示的是哪個狀態（STATE_A / STATE_B / STATE_D）。 */
    public String getVisibleState() {
        return visibleState;
    }

    // ---- 新手教學 ----
    /** 教學要框起來的區塊。 */
    public enum GuideTarget { HAND, ENEMY_INFO, START_BUTTON, COMBAT_LOG }

    private TutorialLayer guideLayer;

    /** 教學提示層：第一次呼叫時才加進畫面（一般戰鬥不會有這一層）。 */
    public TutorialLayer guideLayer() {
        if (guideLayer == null) {
            guideLayer = new TutorialLayer();
            add(guideLayer, Integer.valueOf(JLayeredPane.PALETTE_LAYER + 50));    // 動畫層之上、詳情覆蓋層之下
            revalidate();
        }
        return guideLayer;
    }

    /** 目前畫面上代表這些骰子的按鈕（狀態 A 的角色骰子、或狀態 B 敵方資訊裡的骰子）。 */
    public List<Component> diceButtons(Collection<SpeedDice> dice) {
        List<Component> out = new ArrayList<>();
        collectDice(visibleCard(), dice, out);
        return out;
    }

    private void collectDice(Container c, Collection<SpeedDice> dice, List<Component> out) {
        for (Component child : c.getComponents()) {
            if (child instanceof SpeedDiceButton b && dice.contains(b.getDie())) {
                out.add(b);
            } else if (child instanceof Container cc) {
                collectDice(cc, dice, out);
            }
        }
    }

    private Container visibleCard() {
        return switch (visibleState) {
            case STATE_B -> stateB;
            case STATE_D -> cinema;
            default -> stateA;
        };
    }

    /** 目前畫面上說明框盡量不要蓋住的區塊：狀態 A = 雙方角色；狀態 B = 懸停預覽與交鋒預覽。 */
    public List<Component> guideAvoid() {
        return switch (visibleState) {
            case STATE_B -> stateB.guideAvoidAreas();
            case STATE_D -> List.of();
            default -> stateA.characterCards();
        };
    }

    public Component guideTarget(GuideTarget target) {
        return switch (target) {
            case HAND -> stateB.handArea();
            case ENEMY_INFO -> stateB.enemyInfoArea();
            case COMBAT_LOG -> stateA.getCombatLog();
            case START_BUTTON -> findStartButton(stateA);
        };
    }

    private Component findStartButton(Container c) {
        for (Component child : c.getComponents()) {
            if (child instanceof javax.swing.AbstractButton b && b.getAction() == stateA.getStartAction()) {
                return b;
            }
            if (child instanceof Container cc) {
                Component hit = findStartButton(cc);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    // ---- 覆蓋層（狀態 C） ----
    public void showOverlay(JComponent newOverlay) {
        hideOverlay();
        WireframeToolTip.hideAll();
        overlay = newOverlay;
        add(overlay, JLayeredPane.MODAL_LAYER);
        revalidate();
        repaint();
    }

    public void hideOverlay() {
        if (overlay != null) {
            remove(overlay);
            overlay = null;
            revalidate();
            repaint();
            restoreFocus();
        }
    }

    public boolean hasOverlay() {
        return overlay != null;
    }
}
