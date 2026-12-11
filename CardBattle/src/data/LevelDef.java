package data;

import java.util.List;
import java.util.Set;

/**
 * levels.json 中的一個關卡定義（純資料）。
 *
 * 前置條件 (prerequisites) 的語意：「由若干個條件組成的 AND；每個條件可以是單一關卡，或一組『擇一』的關卡」。
 * JSON 寫法：
 *   []                          -> 沒有前置，一開始就能玩
 *   ["a"]                       -> 一對一：通關 a
 *   ["a", "b"]                  -> 多對一（且）：a 與 b 都要通關
 *   [["a", "b"]]                -> 多對一（或）：a 或 b 任一個通關即可
 *   ["a", ["b", "c"]]           -> a 必須通關，且 b、c 至少通關一個
 * 一對多 = 多個關卡的前置都寫同一個關卡；多對多 = 以上寫法自由組合。
 * 內部統一整理成 groups：外層 AND、內層 OR。
 *
 * 敵人：JSON 可寫 "enemies": [...]（單波次），或 "waves": [[...], [...]]（多波次，每個元素是一波的敵人陣容）；
 * 兩者都寫時以 waves 為準。內部統一成 waves（單波次 = 只有 1 波）。
 */
public record LevelDef(String id, String name, List<List<String>> prerequisiteGroups,
                       List<List<EnemyEntry>> waves, List<String> rewardCardIds, List<String> rewardCharacterIds) {

    public LevelDef {
        rewardCardIds = List.copyOf(rewardCardIds);
        rewardCharacterIds = rewardCharacterIds == null ? List.of() : List.copyOf(rewardCharacterIds);
    }

    /** 沒有角色獎勵的關卡。 */
    public LevelDef(String id, String name, List<List<String>> prerequisiteGroups,
                    List<List<EnemyEntry>> waves, List<String> rewardCardIds) {
        this(id, name, prerequisiteGroups, waves, rewardCardIds, List.of());
    }

    /** 每一波最多（也最少 1）的敵方人數上限。 */
    public static final int MAX_ENEMIES_PER_WAVE = 4;

    /** 第 1 波的敵人（單波次關卡就是全部敵人）。 */
    public List<EnemyEntry> enemies() {
        return waves.isEmpty() ? List.of() : waves.get(0);
    }

    public int waveCount() {
        return waves.size();
    }

    /** 敵方出戰的一個單位：引用哪個敵方角色、場上顯示名稱（牌組只寫在敵方角色上，關卡不覆寫牌組）。 */
    public record EnemyEntry(String characterId, String name) {
    }

    /** 已通關的關卡集合是否滿足所有前置條件。 */
    public boolean isUnlocked(Set<String> clearedLevels) {
        for (List<String> anyOf : prerequisiteGroups) {
            boolean satisfied = false;
            for (String id : anyOf) {
                if (clearedLevels.contains(id)) {
                    satisfied = true;
                    break;
                }
            }
            if (!satisfied) {
                return false;
            }
        }
        return true;
    }
}
