package data;

import entity.DiceFilter;
import entity.EffectTarget;
import entity.EffectTrigger;
import strategy.DamageType;

import java.util.List;

/** cards.json 中的一張卡牌定義（純資料）。舊格式的 effectIds 在載入時已轉成 EffectDef。 */
public record CardDef(String id, String name, int cost, String iconPath, List<EffectDef> effects, List<DiceDef> dice,
                      boolean enemyOnly) {

    public CardDef {
        effects = effects == null ? List.of() : List.copyOf(effects);
        dice = List.copyOf(dice);
    }

    /** 一般卡（非敵方專用）。 */
    public CardDef(String id, String name, int cost, String iconPath, List<EffectDef> effects, List<DiceDef> dice) {
        this(id, name, cost, iconPath, effects, dice, false);
    }

    /** 一條效果：時機、動作 id、數值、對象（已補成預設）、骰子篩選。 */
    public record EffectDef(EffectTrigger trigger, String actionId, int value, EffectTarget target, DiceFilter filter) {
        public EffectDef {
            filter = filter == null ? DiceFilter.ANY : filter;
        }
    }

    /** 一顆戰鬥骰子：屬性、點數範圍、骰子層級效果、是否為反擊骰。 */
    public record DiceDef(DamageType type, int min, int max, List<EffectDef> effects, boolean counter) {
        public DiceDef {
            effects = effects == null ? List.of() : List.copyOf(effects);
        }

        public DiceDef(DamageType type, int min, int max) {
            this(type, min, max, List.of(), false);
        }
    }

    /** 是否有卡牌層級效果。 */
    public boolean hasCardEffects() {
        return !effects.isEmpty();
    }

    /** 是否有任何骰子層級效果。 */
    public boolean hasDiceEffects() {
        return dice.stream().anyMatch(d -> !d.effects().isEmpty());
    }
}
