package entity;

import java.util.Objects;

/**
 * 一條效果 = 觸發時機 × 動作 × 數值 × 對象 [× 骰子篩選]。不可變。
 * target 為 null 時補成動作的預設對象；filter 為 null 時補成 ANY（角色領域固定 ANY）。
 */
public record EffectSpec(EffectTrigger trigger, EffectAction action, int value, EffectTarget target, DiceFilter filter) {

    public EffectSpec {
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(action, "action");
        target = target == null ? action.defaultTarget() : target;
        filter = filter == null ? DiceFilter.ANY : filter;
    }

    public static EffectSpec of(EffectTrigger trigger, EffectAction action, int value) {
        return new EffectSpec(trigger, action, value, null, null);
    }

    public static EffectSpec of(EffectTrigger trigger, EffectAction action, int value, EffectTarget target) {
        return new EffectSpec(trigger, action, value, target, null);
    }

    public static EffectSpec of(EffectTrigger trigger, EffectAction action, int value, EffectTarget target, DiceFilter filter) {
        return new EffectSpec(trigger, action, value, target, filter);
    }

    /** 例如「拼點時：下回合獲得 1 層強壯」。 */
    public String describe() {
        return EffectText.describe(trigger, action, target, filter, value);
    }
}
