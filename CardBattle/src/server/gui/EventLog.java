package server.gui;

import server.ServerEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * 管理介面的事件日誌模型（不依賴 Swing，可在無螢幕下測試）：只保留最近 {@link #MAX_LINES} 行，依類別篩選。
 * 每行格式 HH:mm:ss [類別] 來源 訊息。執行緒安全。
 */
public final class EventLog {

    public static final int MAX_LINES = 2000;

    private final Deque<ServerEvent> events = new ArrayDeque<>();

    public synchronized void add(ServerEvent e) {
        events.addLast(e);
        while (events.size() > MAX_LINES) {
            events.removeFirst();
        }
    }

    public synchronized void clear() {
        events.clear();
    }

    public synchronized int size() {
        return events.size();
    }

    /** 依類別篩選後的文字行（舊到新）。 */
    public synchronized List<String> lines(Set<ServerEvent.Kind> shown) {
        List<String> out = new ArrayList<>();
        for (ServerEvent e : events) {
            if (shown.contains(e.kind())) {
                out.add(e.format());
            }
        }
        return out;
    }
}
