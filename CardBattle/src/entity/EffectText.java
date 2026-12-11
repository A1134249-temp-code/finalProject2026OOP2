package entity;

/** 效果說明文字的唯一組字邏輯（Card.describeLines 與 data.EffectRegistry.describe 共用）。 */
public final class EffectText {

    private EffectText() {
    }

    public static String describe(EffectTrigger trigger, EffectAction action, EffectTarget target, DiceFilter filter, int value) {
        return trigger.displayName() + "：" + action.describe(target, filter, value);
    }

    /** 對象文字：等於預設對象時回傳空字串；骰子篩選以括號附在後面，例如「下一顆骰子（限防禦型）」。 */
    public static String targetText(EffectAction action, EffectTarget target, DiceFilter filter) {
        String f = filter == null || filter == DiceFilter.ANY ? "" : "（" + filter.displayName() + "）";
        if (target == action.defaultTarget() && f.isEmpty()) {
            return "";
        }
        return target.displayName() + f;
    }

    public static String signed(int value) {
        return value >= 0 ? "+" + value : String.valueOf(value);
    }
}
