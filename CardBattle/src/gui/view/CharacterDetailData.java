package gui.view;

import entity.GameCharacter;
import strategy.DamageType;

/**
 * 狀態 C 要顯示的角色資料快照（建立時讀取一次 Model，之後面板只讀這份快照）。
 * speedMin / speedMax 為 -1 代表未知（GameCharacter 沒有公開這個資訊，由 Controller 從 GUI 端登記的資料帶入）。
 */
public record CharacterDetailData(String name, boolean ally, int hp, int maxHp, int cost, int maxCost,
                                  int speedMin, int speedMax, int diceCount,
                                  double slash, double pierce, double blunt,
                                  int bleed, int strength, int nextStrength,
                                  java.util.Map<entity.StatusType, Integer> statuses,
                                  java.util.Map<entity.StatusType, Integer> pendingStatuses) {

    public static CharacterDetailData from(GameCharacter c, boolean ally, int speedMin, int speedMax) {
        return new CharacterDetailData(c.getName(), ally, c.getHp(), c.getMaxHp(), c.getCost(), c.getMaxCost(),
                speedMin, speedMax, c.getSpeedDice().size(),
                c.getResistance(DamageType.SLASH), c.getResistance(DamageType.PIERCE), c.getResistance(DamageType.BLUNT),
                c.getBleed(), c.getStrength(), c.getNextTurnStrength(),
                c.statusSnapshot(), c.pendingStatusSnapshot());       // 列出所有狀態（本回合 / 下回合）
    }
}
