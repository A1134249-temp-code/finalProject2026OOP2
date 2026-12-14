package battle;

import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/** 狀態模式的 Context（戰鬥管理器）：以兩個陣營的角色清單管理場上所有角色，並委派目前狀態處理流程。 */
public class BattleContext {

    private final List<GameCharacter> allies;     // 我方陣營（由玩家操作）
    private List<GameCharacter> enemies;          // 目前這一波的敵方陣營（由 AI 操作）
    private final List<List<GameCharacter>> waveList;   // 全部波次（第 1 波在最前面）
    private int waveIndex = 1;                    // 目前是第幾波（從 1 開始）
    private final BattleLogger logger;
    private final Random random;
    private final CommandSource commandSource;

    private BattleState state = new PrepareState();
    private int turn = 1;
    private int assignSeq = 0;
    private List<String> targetingEvents = List.of();
    private BattleResult result;
    private boolean strictCommands;

    public BattleContext(List<GameCharacter> allies, List<GameCharacter> enemies, BattleLogger logger,
                         Random random, CommandSource commandSource) {
        this(allies, enemies, List.of(), logger, random, commandSource);
    }

    /** 多波次戰鬥：enemies = 第 1 波，laterWaves = 之後的各波（依序登場）。 */
    public BattleContext(List<GameCharacter> allies, List<GameCharacter> enemies, List<List<GameCharacter>> laterWaves,
                         BattleLogger logger, Random random, CommandSource commandSource) {
        this.allies = List.copyOf(allies);
        this.enemies = List.copyOf(enemies);
        List<List<GameCharacter>> all = new ArrayList<>();
        all.add(this.enemies);
        for (List<GameCharacter> wave : laterWaves) {
            all.add(List.copyOf(wave));
        }
        this.waveList = List.copyOf(all);
        this.logger = logger;
        this.random = random;
        this.commandSource = commandSource;
        for (GameCharacter c : this.allies) {
            c.useRandom(random);
            c.useEventLog(this::log);
        }
        for (List<GameCharacter> wave : waveList) {          // 之後才登場的敵人也先接好亂數與事件紀錄
            for (GameCharacter c : wave) {
                c.useRandom(random);
                c.useEventLog(this::log);
            }
        }
    }

    /** 嚴格模式（重播驗證用）：指令不合法時直接丟 ReplayRejectedException("replay_illegal")，而不是印「[錯誤]」繼續。 */
    public void setStrictCommands(boolean strict) {
        this.strictCommands = strict;
    }

    /** logger 是否會輸出；false 時可以跳過組訊息字串（BattleLogger.NONE）。 */
    public boolean isLogging() {
        return logger.enabled();
    }

    /** SelectionState 遇到不合法指令時呼叫：嚴格模式（重播驗證）丟出 replay_illegal，一般模式寫一行 [錯誤]。 */
    public void reportCommandError(String message) {
        if (strictCommands) {
            throw new ReplayRejectedException("replay_illegal", "第 " + turn + " 回合：" + message);
        }
        log("[錯誤] " + message);
    }

    /** 跑完整場戰鬥直到分出結果。 */
    public BattleResult run() {
        log("========== 戰鬥開始：" + names(allies) + " VS " + names(enemies) + " ==========");
        if (waveList.size() > 1) {
            log("=== 第 1 波敵人登場（共 " + waveList.size() + " 波）===");
        }
        while (!isFinished()) {
            state.handle(this);
        }
        log("");
        log("========== 戰鬥結束：" + describeResult() + " ==========");
        return result;
    }

    private String names(List<GameCharacter> side) {
        return side.stream().map(GameCharacter::getName).collect(Collectors.joining("、"));
    }

    private String describeResult() {
        return switch (result) {
            case PLAYER_WIN -> "我方陣營獲勝！";
            case ENEMY_WIN -> "敵方陣營獲勝！";
        };
    }

