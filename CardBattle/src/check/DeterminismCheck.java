package check;

import battle.AutoCommandSource;
import battle.BattleContext;
import battle.BattleLogger;
import battle.BattleResult;
import battle.CommandSource;
import battle.Replay;
import battle.ReplayCommandSource;
import battle.ReplayRecorder;
import data.BattleSetup;
import data.DataLoader;
import data.GameData;
import data.GameVersion;
import data.LevelDef;
import data.PartyMember;
import entity.GameCharacter;
import entity.SpeedDice;
import entity.StatusType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 確定性檢查（無螢幕、不涉及網路）。
 *  1. 4 個關卡 × 10 個 seed：用 AutoCommandSource + ReplayRecorder 對戰，再用全新物件、同一 seed、只餵入每回合的最終配置
 *     （ReplayCommandSource + 嚴格模式）重播 -> 勝負、回合數、每回合「交鋒結算」之後的紀錄完全一致，指令剛好用完。
 *  2. 含反悔步驟（先配置 -> 取消 -> 改配）的錄製，重播後一樣一致。
 *  3. 同一 seed 跑兩次 run()，完整紀錄完全相同。
 *  4. 同一 seed 以「有記錄」與 BattleLogger.NONE 各打一次：勝負、回合數、每個角色最後的 HP 與狀態完全相同
 *     （不記錄時會跳過組訊息字串，這一項確認跳過的部分沒有影響戰鬥）。
 *  5. 掃描 battle / entity / effect / strategy 原始碼裡的禁用 API。
 * 執行: java -cp out check.DeterminismCheck
 */
