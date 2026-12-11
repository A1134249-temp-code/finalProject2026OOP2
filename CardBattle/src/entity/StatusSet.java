package entity;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** 角色的狀態儲存：active = 本回合生效、pending = 下回合才轉入。 */
public final class StatusSet {

    private final EnumMap<StatusType, Integer> active = new EnumMap<>(StatusType.class);
    private final EnumMap<StatusType, Integer> pending = new EnumMap<>(StatusType.class);

    public void add(StatusType type, int layers, StatusTiming when) {
        EnumMap<StatusType, Integer> map = when == StatusTiming.NOW ? active : pending;
        set(map, type, map.getOrDefault(type, 0) + layers);
    }

    public int get(StatusType type) {
        return active.getOrDefault(type, 0);
    }

    public int getPending(StatusType type) {
        return pending.getOrDefault(type, 0);
    }

    public void setActive(StatusType type, int layers) {
        set(active, type, layers);
    }

    /** 回合結束：active = decay(active) + pending；pending 清空。 */
    public void advance() {
        for (StatusType t : StatusType.values()) {
            set(active, t, t.decayAtTurnEnd(get(t)) + getPending(t));
        }
        pending.clear();
    }

    public int powerBonus(CombatDice dice) {
        int total = 0;
        for (Map.Entry<StatusType, Integer> e : active.entrySet()) {
            total += e.getKey().powerBonus(dice, e.getValue());
        }
        return total;
    }

    public Map<StatusType, Integer> activeSnapshot() {
        return Collections.unmodifiableMap(new EnumMap<>(active));
    }

    public Map<StatusType, Integer> pendingSnapshot() {
        return Collections.unmodifiableMap(new EnumMap<>(pending));
    }

    private static void set(EnumMap<StatusType, Integer> map, StatusType type, int layers) {
        int v = Math.max(0, layers);
        if (v == 0) {
            map.remove(type);
        } else {
            map.put(type, v);
        }
    }
}
