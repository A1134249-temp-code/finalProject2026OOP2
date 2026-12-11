package entity;

import strategy.DiceStrategy;
import strategy.DamageType;

import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * 戰鬥骰子：數值區間 + 骰種策略（決定屬性與結算規則）+ 骰子層級效果（EffectSpec）。
 * counter = true 為「反擊骰」：交鋒開始時直接進入反擊池，不參與卡牌自己的拼點 / 攻擊。
 */
public record CombatDice(int min, int max, DiceStrategy strategy, List<EffectSpec> effects, boolean counter) {

    public CombatDice {
        if (min < 1 || max < min) {
            throw new IllegalArgumentException("骰子區間不合法: " + min + "~" + max);
        }
        Objects.requireNonNull(strategy, "strategy");
        effects = effects == null ? List.of() : List.copyOf(effects);
        EffectRules.require(EffectScope.DICE, effects);             // 第二道防線（資料載入時已先驗證）
    }

    /** 沒有特殊效果的戰鬥骰子。 */
    public CombatDice(int min, int max, DiceStrategy strategy) {
        this(min, max, strategy, List.of(), false);
    }

    public CombatDice(int min, int max, DiceStrategy strategy, List<EffectSpec> effects) {
        this(min, max, strategy, effects, false);
    }

    public int roll(Random random) {
        return min + random.nextInt(max - min + 1);
    }

    public boolean isDefense() {
        return strategy.type().isDefense();
    }

    /** 進攻型（斬 / 突 / 打）。 */
    public boolean isAttack() {
        return !isDefense();
    }

    public boolean isGuard() {
        return strategy.type() == DamageType.GUARD;
    }

    public boolean isEvade() {
        return strategy.type() == DamageType.EVADE;
    }

    /** 是否為反擊骰（isCounter）。 */
    public boolean isCounter() {
        return counter;
    }

    /** 不含效果的簡短文字，例如「斬擊2~4」，用於戰鬥紀錄。 */
    public String label() {
        return strategy.type().getDisplayName() + min + "~" + max;
    }

    /** 顯示卡牌用；反擊骰後面加上 ↩，有掛載效果的骰子後面加上 ★。 */
    @Override
    public String toString() {
        return label() + (counter ? "↩" : "") + (effects.isEmpty() ? "" : "★");
    }
}
