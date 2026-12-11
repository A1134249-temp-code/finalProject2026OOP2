package server;

import data.CardDef;
import data.CharacterDef;
import data.GameData;
import data.LeaderboardEntry;
import data.LevelDef;
import data.PartyMember;
import net.ServerRejectedException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 伺服器端進度驗證（在重播之前執行）：以這位玩家在伺服器榜單上的紀錄當作通關證明，
 * 用「這筆重播的資料版本」計算他可以挑戰的關卡、可以上陣的角色、可以放進牌組的卡。
 * <pre>
 * cleared      = leaderboard.clearedLevels(ownerId)   ← 不含這次上傳的關卡（已通關過的關卡重打時，本來就在裡面）
 * allowedChars = 初始角色 ∪ ⋃ rewardCharacterIds(l)，l ∈ cleared
 * allowedCards = starterCards ∪ ⋃ rewardCardIds(l)，l ∈ cleared
 * </pre>
 * 任一項不符 → progress_locked，訊息寫出具體原因。
 */
public final class ProgressionVerifier {

    private ProgressionVerifier() {
    }

    public static void check(GameData data, Set<String> cleared, LeaderboardEntry entry) throws ServerRejectedException {
        LevelDef level = data.level(entry.levelId());
        if (level == null) {
            throw new ServerRejectedException("invalid_score", "不存在的關卡：" + entry.levelId());
        }
        // 1. 前置條件（外層 AND、內層 OR）
        for (List<String> anyOf : level.prerequisiteGroups()) {
            if (anyOf.stream().noneMatch(cleared::contains)) {
                List<String> names = new ArrayList<>();
                for (String id : anyOf) {
                    names.add(levelName(data, id));
                }
                throw new ServerRejectedException("progress_locked",
                        "尚未通關 " + String.join(" 或 ", names) + "，無法上傳 " + level.name() + " 的成績");
            }
        }
        Set<String> allowedChars = data.allowedCharacters(cleared);
        Set<String> allowedCards = data.allowedCards(cleared);
        for (PartyMember m : entry.party()) {
            // 2. 角色
            CharacterDef c = data.character(m.characterId());
            String charName = c == null ? m.characterId() : c.name();
            if (!allowedChars.contains(m.characterId())) {
                LevelDef from = data.rewardLevelOf(m.characterId());
                throw new ServerRejectedException("progress_locked", from != null
                        ? "隊伍中的 " + charName + " 需要先通關 " + from.name()
                        : "隊伍中的 " + charName + " 不是玩家可以取得的角色");
            }
            // 3. 卡牌
            for (String cardId : m.deckCardIds()) {
                if (allowedCards.contains(cardId)) {
                    continue;
                }
                CardDef def = data.card(cardId);
                if (def != null && def.enemyOnly()) {
                    throw new ServerRejectedException("progress_locked", charName + " 的牌組中的 " + cardId + " 是敵方專用卡");
                }
                LevelDef from = rewardLevelOfCard(data, cardId);
                throw new ServerRejectedException("progress_locked", from != null
                        ? charName + " 的牌組中的 " + cardId + " 需要先通關 " + from.name()
                        : charName + " 的牌組中的 " + cardId + " 不是玩家可以取得的卡");
            }
        }
    }

    private static String levelName(GameData data, String id) {
        LevelDef l = data.level(id);
        return l == null ? id : l.name();
    }

    private static LevelDef rewardLevelOfCard(GameData data, String cardId) {
        for (LevelDef l : data.levels()) {
            if (l.rewardCardIds().contains(cardId)) {
                return l;
            }
        }
        return null;
    }
}
