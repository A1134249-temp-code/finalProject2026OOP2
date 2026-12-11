package entity;

import java.util.List;

/** 一張「已配置、正在這次交鋒結算中」的卡（由 battle.CardRun 實作）。 */
public interface CardRef {

    GameCharacter owner();

    Card card();

    /** 裝著這張卡的速度骰標籤，例如 P1（紀錄用）。 */
    String dieLabel();

    /** 每顆戰鬥骰子一個槽位，index 對應 card.getDice()。 */
    List<? extends DiceSlot> slots();
}
