package entity;

import java.util.List;

/** Dispatcher 解析完成的對象：角色清單（只含存活者）或骰子槽位清單（已套用 filter），兩者擇一。 */
public record ResolvedTargets(List<GameCharacter> characters, List<DiceSlot> dice) {

    public ResolvedTargets {
        characters = characters == null ? List.of() : List.copyOf(characters);
        dice = dice == null ? List.of() : List.copyOf(dice);
    }

    public static ResolvedTargets ofCharacters(List<GameCharacter> list) {
        return new ResolvedTargets(list, null);
    }

    public static ResolvedTargets ofDice(List<DiceSlot> list) {
        return new ResolvedTargets(null, list);
    }

    public boolean isEmpty() {
        return characters.isEmpty() && dice.isEmpty();
    }
}