    // ---- 狀態切換 ----
    public void setState(BattleState next) {
        if (logger.enabled()) {
            logger.log("  >> 進入階段: " + next.getName());
        }
        this.state = next;
    }

    public void finish(BattleResult result) {
        this.result = result;
    }

    public boolean isFinished() {
        return result != null;
    }

    // ---- 角色查詢 ----
    public List<GameCharacter> allCharacters() {
        List<GameCharacter> all = new ArrayList<>(allies);
        all.addAll(enemies);
        return all;
    }

    public boolean isAlly(GameCharacter c) {
        return allies.contains(c);
    }

    public List<GameCharacter> aliveOf(List<GameCharacter> side) {
        return side.stream().filter(GameCharacter::isAlive).toList();
    }

    public boolean isSideDefeated(List<GameCharacter> side) {
        return side.stream().noneMatch(GameCharacter::isAlive);
    }

    /**
     * 依目前的存活情況判定勝負；尚未分出勝負回傳 null。
     *  - 我方全滅 -> 敵方獲勝（即使敵方同時也全滅，一律算我方敗北）
     *  - 我方至少 1 人存活、敵方全滅，且沒有下一波 -> 我方獲勝（還有下一波時尚未分出勝負，由 EndTurnState 換波）
     * 戰鬥沒有回合數上限，所以沒有「平手」。
     */
    public BattleResult evaluateResult() {
        if (isSideDefeated(allies)) {
            return BattleResult.ENEMY_WIN;
        }
        if (isSideDefeated(enemies) && !hasNextWave()) {
            return BattleResult.PLAYER_WIN;
        }
        return null;
    }

    // ---- 多波次 ----
    /** 總波次。 */
    public int getWaveCount() {
        return waveList.size();
    }

    /** 目前是第幾波（從 1 開始）。 */
    public int getWaveIndex() {
        return waveIndex;
    }

    public boolean hasNextWave() {
        return waveIndex < waveList.size();
    }

    /** 換下一波敵人登場；我方的 HP / Cost / 牌庫 / 狀態原封不動。 */
    public void advanceWave() {
        waveIndex++;
        enemies = waveList.get(waveIndex - 1);
        log("");
        log("=== 第 " + waveIndex + " 波敵人登場：" + names(enemies) + " ===");
    }

    /** 任一陣營全滅，戰鬥即結束。 */
    public boolean isBattleOver() {
        return isSideDefeated(allies) || isSideDefeated(enemies);
    }

    /** 該陣營所有「存活角色」的所有速度骰子。 */
    public List<SpeedDice> aliveDice(List<GameCharacter> side) {
        List<SpeedDice> dice = new ArrayList<>();
        for (GameCharacter c : side) {
            if (c.isAlive()) {
                dice.addAll(c.getSpeedDice());
            }
        }
        return dice;
    }

    /** 全場存活角色的所有速度骰子（我方在前、敵方在後，尚未排序）。 */
    public List<SpeedDice> globalDiceList() {
        List<SpeedDice> all = aliveDice(allies);
        all.addAll(aliveDice(enemies));
        return all;
    }

    // ---- 目標判定 ----
    /** 依目前的配置重新計算所有骰子的實際目標。 */
    public void refreshTargeting() {
        targetingEvents = TargetingResolver.resolve(aliveDice(allies), aliveDice(enemies), isLogging());
    }

    public List<String> getTargetingEvents() {
        return targetingEvents;
    }

    public int nextAssignSeq() {
        return ++assignSeq;
    }

    public void nextTurn() {
        turn++;
        assignSeq = 0;
        targetingEvents = List.of();
    }

    public void log(String message) {
        logger.log(message);
    }

    public List<GameCharacter> getAllies() { return allies; }
    public List<GameCharacter> getEnemies() { return enemies; }
    public Random getRandom() { return random; }
    public int getTurn() { return turn; }
    /** 戰鬥結果；尚未結束時為 null。 */
    public BattleResult getResult() { return result; }
    public CommandSource getCommandSource() { return commandSource; }
    public BattleState getState() { return state; }
}
