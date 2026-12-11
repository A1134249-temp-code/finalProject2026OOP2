package check;

import battle.AutoCommandSource;
import battle.BattleContext;
import data.DataLoader;
import data.GameData;
import data.JsonFiles;
import entity.CharacterStats;
import entity.DummyEnemy;
import entity.GameCharacter;
import entity.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 產生「基準戰鬥紀錄」resources/test/golden_battle.log 的工具（不在 run_checks.ps1 中執行）。
 * EffectCheck 以同樣的固定戰鬥重跑一次，逐行和基準紀錄比較，確認戰鬥規則沒有被意外改變。
 *
 *  - 卡牌：專案的 cards.json，再加上 4 張「舊格式 effectIds」的模擬 for_test 卡
 *    （每顆骰子都掛 strength_on_clash_win 與 draw_on_hit），同時驗證舊格式的自動轉換。
 *  - 雙方牌組集中使用 4 張正式特效卡（掠奪斬、放血刺、調息架勢、蓄力斬）與 for_test 卡，並混入閃避 / 反擊骰卡。
 *  - 固定 seed，由 AutoCommandSource 自動配置，整場打完。
 *
 * 只有在刻意改變戰鬥規則、而且同時把 GameVersion.RULES_VERSION 加 1 時，才可以重新產生基準紀錄；
 * 其他時候基準紀錄不同，就代表規則被意外改變了。
 * 產生方式（專案根目錄）：java -cp out check.GoldenBattleLog resources/test/gamedata resources/test/golden_battle.log
 */
public final class GoldenBattleLog {

    static final long[] SEEDS = {1, 2, 3, 4, 5, 6, 7, 8};

    private static final List<String> HERO_DECK = List.of(
            "plunder_slash", "plunder_slash", "bleed_stab", "bleed_stab", "breath_stance", "breath_stance",
            "charge_slash", "charge_slash", "for_test1", "for_test2", "riposte_stance", "dodge_step");
    private static final List<String> MAGE_DECK = List.of(
            "for_test1", "for_test2", "for_test3", "for_test4", "for_test3", "for_test4",
            "bleed_stab", "charge_slash", "breath_stance", "plunder_slash", "counter_stance", "guard_block");
    private static final List<String> ENEMY_DECK = List.of(
            "charge_slash", "charge_slash", "bleed_stab", "bleed_stab", "plunder_slash", "plunder_slash",
            "for_test3", "for_test4", "breath_stance", "dodge_step", "riposte_stance", "heavy_strike");

    private GoldenBattleLog() {
    }

    /** 暫存資料夾：專案的三個定義檔 + 4 張舊格式 for_test 卡。 */
    @SuppressWarnings("unchecked")
    static Path prepareDataDir(Path realData) throws IOException {
        return prepareDataDir(realData, realData.resolve("cards.json"));
    }

    /** cardsFile：要使用的 cards.json（例如 resources/test/legacy_effect_cards.json）。 */
    @SuppressWarnings("unchecked")
    static Path prepareDataDir(Path realData, Path cardsFile) throws IOException {
        Path dir = Files.createTempDirectory("cb-golden");
        for (String name : List.of("characters.json", "levels.json")) {
            Files.copy(realData.resolve(name), dir.resolve(name));
        }
        Map<String, Object> root = (Map<String, Object>) JsonFiles.read(cardsFile);
        List<Object> cards = new ArrayList<>((List<Object>) root.get("cards"));
        cards.add(forTest("for_test1", 1, die("SLASH", 2, 5), die("SLASH", 2, 4)));
        cards.add(forTest("for_test2", 2, die("PIERCE", 3, 6)));
        cards.add(forTest("for_test3", 1, die("BLUNT", 2, 4), die("GUARD", 2, 5)));
        cards.add(forTest("for_test4", 2, die("EVADE", 3, 6), die("SLASH", 2, 4)));
        Map<String, Object> out = new LinkedHashMap<>(root);
        out.put("cards", cards);
        JsonFiles.write(dir.resolve("cards.json"), out);
        return dir;
    }

    private static Map<String, Object> forTest(String id, int cost, Map<String, Object>... dice) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", id);
        m.put("cost", cost);
        m.put("iconPath", "");
        m.put("dice", List.of(dice));
        return m;
    }

    private static Map<String, Object> die(String type, int min, int max) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("min", min);
        m.put("max", max);
        m.put("effectIds", List.of("strength_on_clash_win", "draw_on_hit"));     // 舊格式
        return m;
    }

    /** 跑一場固定 seed 的戰鬥，回傳完整戰鬥紀錄。 */
    static String run(GameData data, long seed) {
        GameCharacter hero = new Player("勇者", new CharacterStats(70, 6, 4, 2, 3, 1, 8));
        GameCharacter mage = new Player("術士", new CharacterStats(60, 6, 4, 2, 2, 2, 7));
        GameCharacter e1 = new DummyEnemy("木偶A", new CharacterStats(75, 6, 4, 2, 3, 1, 8));
        GameCharacter e2 = new DummyEnemy("木偶B", new CharacterStats(65, 6, 4, 2, 2, 2, 7));
        hero.setDeck(data.createDeck(HERO_DECK));
        mage.setDeck(data.createDeck(MAGE_DECK));
        e1.setDeck(data.createDeck(ENEMY_DECK));
        e2.setDeck(data.createDeck(MAGE_DECK));
        StringBuilder log = new StringBuilder();
        BattleContext ctx = new BattleContext(List.of(hero, mage), List.of(e1, e2),
                line -> log.append(line).append('\n'), new Random(seed), new AutoCommandSource(new Random(seed * 31 + 7)));
        ctx.run();
        return log.toString();
    }

    static String runAll(Path realData) throws IOException {
        return runAll(realData, realData.resolve("cards.json"));
    }

    static String runAll(Path realData, Path cardsFile) throws IOException {
        GameData data = DataLoader.load(prepareDataDir(realData, cardsFile));
        StringBuilder all = new StringBuilder();
        for (long seed : SEEDS) {
            all.append("################ seed ").append(seed).append(" ################\n");
            all.append(run(data, seed));
        }
        return all.toString();
    }

    public static void main(String[] args) throws IOException {
        Path realData = Path.of(args.length > 0 ? args[0] : "resources/test/gamedata");
        String text = runAll(realData);
        if (args.length > 1) {
            Files.writeString(Path.of(args[1]), text, StandardCharsets.UTF_8);
            System.out.println("寫入 " + args[1] + "（" + text.lines().count() + " 行）");
        } else {
            System.out.print(text);
        }
    }
}
