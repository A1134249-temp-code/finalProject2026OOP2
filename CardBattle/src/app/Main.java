package app;

import battle.AutoCommandSource;
import battle.BattleContext;
import battle.BattleLogger;
import battle.CommandSource;
import battle.ConsoleCommandSource;
import data.BattleSetup;
import data.DataException;
import data.DataLoader;
import data.GameData;
import data.LevelDef;
import data.PlayerSave;

import java.nio.file.Path;
import java.util.Random;
import java.util.Scanner;

/**
 * Console 版戰鬥測試入口。角色、牌組、關卡全部由 resources/data/ 的 JSON 載入（DataLoader）。
 * 參數：--auto 讓我方自動配置　--seed=123 固定亂數種子　--level=level_1 指定關卡（預設第一關）。
 */
public class Main {

    public static void main(String[] args) {
        boolean auto = false;
        long seed = System.nanoTime();
        String levelId = null;
        for (String arg : args) {
            if (arg.equals("--auto")) {
                auto = true;
            } else if (arg.startsWith("--seed=")) {
                seed = Long.parseLong(arg.substring("--seed=".length()));
            } else if (arg.startsWith("--level=")) {
                levelId = arg.substring("--level=".length());
            }
        }

        BattleSetup setup;
        try {
            Path dir = DataLoader.defaultClientDataDir();
            GameData data = DataLoader.load(dir);
            DataLoader.LoadedSave loaded = DataLoader.loadSave(data, dir);
            loaded.warnings().forEach(w -> System.err.println("[存檔警告] " + w));
            LevelDef level = levelId == null ? data.levels().get(0) : data.level(levelId);
            if (level == null) {
                throw new DataException("找不到關卡 \"" + levelId + "\"");
            }
            PlayerSave save = loaded.save();
            setup = data.createBattle(level, save);
        } catch (DataException e) {
            System.err.println("[資料錯誤] " + e.getMessage());
            System.exit(1);
            return;
        }

        CommandSource source = auto
                ? new AutoCommandSource(new Random(seed + 1))
                : new ConsoleCommandSource(new Scanner(System.in));

        new BattleContext(setup.allies(), setup.enemies(), setup.laterWaves(), BattleLogger.CONSOLE, new Random(seed), source).run();
    }
}
