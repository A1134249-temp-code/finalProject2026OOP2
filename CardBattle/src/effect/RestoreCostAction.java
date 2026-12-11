package effect;

import entity.DiceFilter;
import entity.EffectAction;
import entity.EffectContext;
import entity.EffectTarget;
import entity.EffectText;
import entity.GameCharacter;
import entity.ResolvedTargets;
import entity.TargetKind;

/** 恢復 Cost（不超過上限）。 */
public final class RestoreCostAction implements EffectAction {

    @Override
    public String id() { return "restore_cost"; }

    @Override
    public TargetKind targetKind() { return TargetKind.CHARACTER; }

    @Override
    public EffectTarget defaultTarget() { return EffectTarget.SELF; }

    @Override
    public void execute(EffectContext ctx, ResolvedTargets targets, int value) {
        for (GameCharacter c : targets.characters()) {
            int before = c.getCost();
            c.restoreCost(value);
            ctx.actor.logEvent("[恢復] " + c.getName() + " 恢復 Cost：" + before + " -> " + c.getCost() + "/" + c.getMaxCost());
        }
    }

    @Override
    public String describe(EffectTarget target, DiceFilter filter, int value) {
        return EffectText.targetText(this, target, filter) + "恢復 " + value + " 點 Cost";
    }
}
