package entity;

/** 角色的基礎數值（用 record 避免建構子參數過多）。 */
public record CharacterStats(int maxHp, int maxCost, int startCost, int costRegen,
                             int speedDiceCount, int speedMin, int speedMax) {
}