public class DeterminismCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    /** 一場戰鬥的結果。 */
    record Run(BattleResult result, int turns, List<String> log, Replay replay, boolean exhausted) {
    }

    /** 用固定 seed 打一場；source 由 sourceFactory 依 ctx 建立前的資訊產生。 */
    static Run play(GameData data, LevelDef level, List<PartyMember> party, long seed, CommandSource source, boolean strict) {
        BattleSetup setup = data.createBattle(level, party);
        List<String> log = new ArrayList<>();
        ReplayRecorder recorder = new ReplayRecorder(source);
        BattleContext ctx = new BattleContext(setup.allies(), setup.enemies(), setup.laterWaves(), log::add,
                new Random(seed), recorder);
        ctx.setStrictCommands(strict);
        BattleResult r = ctx.run();
        boolean exhausted = !(source instanceof ReplayCommandSource rcs) || rcs.isExhausted();
        return new Run(r, ctx.getTurn(), log, recorder.toReplay(seed, data.fingerprint(), GameVersion.RULES_VERSION), exhausted);
    }

    /** 每回合「交鋒結算」之後到下一個「==========」標題之前的紀錄（排除選牌階段的盤面與指令回顯）。 */
    static List<String> clashSegments(List<String> log) {
        List<String> out = new ArrayList<>();
        boolean in = false;
        for (String line : log) {
            if (line.startsWith("---------- 交鋒結算")) {
                in = true;
            } else if (line.startsWith("==========")) {
                in = false;
            }
            if (in) {
                out.add(line);
            }
        }
        return out;
    }

    /** 每回合開頭先「配置 -> 取消」一次（反悔），之後交給 AutoCommandSource。 */
    static final class RegretSource implements CommandSource {
        private final AutoCommandSource auto;
        private int regretTurn = -1;
        private String pendingCancel;
        int regrets;

        RegretSource(Random random) {
            this.auto = new AutoCommandSource(random);
        }

        @Override
        public Optional<String> nextCommand(BattleContext ctx) {
            if (pendingCancel != null) {
                String c = pendingCancel;
                pendingCancel = null;
                return Optional.of(c);
            }
            if (regretTurn != ctx.getTurn()) {
                regretTurn = ctx.getTurn();
                List<SpeedDice> mine = ctx.aliveDice(ctx.getAllies());
                List<SpeedDice> theirs = ctx.aliveDice(ctx.getEnemies());
                if (!mine.isEmpty() && !theirs.isEmpty()) {
                    SpeedDice d = mine.get(mine.size() - 1);
                    GameCharacter owner = d.getOwner();
                    for (int i = 0; i < owner.getHand().size(); i++) {
                        if (owner.getHand().get(i).getCost() <= owner.getCost()) {
                            String ref = owner.getName() + "." + d.getLabel();
                            pendingCancel = "cancel " + ref;
                            regrets++;
                            SpeedDice t = theirs.get(theirs.size() - 1);
                            return Optional.of("set " + ref + " " + (i + 1) + " " + t.getOwner().getName() + "." + t.getLabel());
                        }
                    }
                }
            }
            return auto.nextCommand(ctx);
        }
    }

    public static void main(String[] args) throws IOException {
        checker = new Checker("DeterminismCheck", args);
        GameData data = DataLoader.load(TestEnv.TEST_DATA);
        List<PartyMember> party = data.partySnapshot(data.newPlayerSave(new Random(1)));
        replayConsistency(data, party);
        regretSteps(data, party);
        sameSeedTwice(data, party);
        loggedVsSilent(data, party);
        forbiddenApis();

        System.exit(checker.finish());
    }

    static void replayConsistency(GameData data, List<PartyMember> party) {
        checker.section("[錄製 -> 全新物件重播：4 關 x 10 個 seed]");
        int total = 0;
        int same = 0;
        int wins = 0;
        int maxTurns = 0;
        long started = System.nanoTime();
        List<String> problems = new ArrayList<>();
        for (LevelDef level : data.levels().subList(0, Math.min(4, data.levels().size()))) {
            for (long seed = 1; seed <= 10; seed++) {
                total++;
                Run live = play(data, level, party, seed, new AutoCommandSource(new Random(seed * 31 + 7)), false);
                Run replay;
                try {
                    replay = play(data, level, party, seed, new ReplayCommandSource(live.replay()), true);
                } catch (RuntimeException e) {
                    problems.add(level.id() + " seed " + seed + "：重播丟出 " + e);
                    continue;
                }
                boolean ok = live.result() == replay.result() && live.turns() == replay.turns()
                        && live.replay().turnCount() == live.turns() && replay.exhausted()
                        && clashSegments(live.log()).equals(clashSegments(replay.log()))
                        && replay.log().stream().noneMatch(l -> l.startsWith("[錯誤]"));
                if (ok) {
                    same++;
                } else {
                    problems.add(level.id() + " seed " + seed);
                }
                if (live.result() == BattleResult.PLAYER_WIN) {
                    wins++;
                }
                maxTurns = Math.max(maxTurns, live.turns());
            }
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        check(same == total, "勝負、回合數、交鋒紀錄完全一致：" + same + "/" + total + "（我方勝 " + wins + " 場、最長 "
                + maxTurns + " 回合、共 " + ms + " ms）" + (problems.isEmpty() ? "" : "  不一致：" + problems));
        check(total == 40, "（樣本數 40 場）");
    }

    /** 戰鬥結束時每個角色的狀態：名稱、HP、各種狀態的層數（本回合與下回合）。 */
    static List<String> finalStates(BattleContext ctx) {
        List<String> out = new ArrayList<>();
        for (GameCharacter c : ctx.allCharacters()) {
            StringBuilder sb = new StringBuilder(c.getName() + " HP " + c.getHp() + "/" + c.getMaxHp());
            for (StatusType t : StatusType.values()) {
                sb.append(' ').append(t.name()).append(' ').append(c.getStatus(t)).append('/').append(c.getPendingStatus(t));
            }
            out.add(sb.toString());
        }
        return out;
    }

    static void loggedVsSilent(GameData data, List<PartyMember> party) {
        checker.section("[有記錄與 BattleLogger.NONE：4 關 x 10 個 seed]");
        int total = 0;
        int sameResult = 0;
        int sameTurns = 0;
        int sameStates = 0;
        List<String> problems = new ArrayList<>();
        for (LevelDef level : data.levels().subList(0, Math.min(4, data.levels().size()))) {
            for (long seed = 1; seed <= 10; seed++) {
                total++;
                BattleSetup a = data.createBattle(level, party);
                List<String> log = new ArrayList<>();
                BattleContext logged = new BattleContext(a.allies(), a.enemies(), a.laterWaves(), log::add,
                        new Random(seed), new AutoCommandSource(new Random(seed * 31 + 7)));
                BattleResult loggedResult = logged.run();
                BattleSetup b = data.createBattle(level, party);
                BattleContext silent = new BattleContext(b.allies(), b.enemies(), b.laterWaves(), BattleLogger.NONE,
                        new Random(seed), new AutoCommandSource(new Random(seed * 31 + 7)));
                BattleResult silentResult = silent.run();
                if (loggedResult == silentResult) {
                    sameResult++;
                } else {
                    problems.add(level.id() + " seed " + seed + " 勝負");
                }
                if (logged.getTurn() == silent.getTurn()) {
                    sameTurns++;
                } else {
                    problems.add(level.id() + " seed " + seed + " 回合數");
                }
                if (finalStates(logged).equals(finalStates(silent))) {
                    sameStates++;
                } else {
                    problems.add(level.id() + " seed " + seed + " 角色狀態");
                }
            }
        }
        String detail = problems.isEmpty() ? "" : "  不一致：" + problems;
        check(sameResult == total, "勝負相同：" + sameResult + "/" + total + detail);
        check(sameTurns == total, "回合數相同：" + sameTurns + "/" + total);
        check(sameStates == total, "每個角色最後的 HP 與狀態相同：" + sameStates + "/" + total);
        check(total == 40, "（樣本數 40 場）");
    }

    static void regretSteps(GameData data, List<PartyMember> party) {
        checker.section("[含反悔步驟（先配置 -> 取消 -> 改配）的錄製]");
        int ok = 0;
        int withRegret = 0;
        LevelDef level = data.levels().get(Math.min(3, data.levels().size() - 1));
        for (long seed = 1; seed <= 5; seed++) {
            RegretSource src = new RegretSource(new Random(seed));
            Run live = play(data, level, party, seed, src, false);
            if (src.regrets >= live.turns() / 2 && src.regrets > 0) {
                withRegret++;
            }
            Run replay = play(data, level, party, seed, new ReplayCommandSource(live.replay()), true);
            if (live.result() == replay.result() && live.turns() == replay.turns() && replay.exhausted()
                    && clashSegments(live.log()).equals(clashSegments(replay.log()))) {
                ok++;
            }
        }
        check(withRegret == 5, "（前提）5 場錄製都真的出現了反悔步驟（至少一半的回合先配置再取消）");
        check(ok == 5, "5 場含反悔步驟的錄製，重播後一致：" + ok + "/5");
        long recordedCancels = 0;
        Run sample = play(data, level, party, 1, new RegretSource(new Random(1)), false);
        for (List<battle.ReplayStep> turn : sample.replay().turns()) {
            recordedCancels += turn.stream().filter(s -> s.handIndex() < 1).count();
        }
        check(recordedCancels == 0 && sample.replay().turns().stream().allMatch(t -> t.stream().map(battle.ReplayStep::die).distinct().count() == t.size()),
                "重播只記最終配置：每回合每顆骰子最多一筆，沒有取消步驟");
    }

    static void sameSeedTwice(GameData data, List<PartyMember> party) {
        checker.section("[同一 seed 跑兩次 run()]");
        LevelDef level = data.levels().get(data.levels().size() - 1);
        Run a = play(data, level, party, 42, new AutoCommandSource(new Random(99)), false);
        Run b = play(data, level, party, 42, new AutoCommandSource(new Random(99)), false);
        check(a.log().equals(b.log()) && a.log().size() > 50, "完整戰鬥紀錄完全相同（" + a.log().size() + " 行）");
    }

    // ---------------------------------------------------------------- 禁用 API 掃描
    private static final List<String> SCANNED = List.of("battle", "entity", "effect", "strategy");

    /** 白名單：檔名 -> 允許出現的禁用寫法（附理由）。 */
    private static final List<String[]> ALLOWED = List.of(
            new String[]{"entity/GameCharacter.java", "new Random()", "角色的預設亂數欄位；正式戰鬥一定會被 BattleContext.useRandom 覆蓋"},
            new String[]{"battle/ClashState.java", "new IdentityHashMap", "runs：只用 get / computeIfAbsent 查詢，從不走訪"},
            new String[]{"battle/ModifierBoard.java", "new IdentityHashMap", "修正表：只用 get / put 查詢，從不走訪"});

    static void forbiddenApis() throws IOException {
        checker.section("[確定性守則：禁用 API 掃描（battle / entity / effect / strategy）]");
        Pattern banned = Pattern.compile("Math\\.random\\(|new Random\\(\\)|new java\\.util\\.Random\\(\\)|System\\.currentTimeMillis\\("
                + "|System\\.nanoTime\\(|ThreadLocalRandom|new HashMap|new HashSet|new IdentityHashMap|new java\\.util\\.HashMap|new java\\.util\\.HashSet");
        Pattern iterate = Pattern.compile("(?<![A-Z]\\w{0,40})\\.(keySet|entrySet|values)\\(\\)");
        Path src = Path.of("src");
        List<String> hits = new ArrayList<>();
        int files = 0;
        for (String pkg : SCANNED) {
            try (Stream<Path> s = Files.walk(src.resolve(pkg))) {
                for (Path f : s.filter(p -> p.toString().endsWith(".java")).toList()) {
                    files++;
                    String rel = src.relativize(f).toString().replace('\\', '/');
                    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                    boolean whitelistedMap = false;
                    for (int i = 0; i < lines.size(); i++) {
                        String code = stripComment(lines.get(i));
                        Matcher m = banned.matcher(code);
                        while (m.find()) {
                            String what = m.group();
                            boolean ok = false;
                            for (String[] a : ALLOWED) {
                                if (a[0].equals(rel) && what.startsWith(a[1].replace("()", ""))) {
                                    ok = true;
                                    whitelistedMap |= what.contains("Map");
                                }
                            }
                            if (!ok) {
                                hits.add(rel + ":" + (i + 1) + " " + what);
                            }
                        }
                    }
                    if (whitelistedMap) {         // 白名單中的雜湊表：檔案裡不可以走訪任何 Map（keySet / entrySet / values）
                        for (int i = 0; i < lines.size(); i++) {
                            Matcher m = iterate.matcher(stripComment(lines.get(i)));
                            if (m.find()) {
                                hits.add(rel + ":" + (i + 1) + " 走訪雜湊表 " + m.group());
                            }
                        }
                    }
                }
            }
        }
        check(files > 30 && hits.isEmpty(), "掃描 " + files + " 個檔案，沒有禁用 API（白名單 " + ALLOWED.size() + " 項）"
                + (hits.isEmpty() ? "" : "  違規：" + hits));
        // 自我測試：掃描器真的抓得到
        check(banned.matcher("int x = (int) (Math.random() * 6);").find() && banned.matcher("Map m = new HashMap<>();").find()
                && iterate.matcher("for (var e : runs.entrySet())").find() && !iterate.matcher("StatusType.values()").find(),
                "（掃描器自我測試：Math.random / new HashMap / 走訪雜湊表抓得到，列舉的 values() 不誤判）");
    }

    private static String stripComment(String line) {
        int i = line.indexOf("//");
        String s = i >= 0 ? line.substring(0, i) : line;
        String t = s.trim();
        return t.startsWith("*") || t.startsWith("/*") ? "" : s;
    }
}
