package entity;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 卡牌：Cost + 一到多顆戰鬥骰子 + 卡牌層級效果。
 * 故意不覆寫 equals：每一張卡都是獨立個體（同名卡牌的兩個副本不相等），
 * 這樣「這張牌是否已被配置」可以直接用物件身分判斷。
 * 注意：copy() 的副本共用同一批 CombatDice 實例，所以戰鬥中的骰子身分一律用 (CardRef, index)，見 DiceSlot。
 */
public final class Card {

    private final String id;
    private final String name;
    private final int cost;
    private final List<CombatDice> dice;
    private final List<EffectSpec> effects;

    /** 測試用：沒有指定 id 時以卡名當作 id。 */
    public Card(String name, int cost, List<CombatDice> dice) {
        this(name, name, cost, dice, List.of());
    }

    public Card(String name, int cost, List<CombatDice> dice, List<EffectSpec> effects) {
        this(name, name, cost, dice, effects);
    }

    /** id = cards.json 中的卡牌 id（重播紀錄靠它驗證「這格手牌真的是這張卡」）。 */
    public Card(String id, String name, int cost, List<CombatDice> dice, List<EffectSpec> effects) {
        if (cost < 0) {
            throw new IllegalArgumentException("cost 不可為負數");
        }
        if (dice == null || dice.isEmpty()) {
            throw new IllegalArgumentException("卡牌至少要有一顆戰鬥骰子");
        }
        this.id = id == null ? name : id;
        this.name = name;
        this.cost = cost;
        this.dice = List.copyOf(dice);
        this.effects = effects == null ? List.of() : List.copyOf(effects);
        EffectRules.require(EffectScope.CARD, this.effects);        // 第二道防線（資料載入時已先驗證）
    }

    /** 產生一張內容相同、但是獨立個體的副本（組牌用）。 */
    public Card copy() {
        return new Card(id, name, cost, dice, effects);
    }

    /** cards.json 的卡牌 id（測試直接 new 的卡以卡名當 id）。 */
    public String id() { return id; }

    public String getName() { return name; }
    public int getCost() { return cost; }
    public List<CombatDice> getDice() { return dice; }

    /** 卡牌層級效果。 */
    public List<EffectSpec> getEffects() { return effects; }

    /** 是否有任何骰子層級效果。 */
    public boolean hasDiceEffects() {
        return dice.stream().anyMatch(d -> !d.effects().isEmpty());
    }

    /**
     * 給 GUI 的說明行：
     * <pre>
     * ◆ 拼點時：下回合獲得 1 層強壯      卡牌效果
     * 斬擊3~6                            骰子
     *   - 命中時：下一顆骰子 骰點 +2      骰子效果
     * </pre>
     * 不含卡名 / 花費那一行。
     */
    public List<String> describeLines() {
        List<String> lines = new ArrayList<>();
        for (EffectSpec e : effects) {
            lines.add("◆ " + e.describe());
        }
        for (CombatDice d : dice) {
            lines.add(d.label() + (d.isCounter() ? "（反擊）" : ""));
            for (EffectSpec e : d.effects()) {
                lines.add("  - " + e.describe());
            }
        }
        return lines;
    }

    @Override
    public String toString() {
        String diceText = dice.stream().map(CombatDice::toString).collect(Collectors.joining(" + "));
        return name + "(花費" + cost + (effects.isEmpty() ? "" : "◆") + ": " + diceText + ")";
    }
}
