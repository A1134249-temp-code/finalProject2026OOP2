package gui.controller;

import gui.view.ClashScript;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 Model 在 ClashState 輸出的戰鬥紀錄，解析成動畫用的 {@link ClashScript}。
 *
 * 這是 GUI 與 Model「紀錄格式」之間唯一的耦合點，全部集中在這個類別；
 * check.ClashLogParserCheck 會拿真正的 ClashState 輸出來驗證，格式一旦改變就會被測出來。
 * 解析不到的行一律略過（最壞情況只是少演一段，不會讓程式出錯）。
 *
 * 認得的行（皆由 ClashState 產生）：
 *   [拼點] [勇者] P1(速6) 「放血刺」 <=> [木偶A] E1(速4) 「木偶揮擊」
 *   [單方面攻擊] [木偶A] E2(速4) 「木偶揮擊」 -> 勇者（P2 空載）
 *     [勇者] P1[突刺2~5] 擲出 3   vs   [木偶A] E1[斬擊2~5] 擲出 5
 *     [勇者] P1[斬擊2~4] 擲出 3，無人阻擋，直接命中。
 *     -> 平手，雙方骰子抵消。
 *     -> [木偶A] E1 獲勝，[勇者] P1 的該顆骰子損毀。
 *     -> [木偶A] E1 的斬擊 (骰子 5, 斬擊倍率 x1.00) 對 勇者 造成 5 點傷害，剩餘 HP 25/30
 *     -> ... (骰子 5, 斬擊倍率 x1.00, 被閃避) 對 勇者 造成 0 點傷害 ...   （閃避成功，標記 DODGE）
 *     ~ [木偶A] 流血發作，受到 4 點傷害，剩餘 HP 36/40（流血 4 -> 2）   （獨立的 BLEED Beat）
 *     反擊池迎擊：[勇者] 反擊池[斬擊3~3] 擲出 4  當作一般的拼點對手
 */
public final class ClashLogParser {

    private static final Pattern CLASH_HEADER = Pattern.compile(
            "^\\[拼點\\] \\[(.+?)\\] (\\S+?)\\(速\\d+\\) 「.*?」 <=> \\[(.+?)\\] (\\S+?)\\(速\\d+\\) 「.*?」");
    private static final Pattern ONE_SIDED_HEADER = Pattern.compile(
            "^\\[單方面攻擊\\] \\[(.+?)\\] (\\S+?)\\(速\\d+\\) 「.*?」 -> (.+?)（(\\S+) (?:無法應戰|空載)）");
    private static final Pattern CLASH_DICE = Pattern.compile(
            "^\\s+\\[(.+?)\\] (\\S+?)\\[(.+?)\\] 擲出 (\\d+)\\s+vs\\s+\\[(.+?)\\] (\\S+?)\\[(.+?)\\] 擲出 (\\d+)");
    private static final Pattern UNOPPOSED = Pattern.compile(
            "^\\s+\\[(.+?)\\] (\\S+?)\\[(.+?)\\] 擲出 (\\d+)，無人阻擋，直接命中。");
    private static final Pattern WINNER = Pattern.compile("^\\s+-> \\[(.+?)\\] (\\S+?) 獲勝，");
    private static final Pattern DAMAGE = Pattern.compile(
            "^\\s+-> \\[(.+?)\\] (\\S+?) 的.+? \\(骰子 \\d+, .*?\\) 對 (.+?) 造成 (\\d+) 點傷害，剩餘 HP (\\d+)/(\\d+)");

    private static final Pattern BLEED = Pattern.compile(
            "^\\s+~ \\[(.+?)\\] 流血發作，受到 (\\d+) 點傷害，剩餘 HP (\\d+)/(\\d+)");

    private ClashLogParser() {
    }

    private static final class BeatBuilder {
        final String ownerA;
        final int rollA;
        final String ownerB;
        final int rollB;
        String winner;
        boolean tie;
        String hitter;
        String victim;
        int damage;
        int hpAfter;
        int hpMax;
        String tag;

        final String diceA;
        final String diceB;

        BeatBuilder(String ownerA, String diceA, int rollA, String ownerB, String diceB, int rollB) {
            this.diceA = diceA;
            this.diceB = diceB;
            this.ownerA = ownerA;
            this.rollA = rollA;
            this.ownerB = ownerB;
            this.rollB = rollB;
        }

