package gui.view;

import javax.swing.Timer;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

/**
 * 狀態 D 的分鏡動畫引擎（javax.swing.Timer 在 EDT 上驅動）。
 *
 * 做法：開始時先把整場演出「預排」成一張依時間排序的動作表（毫秒），之後 Timer 每個 tick 只做兩件事：
 *   1. 執行所有時間已到的動作；  2. 更新進行中的補間動畫（位移、淡出、飄移、血條）。
 * 時間用「實際經過時間」計算而不是 tick 次數；advanceTo(ms) 是套件可見的，檢查程式可以不靠真實時間直接跳到任一時刻。
 *
 * 每一個 Block（時間軸上的一列 = 一組交鋒）：
 *   換場：標題列、左右兩側的卡牌資訊與血量換成這一組的角色
 * 其中每一個 Beat（一次擲骰）：
 *   1. 擲骰彈出：雙方圖示上方各彈出一個 "[ 5 ]"，停留約 0.5 秒
 *   2. 衝撞：勝方（或單方面的攻擊方）圖示朝中央的 X 方向衝刺，隨後退回
 *      受擊方 setVisible(false -> true) 閃爍 3 次（不改變任何顏色）
 *   3. 受擊方頭上飄出紅色傷害數字並淡出，同時血條平滑扣減
 * 全部播完後短暫停頓，呼叫 onFinished（Controller 在那裡切回狀態 A）。
 *
 * 手動模式：每個 Beat 有兩個「關鍵節點」（雙方擲骰點數顯示後、衝撞與扣血播完後），演出時鐘走到那裡就停住，
 * 等玩家呼叫 {@link #step()}（左鍵 / Space）才繼續；等待中切回自動模式會立刻放行。
 * 倍速：演出時鐘每個 tick 前進「實際經過時間 x 目前倍率」，倍率可以在播放中隨時改變。
 */
class CinemaAnimator {

    // ---- 時間參數（毫秒 / 像素），集中在這裡方便調整手感 ----
    static final int TICK_MS = 16;
    static final int LEAD_IN_MS = 300;
    static final int BLOCK_INTRO_MS = 350;
    static final int BLOCK_GAP_MS = 300;
    static final int POPUP_MS = 560;               // 擲骰彈出的停留時間（含最後淡出）
    static final int POPUP_FADE_MS = 80;
    static final int POPUP_GAP_Y = 30;             // 彈出標籤中心距離圖示方框上緣的距離（往上）
    static final int NO_HIT_PAUSE_MS = 200;        // 平手 / 防禦成功時，彈出消失後的停頓
    static final int DASH_MS = 320;
    static final int DASH_PIXELS = 54;
    static final int HIT_AT_MS = 120;              // 衝撞開始後多久「擊中」
    static final int BLINK_STEP_MS = 70;           // 消失 70 / 出現 70，共 3 次
    static final int BLINK_COUNT = 3;
    static final int AFTER_HIT_MS = 460;
    static final int DAMAGE_FLOAT_MS = 900;
    static final int DAMAGE_FLOAT_PIXELS = 56;
    static final int HP_TWEEN_MS = 500;
    static final int END_PAUSE_MS = 500;

    private record Action(long at, Runnable run) {
    }

    private static final class Tween {
        final long start;
        final int duration;
        final DoubleConsumer update;
        final Runnable done;

        Tween(long start, int duration, DoubleConsumer update, Runnable done) {
            this.start = start;
            this.duration = duration;
            this.update = update;
            this.done = done;
        }
    }

    private final ClashCinemaPanel cinema;
    private final TimelinePanel plan;
    private final AnimationLayer layer;
    private final List<Action> actions = new ArrayList<>();
    private final List<Tween> tweens = new ArrayList<>();
    private final List<FloatingLabel> labels = new ArrayList<>();

    private long effectsEnd;                  // 所有「還在飄 / 還在淡出」的效果最晚結束的時間
    private int nextAction;
    private boolean finished = true;
    private Runnable onFinished = () -> { };
    private Timer timer;

    // ---- 手動步進 / 倍速 ----
    private final List<Long> pauses = new ArrayList<>();      // 關鍵節點（演出時鐘，毫秒，遞增）
    private int pauseIndex;
    private boolean waiting;
    private double clock;
    private DoubleSupplier speed = () -> 1.0;
    private BooleanSupplier manual = () -> false;
    private Consumer<Boolean> onWaiting = w -> { };

