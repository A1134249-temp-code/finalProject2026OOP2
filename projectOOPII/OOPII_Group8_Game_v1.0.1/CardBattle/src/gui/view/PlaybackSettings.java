package gui.view;

import java.util.ArrayList;
import java.util.List;

/**
 * 演出設定（自動 / 手動、倍速 1x -> 2x -> 4x -> 8x 循環）。狀態 A 與狀態 D 的角落按鈕共用同一份，
 * 任何一邊切換，另一邊的文字會跟著更新；整個遊戲（跨戰鬥）可以共用同一份設定。
 */
public final class PlaybackSettings {

    public static final int[] SPEEDS = {1, 2, 4, 8};

    private boolean manual;
    private int speedIndex;
    private final List<Runnable> listeners = new ArrayList<>();

    public boolean isManual() {
        return manual;
    }

    public void setManual(boolean manual) {
        this.manual = manual;
        fire();
    }

    public void toggleMode() {
        setManual(!manual);
    }

    public int getSpeed() {
        return SPEEDS[speedIndex];
    }

    /** 1x -> 2x -> 4x -> 8x -> 回到 1x。 */
    public void cycleSpeed() {
        speedIndex = (speedIndex + 1) % SPEEDS.length;
        fire();
    }

    public String modeText() {
        return manual ? "[模式：手動]" : "[模式：自動]";
    }

    public String speedText() {
        return "[速度：" + getSpeed() + "x]";
    }

    /** 設定改變時通知（在 EDT 上呼叫）。 */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    private void fire() {
        for (Runnable r : new ArrayList<>(listeners)) {
            r.run();
        }
    }
}
