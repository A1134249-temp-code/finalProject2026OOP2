package server;

import data.CardDef;
import data.CharacterDef;
import data.DeckRules;
import data.GameData;
import data.LeaderboardEntry;
import data.PartyMember;
import data.PlayerSave;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 成績驗證（防亂傳）：Server 不信任 Client。關卡必須存在、回合數要在合理範圍，
 * 隊伍必須是 1~4 位 PLAYER 陣營的角色、不可重複（不要求涵蓋全部可控角色），且每副牌組都符合組牌規則（12 張、同名最多 3 張、卡牌存在）。
 * 合法時回傳 null，否則回傳原因。
 */
public final class ScoreValidator {

    /** 與重播的回合上限一致；正常通關遠低於此，超過即視為偽造。 */
    public static final int MAX_TURNS = 200;

    private final GameData data;
    private final Set<String> allCards;

    public ScoreValidator(GameData data) {
        this.data = data;
        this.allCards = data.cards().stream().map(CardDef::id).collect(Collectors.toSet());
    }

    public String check(LeaderboardEntry e) {
        if (data.level(e.levelId()) == null) {
            return "不存在的關卡：" + e.levelId();
        }
        if (e.turns() < 1 || e.turns() > MAX_TURNS) {
            return "回合數必須在 1~" + MAX_TURNS + " 之間";
        }
        int size = e.party().size();
        if (size < PlayerSave.MIN_PARTY || size > PlayerSave.MAX_PARTY) {
            return "上陣人數必須是 " + PlayerSave.MIN_PARTY + "~" + PlayerSave.MAX_PARTY + " 人（目前 " + size + " 人）";
        }
        Set<String> seen = new HashSet<>();
        for (PartyMember m : e.party()) {
            CharacterDef def = data.character(m.characterId());
            if (def == null || def.faction() != CharacterDef.Faction.PLAYER) {
                return "隊伍中有不是我方可控角色（PLAYER 陣營）的成員：" + m.characterId();
            }
            if (!seen.add(m.characterId())) {
                return "隊伍中角色重複：" + m.characterId();
            }
            var problems = DeckRules.validate(m.deckCardIds(), allCards, data);
            if (!problems.isEmpty()) {
                return "角色 " + m.characterId() + " 的牌組不合法：" + String.join("；", problems);
            }
        }
        return null;
    }
}
