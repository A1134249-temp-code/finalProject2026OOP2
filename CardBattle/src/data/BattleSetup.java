package data;

import entity.CharacterStats;
import entity.GameCharacter;

import java.util.List;
import java.util.Map;

/** 一場戰鬥開打所需的全部素材（enemies = 第 1 波，laterWaves = 之後各波）：雙方角色（牌組已裝好）、角色基礎數值、角色圖示路徑。 */
public record BattleSetup(String levelId, String levelName, List<GameCharacter> allies, List<GameCharacter> enemies,
                          Map<GameCharacter, CharacterStats> stats, Map<GameCharacter, String> iconPaths,
                          List<List<GameCharacter>> laterWaves) {

    /** 單波次戰鬥。 */
    public BattleSetup(String levelId, String levelName, List<GameCharacter> allies, List<GameCharacter> enemies,
                       Map<GameCharacter, CharacterStats> stats, Map<GameCharacter, String> iconPaths) {
        this(levelId, levelName, allies, enemies, stats, iconPaths, List.of());
    }

    /** 總波次（第 1 波 + 之後的波次）。 */
    public int waveCount() {
        return 1 + laterWaves.size();
    }
}
