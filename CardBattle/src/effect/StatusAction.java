package effect;

import entity.DiceFilter;
import entity.EffectAction;
import entity.EffectContext;
import entity.EffectTarget;
import entity.EffectText;
import entity.GameCharacter;
import entity.ResolvedTargets;
import entity.StatusTiming;
import entity.StatusType;
import entity.TargetKind;

/**
 * 施加狀態：同一個類別以不同參數註冊（strength = 強壯 / 下回合、bleed = 流血 / 立即）。
 * 新增 buff / debuff 時不用新類別：StatusType 加一個值，再註冊一行即可。
 */
public final class StatusAction implements EffectAction {

    private final String id;
    private final StatusType type;
    private final StatusTiming timing;
    private final EffectTarget defaultTarget;

    /** 預設對象：BUFF = 自己、DEBUFF = 對手。 */
    public StatusAction(String id, StatusType type, StatusTiming timing) {
        this(id, type, timing, type.polarity() == StatusType.Polarity.BUFF ? EffectTarget.SELF : EffectTarget.OPPONENT);
    }

    public StatusAction(String id, StatusType type, StatusTiming timing, EffectTarget defaultTarget) {
        this.id = id;
        this.type = type;
        this.timing = timing;
        this.defaultTarget = defaultTarget;
    }

    public StatusType statusType() { return type; }

    public StatusTiming timing() { return timing; }

    @Override
    public String id() { return id; }

    @Override
    public TargetKind targetKind() { return TargetKind.CHARACTER; }

    @Override
    public EffectTarget defaultTarget() { return defaultTarget; }

    @Override
    public void execute(EffectContext ctx, ResolvedTargets targets, int value) {
        String tag = "[" + type.displayName() + "] ";
        for (GameCharacter c : targets.characters()) {
            c.addStatus(type, value, timing);
            if (timing == StatusTiming.NOW) {
                ctx.actor.logEvent(tag + c.getName() + " 獲得 " + value + " 層" + type.displayName()
                        + "（現有 " + c.getStatus(type) + " 層）");
            } else {
                ctx.actor.logEvent(tag + c.getName() + " 下一回合獲得 " + value + " 層" + type.displayName()
                        + "（累計 " + c.getPendingStatus(type) + " 層）");
            }
        }
    }

    @Override
    public String describe(EffectTarget target, DiceFilter filter, int value) {
        String t = EffectText.targetText(this, target, filter);
        String what = (timing == StatusTiming.NEXT_TURN ? "下回合獲得 " : "獲得 ") + value + " 層" + type.displayName();
        if (t.isEmpty()) {
            // 預設對象不寫出來：BUFF 寫「（自己）獲得」，DEBUFF 寫「施加」
            return defaultTarget == EffectTarget.SELF ? what
                    : (timing == StatusTiming.NEXT_TURN ? "下回合" : "") + "施加 " + value + " 層" + type.displayName();
        }
        return t + what;
    }
}