    CinemaAnimator(ClashCinemaPanel cinema, TimelinePanel plan, AnimationLayer layer) {
        this.cinema = cinema;
        this.plan = plan;
        this.layer = layer;
    }

    boolean isRunning() {
        return !finished;
    }

    /** 以真實時間開始播放。timeScale > 1 代表加速（正式遊戲為 1.0）。 */
    void start(ClashScript script, double timeScale, Runnable onFinished) {
        start(script, () -> timeScale, () -> false, w -> { }, onFinished);
    }

    /** speed：每個 tick 讀取的倍率；manual：是否在關鍵節點暫停；onWaiting：進入 / 離開「等待玩家繼續」時通知。 */
    void start(ClashScript script, DoubleSupplier speed, BooleanSupplier manual, Consumer<Boolean> onWaiting,
               Runnable onFinished) {
        this.speed = speed;
        this.manual = manual;
        this.onWaiting = onWaiting;
        begin(script, onFinished);
        long[] last = {System.nanoTime()};
        timer = new Timer(TICK_MS, e -> {
            long now = System.nanoTime();
            tick((now - last[0]) / 1_000_000.0);
            last[0] = now;
        });
        timer.setCoalesce(true);
        timer.start();
    }

    /** 檢查用：把演出時鐘推進 realMs 毫秒（實際時間），套用目前的倍率與手動暫停規則。 */
    void tick(double realMs) {
        if (finished) {
            return;
        }
        if (waiting) {
            if (!manual.getAsBoolean()) {
                release();                              // 等待中切回自動：立刻繼續
            } else {
                return;
            }
        }
        double target = clock + realMs * speed.getAsDouble();
        while (pauseIndex < pauses.size() && pauses.get(pauseIndex) < clock) {
            pauseIndex++;                               // 已經走過的節點（自動模式播過去的）不再暫停
        }
        if (manual.getAsBoolean() && pauseIndex < pauses.size() && target >= pauses.get(pauseIndex)) {
            target = pauses.get(pauseIndex);
            clock = target;
            advanceTo((long) clock);
            if (!finished) {
                waiting = true;
                onWaiting.accept(true);
            }
            return;
        }
        clock = target;
        advanceTo((long) clock);
    }

    /** 手動模式：玩家按下左鍵 / Space。正在等待時放行並回傳 true（事件被消費）。 */
    boolean step() {
        if (!waiting || finished) {
            return false;
        }
        release();
        return true;
    }

    boolean isWaiting() {
        return waiting && !finished;
    }

    private void release() {
        waiting = false;
        pauseIndex++;
        onWaiting.accept(false);
    }

    /** 預排整場演出但不啟動計時器（檢查程式可搭配 advanceTo 手動推進）。 */
    void begin(ClashScript script, Runnable onFinished) {
        this.onFinished = onFinished;
        this.finished = false;
        this.nextAction = 0;
        this.effectsEnd = 0;
        this.clock = 0;
        this.pauseIndex = 0;
        this.waiting = false;
        pauses.clear();
        actions.clear();
        tweens.clear();

        List<String> rowKeys = plan.rowKeys();
        int rowPointer = 0;
        long t = LEAD_IN_MS;
        int total = script.blocks().size();
        int number = 0;

        for (ClashScript.Block block : script.blocks()) {
            number++;
            int row = findRow(rowKeys, block.key(), rowPointer);
            if (row >= 0) {
                rowPointer = row + 1;
            }
            final int rowIndex = row;
            final int n = number;
            at(t, () -> cinema.showBlock(block, plan.copyRow(rowIndex), n, total));
            t += BLOCK_INTRO_MS;
            for (ClashScript.Beat beat : block.beats()) {
                t = scheduleBeat(t, beat);
            }
            t = Math.max(t, effectsEnd) + BLOCK_GAP_MS;     // 這一組的數字與血條都演完，才換下一組
        }

        at(Math.max(t, effectsEnd) + END_PAUSE_MS, this::finish);
        pauses.sort(Long::compare);
        actions.sort((a, b) -> Long.compare(a.at(), b.at()));    // 穩定排序，同時間的動作維持排入順序
    }

    /** 靜默中止：清理並停止 Timer，但不呼叫 onFinished（場景被丟棄時使用，避免舊戰鬥的回呼影響新畫面）。 */
    void abort() {
        this.onFinished = () -> { };
        finish();
    }

