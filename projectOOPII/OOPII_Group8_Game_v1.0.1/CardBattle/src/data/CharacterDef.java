package data;

import entity.CharacterStats;
import strategy.DamageType;

import java.util.List;

/**
 * characters.json 中的一個角色 / 敵人模板定義（純資料）。
 * faction 由載入時所在的陣列（players / enemies）決定；deckCardIds 只有敵方有值（我方為空清單，改用共用的 defaultDeck）。
 */
public record CharacterDef(String id, String name, Faction faction, int hp, int speedMin, int speedMax,
                           int diceCount, double slashRes, double pierceRes, double bluntRes,
                           int maxCost, int startCost, int costRegen,
                           String iconPath, List<String> deckCardIds) {

    public enum Faction { PLAYER, ENEMY }

    public CharacterStats toStats() {
        return new CharacterStats(hp, maxCost, startCost, costRegen, diceCount, speedMin, speedMax);
    }

    public double resistance(DamageType type) {
        return switch (type) {
            case SLASH -> slashRes;
            case PIERCE -> pierceRes;
            case BLUNT -> bluntRes;
            case GUARD, EVADE -> 1.0;
        };
    }
}
