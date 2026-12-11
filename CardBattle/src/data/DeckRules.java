package data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 玩家組牌規則：固定 12 張、同名卡最多 3 張、只能放已解鎖的卡（已解鎖的卡不限庫存張數，可重複放入）。 */
public final class DeckRules {

    public static final int DECK_SIZE = 12;
    public static final int MAX_SAME_NAME = 3;

    private DeckRules() {
    }

    /** 回傳違反規則的說明；空清單代表合法。 */
    public static List<String> validate(List<String> deckCardIds, Set<String> unlockedCardIds, GameData data) {
        List<String> problems = new ArrayList<>();
        if (deckCardIds.size() != DECK_SIZE) {
            problems.add("牌組必須剛好 " + DECK_SIZE + " 張（目前 " + deckCardIds.size() + " 張）");
        }
        Map<String, Integer> perName = new HashMap<>();
        for (String id : deckCardIds) {
            CardDef def = data.card(id);
            if (def == null) {
                problems.add("不存在的卡牌 id：" + id);
                continue;
            }
            if (!unlockedCardIds.contains(id)) {
                problems.add("尚未解鎖的卡牌：" + def.name() + "（" + id + "）");
            }
            perName.merge(def.name(), 1, Integer::sum);
        }
        perName.forEach((name, count) -> {
            if (count > MAX_SAME_NAME) {
                problems.add("同名卡「" + name + "」最多 " + MAX_SAME_NAME + " 張（目前 " + count + " 張）");
            }
        });
        return problems;
    }
}