    /** 立即結束並清理（例如視窗關閉）。 */
    void cancel() {
        finish();
    }

    // ------------------------------------------------------------------
    // 推進
    // ------------------------------------------------------------------
    void advanceTo(long now) {
        if (finished) {
            return;
        }
        while (nextAction < actions.size() && actions.get(nextAction).at() <= now) {
            actions.get(nextAction++).run().run();
            if (finished) {
                return;
            }
        }
        for (Tween tween : new ArrayList<>(tweens)) {
            double p = Math.max(0, Math.min(1, (now - tween.start) / (double) tween.duration));
            tween.update.accept(p);
            if (p >= 1) {
                tweens.remove(tween);
                if (tween.done != null) {
                    tween.done.run();
                }
            }
        }
    }

    private void finish() {
        if (finished) {
            return;
        }
        finished = true;
        if (waiting) {
            waiting = false;
            onWaiting.accept(false);
        }
        if (timer != null) {
            timer.stop();
        }
        for (FloatingLabel label : labels) {
            layer.remove(label);
        }
        labels.clear();
        for (int side = 0; side < 2; side++) {          // 保險：不論怎麼結束，圖示一定可見、回到原位
            cinema.iconOf(side).setVisible(true);
            cinema.iconOf(side).setOffsetX(0);
        }
        layer.repaint();
        onFinished.run();
    }

    // ------------------------------------------------------------------
    // 排程
    // ------------------------------------------------------------------
    private void at(long time, Runnable run) {
        actions.add(new Action(time, run));
    }

    private void tween(long start, int duration, DoubleConsumer update, Runnable done) {
        tweens.add(new Tween(start, duration, update, done));
    }

    private int findRow(List<String> keys, String key, int from) {
        for (int i = from; i < keys.size(); i++) {
            if (keys.get(i).equals(key)) {
                return i;
            }
        }
        return -1;
    }

    /** 排入一個 Beat 的所有動作，回傳下一個 Beat 可以開始的時間。 */
    private long scheduleBeat(long t0, ClashScript.Beat beat) {
        if (beat.isBleed()) {                                // 流血發作：沒有擲骰與衝撞，直接在受害者身上跳字
            effectsEnd = Math.max(effectsEnd, t0 + DAMAGE_FLOAT_MS);
            at(t0, () -> impact(beat, t0));
            pauses.add(t0 + AFTER_HIT_MS - 1);                // 關鍵節點：流血跳字與扣血播完（在下一個 Beat 開始之前）
            for (int i = 0; i < BLINK_COUNT; i++) {
                final long off = t0 + (long) i * 2 * BLINK_STEP_MS;
                at(off, () -> setIconVisible(beat.victim(), false));
                at(off + BLINK_STEP_MS, () -> setIconVisible(beat.victim(), true));
            }
            return t0 + AFTER_HIT_MS;
        }
        at(t0, () -> showRolls(beat, t0));
        pauses.add(t0 + POPUP_MS - POPUP_FADE_MS - 120);      // 關鍵節點 1：雙方擲骰點數顯示後（彈出標籤開始淡出前）
        long popupEnd = t0 + POPUP_MS;

        if (!beat.hasHit()) {
            return popupEnd + NO_HIT_PAUSE_MS;                // 平手 / 防禦成功：沒有人受傷
        }

        long tDash = popupEnd + 40;
        long tHit = tDash + HIT_AT_MS;
        effectsEnd = Math.max(effectsEnd, tHit + DAMAGE_FLOAT_MS);
        at(tDash, () -> dash(beat, tDash));
        at(tHit, () -> impact(beat, tHit));
        pauses.add(tHit + AFTER_HIT_MS - 1);                 // 關鍵節點 2：衝撞、閃爍與扣血播完後（在下一個 Beat 開始之前）
        for (int i = 0; i < BLINK_COUNT && beat.damage() > 0; i++) {    // 消失、出現 x 3（0 傷害：閃避 / 完全減免不閃爍）
            final long off = tHit + (long) i * 2 * BLINK_STEP_MS;
            at(off, () -> setIconVisible(beat.victim(), false));
            at(off + BLINK_STEP_MS, () -> setIconVisible(beat.victim(), true));
        }
        return tHit + AFTER_HIT_MS;
    }

