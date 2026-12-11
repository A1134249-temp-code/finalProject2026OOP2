package entity;

/**
 * 反擊池中的一顆骰子，帶著它的來源卡與位置（source 可為 null：測試直接塞入的骰子，沒有修正、也沒有卡牌層級效果）。
 * 刻意用物件身分（==）判斷「池頭是不是同一顆」，不比較內容。
 */
public record PooledDice(CombatDice dice, CardRef source, int index) {

    public DiceSlot slot() {
        return source == null ? null : source.slots().get(index);
    }
}
