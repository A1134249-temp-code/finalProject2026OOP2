package entity;

/** 寫入骰子修正的入口（由 battle.ModifierBoard 實作）。修正持續整個交鋒結算，該槽位之後每次擲骰都會套用。 */
public interface ModifierSink {
    void addPower(DiceSlot slot, int delta);
}