    // ------------------------------------------------------------------
    // 各個演出
    // ------------------------------------------------------------------
    /** 擲骰展示：雙方圖示上方各彈出一個 JLabel，停留約 0.5 秒後淡出；同時標出卡牌上正在使用的戰鬥骰子。 */
    private void showRolls(ClashScript.Beat beat, long at) {
        List<FloatingLabel> popups = new ArrayList<>();
        int sideA = cinema.sideOf(beat.ownerA());
        boolean aWins = beat.winner() != null && beat.winner().equals(beat.ownerA());
        if (sideA >= 0) {
            cinema.setCurrentDice(sideA, beat.diceA());
            popups.add(placeAboveIcon(sideA, FloatingLabel.popup(beat.rollA(), aWins || !beat.hasPair())));
        }
        if (beat.hasPair()) {
            int sideB = cinema.sideOf(beat.ownerB());
            boolean bWins = beat.winner() != null && beat.winner().equals(beat.ownerB());
            if (sideB >= 0) {
                cinema.setCurrentDice(sideB, beat.diceB());
                popups.add(placeAboveIcon(sideB, FloatingLabel.popup(beat.rollB(), bWins)));
            }
        }
        tween(at + POPUP_MS - POPUP_FADE_MS, POPUP_FADE_MS, p -> popups.forEach(l -> l.setAlpha((float) (1 - p))), () -> {
            for (FloatingLabel l : popups) {
                removeLabel(l);
            }
        });
    }

    /** 衝撞：勝方 / 攻擊方的圖示朝中央（X 軸）衝刺一小段再退回。左側往右、右側往左。 */
    private void dash(ClashScript.Beat beat, long at) {
        int side = cinema.sideOf(beat.hitter());
        if (side < 0) {
            return;
        }
        CharacterIcon icon = cinema.iconOf(side);
        final int dir = side == 0 ? 1 : -1;
        double peak = HIT_AT_MS / (double) DASH_MS;
        tween(at, DASH_MS, p -> {
            double wave = p < peak
                    ? 1 - Math.pow(1 - p / peak, 2)                  // 衝出去：先快後慢
                    : 1 - Math.pow((p - peak) / (1 - peak), 2);      // 退回來：先慢後快
            icon.setOffsetX((int) Math.round(dir * DASH_PIXELS * wave));
        }, () -> icon.setOffsetX(0));
    }

    /** 擊中的瞬間：傷害數字往上飄並淡出、血條平滑扣減（閃爍由另外排好的動作負責）。 */
    private void impact(ClashScript.Beat beat, long at) {
        int side = cinema.sideOf(beat.victim());
        if (side < 0) {
            return;
        }
        FloatingLabel text = beat.isBleed() ? FloatingLabel.text("流血 -" + beat.damage(), true)
                : beat.isDodge() ? FloatingLabel.text("閃避", false)
                : FloatingLabel.damage(beat.damage());
        Point top = cinema.iconTopCenter(side, layer);
        int startY = top.y + 30;
        text.setCenter(top.x, startY);
        addLabel(text);
        tween(at, DAMAGE_FLOAT_MS, p -> {
            text.setCenter(top.x, startY - (int) Math.round(DAMAGE_FLOAT_PIXELS * (1 - Math.pow(1 - p, 2))));
            text.setAlpha(p < 0.45 ? 1f : (float) (1 - (p - 0.45) / 0.55));
        }, () -> removeLabel(text));

        String victim = beat.victim();
        double from = cinema.getHp(victim);
        double to = beat.hpAfter();
        int max = beat.hpMax();
        tween(at, HP_TWEEN_MS, p -> {
            double eased = p < 0.5 ? 2 * p * p : 1 - Math.pow(-2 * p + 2, 2) / 2;
            cinema.setHp(victim, from + (to - from) * eased, max);
        }, () -> cinema.setHp(victim, to, max));
    }

    private void setIconVisible(String name, boolean visible) {
        int side = cinema.sideOf(name);
        if (side >= 0) {
            cinema.iconOf(side).setVisible(visible);
        }
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------
    private FloatingLabel placeAboveIcon(int side, FloatingLabel label) {
        Point top = cinema.iconTopCenter(side, layer);
        label.setCenter(top.x, top.y - POPUP_GAP_Y);
        addLabel(label);
        return label;
    }

    private void addLabel(FloatingLabel label) {
        labels.add(label);
        layer.add(label, 0);
        layer.repaint();
    }

    private void removeLabel(FloatingLabel label) {
        if (labels.remove(label)) {
            layer.remove(label);
            layer.repaint();
        }
    }
}
