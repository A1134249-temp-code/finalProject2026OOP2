package entity;

/**
 * 效果動作：一種動作一個類別，無狀態、共用單例。同一個類別可以用不同參數註冊多次。
 * 觸發時機、對象、數值都由 {@link EffectSpec}（資料）決定。
 */
public interface EffectAction {

    String id();

    /** 只接受哪個領域的對象。 */
    TargetKind targetKind();

    EffectTarget defaultTarget();

    /** 合法回傳 null，否則回傳原因。預設 value >= 1；點數修正類覆寫為 value != 0。 */
    default String validate(int value) {
        return value >= 1 ? null : "value 必須 >= 1";
    }

    /** targets 已由 battle.EffectDispatcher 解析完成（角色只含存活者；骰子已套用 filter），且不會是空的。 */
    void execute(EffectContext ctx, ResolvedTargets targets, int value);

    /** 不含觸發時機的說明，例如「對手下一顆骰子 骰點 -1」。對象等於預設值時不寫出對象。 */
    String describe(EffectTarget target, DiceFilter filter, int value);
}
