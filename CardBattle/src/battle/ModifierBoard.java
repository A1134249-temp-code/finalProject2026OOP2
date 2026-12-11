package battle;

import entity.DiceSlot;
import entity.ModifierSink;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 骰子修正表：以槽位（身分 = CardRun + index）為鍵。修正持續整個交鋒結算，
 * 該槽位之後每次擲骰都會套用；寫給已經擲完、之後也不會再擲的骰子不會有效果（正常現象）。
 * 以 {@link ModifierStat} 為鍵保留擴充點：這次只實作 POWER；之後的「傷害 +n（不影響拼點）」可加 DAMAGE。
 */
final class ModifierBoard implements ModifierSink {

    enum ModifierStat { POWER }

    private final Map<ModifierStat, Map<DiceSlot, Integer>> values = new EnumMap<>(ModifierStat.class);

    ModifierBoard() {
        values.put(ModifierStat.POWER, new IdentityHashMap<>());
    }

    @Override
    public void addPower(DiceSlot slot, int delta) {
        Map<DiceSlot, Integer> power = values.get(ModifierStat.POWER);
        int total = power.getOrDefault(slot, 0) + delta;
        power.put(slot, total);
        slot.owner().logEvent("[修正] " + slot.describe() + " 骰點 " + signed(delta) + "（累計 " + signed(total) + "）");
    }

    int powerOf(DiceSlot slot) {
        return slot == null ? 0 : values.get(ModifierStat.POWER).getOrDefault(slot, 0);
    }

    static String signed(int v) {
        return v >= 0 ? "+" + v : String.valueOf(v);
    }
}
