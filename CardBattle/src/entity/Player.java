package entity;

/** 玩家角色。配置卡牌的行為由 SelectionState 的指令迴圈驅動，所以不需要額外邏輯。 */
public class Player extends GameCharacter {

    public Player(String name, CharacterStats stats) {
        super(name, stats, "P");
    }
}
