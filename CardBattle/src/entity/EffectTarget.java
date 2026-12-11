package entity;

import java.util.EnumSet;
import java.util.Set;

import static entity.EffectScope.CARD;
import static entity.EffectScope.DICE;
import static entity.EffectTrigger.ON_CLASH;
import static entity.EffectTrigger.ON_CLASH_LOSE;
import static entity.EffectTrigger.ON_CLASH_WIN;
import static entity.EffectTrigger.ON_HIT;
import static entity.EffectTrigger.ON_USE;

/**
 * 效果對象，分成角色 / 骰子兩個領域。「目前骰子」= 觸發效果的骰子（卡牌層級沒有目前骰子）。
 * {@link #legalFor} 實作「合法的層級 / 時機」規則。
 */
public enum EffectTarget {
    // ---- 角色領域 ----
    SELF(TargetKind.CHARACTER, "自己"),
    OPPONENT(TargetKind.CHARACTER, "對手"),
    ALL_ALLIES(TargetKind.CHARACTER, "我方全體"),
    ALL_ENEMIES(TargetKind.CHARACTER, "敵方全體"),
    // ---- 骰子領域 ----
    THIS_DICE(TargetKind.DICE, "此骰"),
    NEXT_DICE(TargetKind.DICE, "下一顆骰子"),
    AFTER_DICE(TargetKind.DICE, "本卡之後的所有骰子"),
    CARD_DICE(TargetKind.DICE, "本卡所有骰子"),
    OPP_THIS_DICE(TargetKind.DICE, "對手此骰"),
    OPP_NEXT_DICE(TargetKind.DICE, "對手下一顆骰子"),
    OPP_CARD_DICE(TargetKind.DICE, "對手本卡所有骰子");

    private static final Set<EffectTrigger> OPP_THIS_TRIGGERS =
            java.util.Collections.unmodifiableSet(EnumSet.of(ON_USE, ON_CLASH, ON_CLASH_WIN, ON_CLASH_LOSE));
    private static final Set<EffectTrigger> OPP_DICE_TRIGGERS =
            java.util.Collections.unmodifiableSet(EnumSet.of(ON_USE, ON_CLASH, ON_CLASH_WIN, ON_CLASH_LOSE, ON_HIT));
    private static final Set<EffectTrigger> OPP_CARD_CARD_TRIGGERS =
            java.util.Collections.unmodifiableSet(EnumSet.of(ON_CLASH, ON_HIT));

    private final TargetKind kind;
    private final String displayName;

    EffectTarget(TargetKind kind, String displayName) {
        this.kind = kind;
        this.displayName = displayName;
    }

    public TargetKind kind() { return kind; }

    public String displayName() { return displayName; }

    /** 這個對象能不能用在指定層級 + 時機（角色對象不受限；ON_COMBAT_START 的額外限制見 EffectRules）。 */
    public boolean legalFor(EffectScope scope, EffectTrigger trigger) {
        return switch (this) {
            case SELF, OPPONENT, ALL_ALLIES, ALL_ENEMIES, CARD_DICE -> true;
            case THIS_DICE, NEXT_DICE, AFTER_DICE -> scope == DICE;
            case OPP_THIS_DICE -> scope == DICE && OPP_THIS_TRIGGERS.contains(trigger);
            case OPP_NEXT_DICE -> scope == DICE && OPP_DICE_TRIGGERS.contains(trigger);
            case OPP_CARD_DICE -> scope == CARD ? OPP_CARD_CARD_TRIGGERS.contains(trigger) : OPP_DICE_TRIGGERS.contains(trigger);
        };
    }
}
