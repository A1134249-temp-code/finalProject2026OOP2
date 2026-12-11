package strategy;

import java.util.EnumMap;
import java.util.Map;

/** 骰種策略的靜態工廠：每種 DamageType 一個共用單例（策略沒有狀態）。 */
public final class DiceStrategies {

    private static final Map<DamageType, DiceStrategy> SINGLETONS = build();

    private static Map<DamageType, DiceStrategy> build() {
        Map<DamageType, DiceStrategy> m = new EnumMap<>(DamageType.class);
        for (DamageType t : DamageType.values()) {
            m.put(t, switch (t) {
                case GUARD -> new GuardStrategy();
                case EVADE -> new EvadeStrategy();
                default -> new StandardAttackStrategy(t);
            });
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    private DiceStrategies() {
    }

    public static DiceStrategy of(DamageType type) {
        return SINGLETONS.get(type);
    }
}
