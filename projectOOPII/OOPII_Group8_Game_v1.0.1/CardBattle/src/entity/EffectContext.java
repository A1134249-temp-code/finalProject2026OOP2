package entity;

/**
 * 一次效果執行的情境。不持有 BattleContext；欄位都在建立時決定、不可變。
 */
public final class EffectContext {

    public final EffectTrigger trigger;
    /** 效果的施放者。 */
    public final GameCharacter actor;
    /** 對手；可能為 null（ON_COMBAT_START、對手已陣亡、直接命中以外沒有對象）。 */
    public final GameCharacter opponent;
    /** 目前骰子；卡牌層級為 null。 */
    public final DiceSlot slot;
    /** 對決中的對手骰子（ON_HIT 時為剛落敗的那顆）；沒有對決時為 null。 */
    public final DiceSlot opponentSlot;
    /** 施放者的卡。 */
    public final CardRef card;
    /** 對手的卡；沒有時為 null。 */
    public final CardRef opponentCard;
    /** ON_HIT / ON_KILL 的實際傷害，其餘 0。 */
    public final int damage;
    /** 寫入骰子修正的入口。 */
    public final ModifierSink modifiers;

    public EffectContext(EffectTrigger trigger, GameCharacter actor, GameCharacter opponent, DiceSlot slot,
                         DiceSlot opponentSlot, CardRef card, CardRef opponentCard, int damage, ModifierSink modifiers) {
        this.trigger = trigger;
        this.actor = actor;
        this.opponent = opponent;
        this.slot = slot;
        this.opponentSlot = opponentSlot;
        this.card = card;
        this.opponentCard = opponentCard;
        this.damage = damage;
        this.modifiers = modifiers;
    }
}
