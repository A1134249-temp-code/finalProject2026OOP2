package server;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 伺服器統計：總連線數、目前連線數（serve() 進出時增減）、各類事件的累計數、啟動時間。
 * 所有計數都是原子變數，連線執行緒與管理介面可以同時存取。
 */
public final class ServerStats {

    private final Instant startedAt = Instant.now();
    private final AtomicLong totalConnections = new AtomicLong();
    private final AtomicInteger currentConnections = new AtomicInteger();
    private final Map<ServerEvent.Kind, AtomicLong> counts;

    public ServerStats() {
        Map<ServerEvent.Kind, AtomicLong> m = new EnumMap<>(ServerEvent.Kind.class);
        for (ServerEvent.Kind k : ServerEvent.Kind.values()) {
            m.put(k, new AtomicLong());
        }
        counts = Collections.unmodifiableMap(m);
    }

    void connectionOpened() {
        totalConnections.incrementAndGet();
        currentConnections.incrementAndGet();
    }

    void connectionClosed() {
        currentConnections.decrementAndGet();
    }

    void count(ServerEvent.Kind kind) {
        counts.get(kind).incrementAndGet();
    }

    public Instant startedAt() {
        return startedAt;
    }

    public long totalConnections() {
        return totalConnections.get();
    }

    public int currentConnections() {
        return currentConnections.get();
    }

    /** 某類事件的累計數。 */
    public long countOf(ServerEvent.Kind kind) {
        return counts.get(kind).get();
    }

    /** 各類累計數的快照（依 Kind 宣告順序）。 */
    public Map<ServerEvent.Kind, Long> snapshot() {
        Map<ServerEvent.Kind, Long> out = new EnumMap<>(ServerEvent.Kind.class);
        counts.forEach((k, v) -> out.put(k, v.get()));
        return out;
    }
}