        ClashScript.Beat build() {
            return new ClashScript.Beat(ownerA, rollA, ownerB, rollB, winner, tie, hitter, victim, damage, hpAfter, hpMax,
                    diceA, diceB, tag);
        }
    }

    private static final class BlockBuilder {
        final boolean clash;
        final String key;
        final List<BeatBuilder> beats = new ArrayList<>();

        BlockBuilder(boolean clash, String key) {
            this.clash = clash;
            this.key = key;
        }

        ClashScript.Block build() {
            return new ClashScript.Block(clash, key, beats.stream().map(BeatBuilder::build).toList());
        }
    }

    public static ClashScript parse(List<String> lines) {
        List<ClashScript.Block> blocks = new ArrayList<>();
        BlockBuilder block = null;
        BeatBuilder beat = null;

        for (String line : lines) {
            Matcher m = CLASH_HEADER.matcher(line);
            if (m.find()) {
                flush(block, blocks);
                block = new BlockBuilder(true, "C|[" + m.group(1) + "] " + m.group(2) + "|[" + m.group(3) + "] " + m.group(4));
                beat = null;
                continue;
            }
            m = ONE_SIDED_HEADER.matcher(line);
            if (m.find()) {
                flush(block, blocks);
                block = new BlockBuilder(false, "S|[" + m.group(1) + "] " + m.group(2) + "|[" + m.group(3) + "] " + m.group(4));
                beat = null;
                continue;
            }
            if (line.startsWith("[")) {          // 例如「...的目標 X 已經倒下，行動取消。」：結束目前區塊
                flush(block, blocks);
                block = null;
                beat = null;
                continue;
            }
            if (block == null) {
                continue;
            }

            m = BLEED.matcher(line);
            if (m.find()) {                         // 流血發作：獨立的一個 Beat（自己打自己，沒有擲骰）
                BeatBuilder bleed = new BeatBuilder(m.group(1), null, -1, null, null, -1);
                bleed.tag = ClashScript.Beat.BLEED;
                bleed.hitter = m.group(1);
                bleed.victim = m.group(1);
                bleed.damage = Integer.parseInt(m.group(2));
                bleed.hpAfter = Integer.parseInt(m.group(3));
                bleed.hpMax = Integer.parseInt(m.group(4));
                block.beats.add(bleed);
                beat = null;
                continue;
            }
            m = CLASH_DICE.matcher(line);
            if (m.find()) {
                beat = new BeatBuilder(m.group(1), m.group(3), Integer.parseInt(m.group(4)),
                        m.group(5), m.group(7), Integer.parseInt(m.group(8)));
                block.beats.add(beat);
                continue;
            }
            m = UNOPPOSED.matcher(line);
            if (m.find()) {
                beat = new BeatBuilder(m.group(1), m.group(3), Integer.parseInt(m.group(4)), null, null, -1);
                block.beats.add(beat);
                continue;
            }
            if (beat == null) {
                continue;
            }
            // 只比對 ClashState 的判定行（「-> 平手」「-> 閃避與防禦型骰子互不構成傷害」），
            // 避免效果訊息（例如卡名或說明文字裡出現「平手」）誤觸
            if (line.contains("-> 平手") || line.contains("-> 閃避與防禦型骰子互不構成傷害")) {
                beat.tie = true;
                continue;
            }
            m = WINNER.matcher(line);
            if (m.find()) {
                beat.winner = m.group(1);
                continue;
            }
            m = DAMAGE.matcher(line);
            if (m.find()) {
                beat.hitter = m.group(1);
                beat.victim = m.group(3);
                beat.damage = Integer.parseInt(m.group(4));
                beat.hpAfter = Integer.parseInt(m.group(5));
                beat.hpMax = Integer.parseInt(m.group(6));
                if (line.contains(", 被閃避")) {
                    beat.tag = ClashScript.Beat.DODGE;
                }
            }
        }
        flush(block, blocks);
        return new ClashScript(List.copyOf(blocks));
    }

    private static void flush(BlockBuilder block, List<ClashScript.Block> blocks) {
        if (block != null) {
            blocks.add(block.build());
        }
    }
}
