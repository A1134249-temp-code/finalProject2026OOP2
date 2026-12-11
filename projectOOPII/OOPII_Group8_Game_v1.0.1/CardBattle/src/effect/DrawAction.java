package effect;

import entity.DiceFilter;
import entity.EffectAction;
import entity.EffectContext;
import entity.EffectTarget;
import entity.EffectText;
import entity.GameCharacter;
import entity.ResolvedTargets;
import entity.TargetKind;

/** 抽牌（手牌上限 7；牌庫空了會把棄牌堆洗回）。 */
public final class DrawAction implements EffectAction {

    @Override
    public String id() { return "draw"; }

    @Override
    public TargetKind targetKind() { return TargetKind.CHARACTER; }

    @Override
    public EffectTarget defaultTarget() { return EffectTarget.SELF; }

    @Override
    public void execute(EffectContext ctx, ResolvedTargets targets, int value) {
        for (GameCharacter c : targets.characters()) {
            int before = c.getHand().size();
            c.draw(value);
            int drawn = c.getHand().size() - before;
            String what;
            if (drawn <= 0) {
                what = " 想抽牌，但手牌已滿或牌庫與棄牌堆都空了";
            } else {
                what = " " + ctx.trigger.afterPhrase() + "抽了 " + drawn + " 張牌"
                        + (drawn < value ? "（另外 " + (value - drawn) + " 張因手牌已滿或沒有牌可抽而略過）" : "");
            }
            ctx.actor.logEvent("[抽牌] " + c.getName() + what + "（手牌 " + c.getHand().size() + "）");
        }
    }

    @Override
    public String describe(EffectTarget target, DiceFilter filter, int value) {
        return EffectText.targetText(this, target, filter) + "抽 " + value + " 張牌";
    }
}
