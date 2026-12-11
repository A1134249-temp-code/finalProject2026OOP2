package effect;

import entity.DiceFilter;
import entity.DiceSlot;
import entity.EffectAction;
import entity.EffectContext;
import entity.EffectTarget;
import entity.EffectText;
import entity.ResolvedTargets;
import entity.TargetKind;

/** 點數修正：把 value（可為負）登記到目標骰子槽位，該骰子之後每次擲骰都套用，持續整個交鋒結算。 */
public final class PowerAction implements EffectAction {

    @Override
    public String id() { return "power"; }

    @Override
    public TargetKind targetKind() { return TargetKind.DICE; }

    @Override
    public EffectTarget defaultTarget() { return EffectTarget.THIS_DICE; }

    @Override
    public String validate(int value) {
        return value != 0 ? null : "value 不可為 0";
    }

    @Override
    public void execute(EffectContext ctx, ResolvedTargets targets, int value) {
        for (DiceSlot slot : targets.dice()) {
            ctx.modifiers.addPower(slot, value);
        }
    }

    @Override
    public String describe(EffectTarget target, DiceFilter filter, int value) {
        String t = EffectText.targetText(this, target, filter);
        return (t.isEmpty() ? "" : t + " ") + "骰點 " + EffectText.signed(value);
    }
}
