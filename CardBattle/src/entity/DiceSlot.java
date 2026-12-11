package entity;

/**
 * 骰子身分 = (CardRef, index)。不能用 CombatDice 物件當身分：CombatDice 是 record（數值相同即 equals），
 * 而且 Card.copy() 的副本共用同一批 CombatDice 實例。由 battle.CardRun.Slot 實作。
 */
public interface DiceSlot {

    CardRef card();

    int index();

    default CombatDice dice() {
        return card().card().getDice().get(index());
    }

    default GameCharacter owner() {
        return card().owner();
    }

    /** 例如「[勇者] P1「蓄力斬」第 1 顆（斬擊3~6）」。 */
    default String describe() {
        return "[" + owner().getName() + "] " + card().dieLabel() + "「" + card().card().getName() + "」第 "
                + (index() + 1) + " 顆（" + dice().label() + "）";
    }
}
