package check;

import entity.DiceFilter;
import entity.EffectAction;
import entity.EffectContext;
import entity.EffectScope;
import entity.EffectSpec;
import entity.EffectTarget;
import entity.EffectTrigger;
import entity.ResolvedTargets;
import entity.TargetKind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 測試用動作：不改變任何狀態，只把「誰在什麼時機被觸發」記到清單裡。
 * 直接透過 Card / CombatDice 建構子掛上去，不進 EffectRegistry。
 */
final class RecorderAction implements EffectAction {

    private final List<String> out;
    private final Function<EffectContext, String> format;

    RecorderAction(List<String> out, Function<EffectContext, String> format) {
        this.out = out;
        this.format = format;
    }

    /** 格式「標籤:時機:層級:施放者>對手」，例如「A1:ON_HIT:DICE:勇者>木偶」。 */
    static RecorderAction tagged(List<String> out, String tag, EffectScope scope) {
        return new RecorderAction(out, ec -> tag + ":" + ec.trigger + ":" + scope + ":" + ec.actor.getName()
                + (ec.opponent == null ? "" : ">" + ec.opponent.getName()));
    }

    /** 一條記錄器效果。 */
    static EffectSpec spec(EffectTrigger t, RecorderAction a) {
        return EffectSpec.of(t, a, 1);
    }

    /** 在所有允許該層級的時機各掛一條記錄器。 */
    static List<EffectSpec> all(List<String> out, String tag, EffectScope scope) {
        RecorderAction a = tagged(out, tag, scope);
        List<EffectSpec> specs = new ArrayList<>();
        for (EffectTrigger t : EffectTrigger.values()) {
            if (t.allows(scope)) {
                specs.add(spec(t, a));
            }
        }
        return specs;
    }

    @Override
    public String id() { return "recorder"; }

    @Override
    public TargetKind targetKind() { return TargetKind.CHARACTER; }

    @Override
    public EffectTarget defaultTarget() { return EffectTarget.SELF; }

    @Override
    public void execute(EffectContext ctx, ResolvedTargets targets, int value) {
        out.add(format.apply(ctx));
    }

    @Override
    public String describe(EffectTarget target, DiceFilter filter, int value) {
        return "記錄";
    }
}
