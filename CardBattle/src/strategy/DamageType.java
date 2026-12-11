package strategy;

/** 戰鬥骰子的屬性。GUARD（防禦）與 EVADE（閃避）屬於防禦型，不會主動造成傷害；斬 / 突 / 打是進攻型。 */
public enum DamageType {
    SLASH("斬擊", false),
    PIERCE("突刺", false),
    BLUNT("打擊", false),
    GUARD("防禦", true),
    EVADE("閃避", true);

    private final String displayName;
    private final boolean defense;

    DamageType(String displayName, boolean defense) {
        this.displayName = displayName;
        this.defense = defense;
    }

    public String getDisplayName() { return displayName; }

    public boolean isDefense() { return defense; }

    /** 進攻型（斬擊 / 突刺 / 打擊）。 */
    public boolean isAttack() { return !defense; }
}
