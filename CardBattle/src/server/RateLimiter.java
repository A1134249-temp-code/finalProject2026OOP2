package server;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/** 滑動視窗限流：同一個 key（遠端位址）在 windowMs 內最多 max 次。 */
final class RateLimiter {

    private static final int SWEEP_AT = 1024;

    private final int max;
    private final long windowMs;
    private final Map<String, Deque<Long>> hits = new HashMap<>();

    RateLimiter(int max, long windowMs) {
        this.max = max;
        this.windowMs = windowMs;
    }

    synchronized boolean tryAcquire(String key) {
        long now = System.currentTimeMillis();
        if (hits.size() > SWEEP_AT) {
            // 只來過一次的位址不會再被查到：視窗外的紀錄整筆清掉，避免表只增不減
            hits.values().removeIf(d -> d.isEmpty() || now - d.peekLast() >= windowMs);
        }
        Deque<Long> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        while (!q.isEmpty() && now - q.peekFirst() >= windowMs) {
            q.pollFirst();
        }
        if (q.size() >= max) {
            return false;
        }
        q.addLast(now);
        return true;
    }
}
