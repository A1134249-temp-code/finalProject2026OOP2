package gui.controller;

import battle.BattleLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 擷取 Model 透過 BattleLogger 輸出的文字，切出「某一回合的交鋒結算」，供狀態 A 的戰鬥紀錄顯示。
 *
 * Model 完全不需要知道這件事：我們只是辨認它既有輸出的標記行——
 *   「---------- 交鋒結算 ----------」開始一段，
 *   下一個「========== 第 N 回合」或「========== 戰鬥結束」結束這一段。
 * 在戰鬥執行緒上寫入、在 EDT 上讀取：對外只公開不可變的快照（volatile 發布）。
 */
public class CombatLogRecorder implements BattleLogger {

    /** 一份已完成的結算紀錄。turn = 0 代表尚無紀錄。 */
    public record Snapshot(int turn, List<String> lines) {
    }

    private static final Pattern TURN = Pattern.compile("第 (\\d+) 回合");

    private final BattleLogger forward;     // 同時轉送到原本的輸出（Console），方便除錯
    private int currentTurn = 0;
    private int segmentTurn = 0;
    private List<String> segment;           // null = 目前不在交鋒結算段落中
    private volatile Snapshot latest = new Snapshot(0, List.of());
    private volatile List<Snapshot> history = List.of();      // 每個回合的結算（依序），copy-on-write 發布

    public CombatLogRecorder(BattleLogger forward) {
        this.forward = forward;
    }

    @Override
    public synchronized void log(String message) {
        forward.log(message);

        if (message.startsWith("========== 第 ")) {
            finishSegment();
            Matcher m = TURN.matcher(message);
            if (m.find()) {
                currentTurn = Integer.parseInt(m.group(1));
            }
        } else if (message.startsWith("========== 戰鬥結束")) {
            if (segment != null) {
                segment.add(message);
            }
            finishSegment();
        } else if (message.startsWith("---------- 交鋒結算")) {
            segment = new ArrayList<>();
            segmentTurn = currentTurn;
        } else if (segment != null && !message.contains(">> 進入階段")) {
            segment.add(message);
        }
    }

    private void finishSegment() {
        if (segment != null) {
            latest = new Snapshot(segmentTurn, List.copyOf(segment));
            List<Snapshot> next = new ArrayList<>(history);
            next.add(latest);
            history = List.copyOf(next);
            segment = null;
        }
    }

    /** 目前為止每一回合的結算紀錄（依回合順序；第 1 回合結算前為空）。 */
    public List<Snapshot> history() {
        return history;
    }

    /** 最近一次完成的結算紀錄（第 1 回合開始前為空）。 */
    public Snapshot latest() {
        return latest;
    }
}
