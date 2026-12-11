package entity;

/** 骰子領域對象的篩選：全部 / 只限進攻骰 / 只限防禦型（防禦 + 閃避）。 */
public enum DiceFilter {
    ANY(""),
    ATTACK("限進攻骰"),
    DEFENSE("限防禦型");

    private final String displayName;

    DiceFilter(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() { return displayName; }

    public boolean matches(CombatDice dice) {
        return switch (this) {
            case ANY -> true;
            case ATTACK -> dice.isAttack();
            case DEFENSE -> dice.isDefense();
        };
    }
}
