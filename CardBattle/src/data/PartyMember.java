package data;

import java.util.List;

/**
 * 排行榜 / 個人紀錄中「出戰角色」的精簡紀錄：只存角色 id 與 12 張牌組（卡牌 id）。
 * 角色的固定數值（HP、速度、抗性、圖示）不重複存，顯示時以 {@link GameData#character(String)} 查詢。
 */
public record PartyMember(String characterId, List<String> deckCardIds) {

    public PartyMember {
        deckCardIds = List.copyOf(deckCardIds);
    }
}
