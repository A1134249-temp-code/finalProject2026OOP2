package check;

import battle.BattleContext;
import battle.ClashState;
import entity.Card;
import entity.CharacterStats;
import entity.CombatDice;
import entity.DummyEnemy;
import entity.GameCharacter;
import entity.Player;
import entity.SpeedDice;
import gui.controller.ClashLogParser;
import gui.controller.CombatLogRecorder;
import gui.view.ClashScript;
import strategy.DiceStrategy;
import strategy.DamageType;
import strategy.GuardStrategy;
import strategy.StandardAttackStrategy;

import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * 守護 GUI 動畫與 Model 戰鬥紀錄格式之間的約定：
 * 用「真正的 ClashState + 真正的 CombatLogRecorder」產生紀錄，再交給 ClashLogParser，檢查解析結果。
 * 執行: java -cp out check.ClashLogParserCheck
 */
public class ClashLogParserCheck {

    private static final DiceStrategy BLUNT = new StandardAttackStrategy(DamageType.BLUNT);
    private static final DiceStrategy GUARD = new GuardStrategy();
    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static Card card(DiceStrategy s, int... values) {
        CombatDice[] dice = new CombatDice[values.length];
        for (int i = 0; i < values.length; i++) {
            dice[i] = new CombatDice(values[i], values[i], s);
        }
        return new Card("測試", 0, List.of(dice));
    }

    /** 一個 1 對 1 的固定盤面，並能執行 ClashState 後取出解析結果。 */
    private static class Fight {
        final GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9));
        final GameCharacter dummy = new DummyEnemy("木偶", new CharacterStats(40, 5, 5, 2, 2, 1, 9));
        final SpeedDice p1 = hero.getSpeedDice().get(0);
        final SpeedDice e1 = dummy.getSpeedDice().get(0);
        private final CombatLogRecorder recorder = new CombatLogRecorder(m -> { });
        private final BattleContext ctx = new BattleContext(List.of(hero), List.of(dummy), recorder,
                new Random(1), c -> Optional.empty());

        ClashScript run() {
            ctx.refreshTargeting();
            new ClashState().handle(ctx);
            recorder.log("========== 第 2 回合 ==========");     // 讓記錄器收尾這一段
            return ClashLogParser.parse(recorder.latest().lines());
        }

        /** 同 run()，另外把這一段的原始紀錄行放進 out。 */
        ClashScript runCapture(List<String> out) {
            ctx.refreshTargeting();
            new ClashState().handle(ctx);
            recorder.log("========== 第 2 回合 ==========");
            out.addAll(recorder.latest().lines());
            return ClashLogParser.parse(recorder.latest().lines());
        }
    }

    public static void main(String[] args) {
        checker = new Checker("ClashLogParserCheck", args);
        clashWithDamage();
        unopposed();
        tie();
        guardWins();
        guardReduces();
        multiDice();
        evadeAndNeutral();
        bleedBeat();
        poolDuel();
        effectMessages();

        System.exit(checker.finish());
    }

    static void clashWithDamage() {
        checker.section("[拼點勝利並造成傷害]");
        Fight f = new Fight();
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        f.p1.assign(card(BLUNT, 5), f.e1, 1);
        ClashScript s = f.run();
        check(s.blocks().size() == 1 && s.blocks().get(0).clash(), "一個拼點區塊");
        check(s.blocks().get(0).key().equals("C|[勇者] P1|[木偶] E1"), "區塊識別 = " + s.blocks().get(0).key());
        ClashScript.Beat b = s.blocks().get(0).beats().get(0);
        check(b.ownerA().equals("勇者") && b.rollA() == 5 && b.ownerB().equals("木偶") && b.rollB() == 3, "擲骰 5 vs 3");
        check("勇者".equals(b.winner()) && !b.tie(), "勝方：勇者");
        check(b.hasHit() && b.hitter().equals("勇者") && b.victim().equals("木偶")
                && b.damage() == 5 && b.hpAfter() == 35 && b.hpMax() == 40, "傷害 5，木偶剩餘 HP 35/40");
        check(f.dummy.getHp() == b.hpAfter(), "解析出的剩餘血量 = Model 實際血量 (" + f.dummy.getHp() + ")");
    }

    static void unopposed() {
        checker.section("[單方面攻擊（空載骰子挨打）]");
        Fight f = new Fight();
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        ClashScript s = f.run();
        ClashScript.Block block = s.blocks().get(0);
        check(!block.clash() && block.key().equals("S|[木偶] E1|[勇者] P1"), "單方面區塊，識別 = " + block.key());
        ClashScript.Beat b = block.beats().get(0);
        check(b.ownerA().equals("木偶") && b.rollA() == 3 && !b.hasPair() && b.rollB() == -1, "只有攻擊者擲骰 3");
        check(b.hasHit() && b.hitter().equals("木偶") && b.victim().equals("勇者") && b.damage() == 3
                && b.hpAfter() == 27 && b.hpMax() == 30, "勇者受到 3 點，剩餘 HP 27/30");
        check(f.hero.getHp() == b.hpAfter(), "解析出的剩餘血量 = Model 實際血量 (" + f.hero.getHp() + ")");
    }

    static void tie() {
        checker.section("[平手]");
        Fight f = new Fight();
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 4), f.p1, 0);
        f.p1.assign(card(BLUNT, 4), f.e1, 1);
        ClashScript.Beat b = f.run().blocks().get(0).beats().get(0);
        check(b.tie() && b.winner() == null && !b.hasHit() && b.rollA() == 4 && b.rollB() == 4, "平手：4 vs 4，沒有傷害");
    }

    static void guardWins() {
        checker.section("[防禦骰獲勝]");
        Fight f = new Fight();
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        f.p1.assign(card(GUARD, 5), f.e1, 1);
        ClashScript.Beat b = f.run().blocks().get(0).beats().get(0);
        check("勇者".equals(b.winner()) && !b.hasHit(), "防禦 5 勝 3：勝方勇者，沒有傷害事件");
    }

    static void guardReduces() {
        checker.section("[攻擊贏過防禦，傷害被減免]");
        Fight f = new Fight();
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 8), f.p1, 0);
        f.p1.assign(card(GUARD, 5), f.e1, 1);
        ClashScript.Beat b = f.run().blocks().get(0).beats().get(0);
        check("木偶".equals(b.winner()) && b.hasHit() && b.damage() == 3 && b.hpAfter() == 27,
                "攻擊 8 贏防禦 5：傷害 3，勇者剩餘 27（紀錄中帶有「防禦減免」也能解析）");
    }

    static void multiDice() {
        checker.section("[一張卡多顆戰鬥骰子]");
        Fight f = new Fight();
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        f.p1.assign(card(BLUNT, 4, 4), f.e1, 1);          // 兩顆骰子 vs 一顆骰子
        ClashScript.Block block = f.run().blocks().get(0);
        check(block.beats().size() == 2, "兩個 Beat（第一顆拼點、第二顆無人阻擋）");
        ClashScript.Beat first = block.beats().get(0);
        ClashScript.Beat second = block.beats().get(1);
        check(first.hasPair() && first.damage() == 4 && first.hpAfter() == 36, "第一顆：拼點勝，木偶剩 36");
        check(!second.hasPair() && second.hasHit() && second.damage() == 4 && second.hpAfter() == 32, "第二顆：無人阻擋，木偶剩 32");
    }

    private static final DiceStrategy EVADE = new strategy.EvadeStrategy();

    static void evadeAndNeutral() {
        checker.section("[閃避：成功 / 與防禦互不構成傷害]");
        Fight f = new Fight();
        f.p1.setSpeed(6); f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3, 4), f.p1, 0);
        f.p1.assign(card(EVADE, 5), f.e1, 1);
        ClashScript.Block block = f.run().blocks().get(0);
        check(block.beats().size() == 2, "閃避重用：兩顆攻擊各一個 Beat");
        ClashScript.Beat b = block.beats().get(0);
        check(b.isDodge() && b.hasHit() && b.damage() == 0 && "木偶".equals(b.hitter()) && "勇者".equals(b.victim())
                && "勇者".equals(b.winner()), "閃避成功：DODGE 標記、攻擊方 -> 勇者 0 傷害，勝方勇者");
        check(block.beats().get(1).isDodge(), "閃避保留重用：第二顆也被閃避");
        check(f.hero.getHp() == 30, "勇者 HP 30");

        Fight n = new Fight();
        n.p1.setSpeed(6); n.e1.setSpeed(5);
        n.e1.assign(card(GUARD, 5), n.p1, 0);
        n.p1.assign(card(EVADE, 2), n.e1, 1);
        ClashScript.Beat nb = n.run().blocks().get(0).beats().get(0);
        check(nb.tie() && !nb.hasHit(), "閃避 vs 防禦：視為雙方消耗（無勝方、無傷害）");
    }

    static void bleedBeat() {
        checker.section("[流血發作]");
        Fight f = new Fight();
        f.dummy.addBleed(4);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        ClashScript.Block block = f.run().blocks().get(0);
        check(block.beats().size() == 2, "流血 Beat + 攻擊 Beat");
        ClashScript.Beat bleed = block.beats().get(0);
        check(bleed.isBleed() && bleed.victim().equals("木偶") && bleed.damage() == 4 && bleed.hpAfter() == 36 && !bleed.hasPair(),
                "流血發作：木偶受到 4 點，剩餘 36/40");
        check(block.beats().get(1).hitter().equals("木偶") && block.beats().get(1).hpAfter() == 27, "之後的攻擊照常解析");
    }

    static void poolDuel() {
        checker.section("[反擊池迎擊]");
        Fight f = new Fight();
        f.hero.addToCounterPool(new CombatDice(6, 6, BLUNT, List.of(), true));
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        ClashScript.Block block = f.run().blocks().get(0);
        ClashScript.Beat b = block.beats().get(0);
        check(b.hasPair() && "勇者".equals(b.ownerB()) && "勇者".equals(b.winner()) && b.hasHit()
                && b.hitter().equals("勇者") && b.victim().equals("木偶") && b.damage() == 6, "池頭反擊骰 6 勝 3：勇者反擊木偶 6 點");
    }

    // ================= 效果訊息與修正註記不影響解析 =================
    /** 在 ClashState 的紀錄中，紀錄器收到的每一行都會經過這個轉換（用來插入含「平手」的效果文字）。 */
    static void effectMessages() {
        checker.section("[效果訊息 / 修正註記 / 含「平手」的效果文字不影響解析]");
        entity.EffectAction power = data.EffectRegistry.action("power");
        // ① 區塊內有效果訊息（[修正]、[抽牌]）時 Beat 數不變
        Fight f = new Fight();
        f.hero.setDeck(List.of(card(BLUNT, 1), card(BLUNT, 1)));
        f.p1.setSpeed(6);
        f.e1.setSpeed(5);
        f.e1.assign(card(BLUNT, 3), f.p1, 0);
        f.p1.assign(new Card("測試", 0, List.of(
                new CombatDice(5, 5, BLUNT, List.of(entity.EffectSpec.of(entity.EffectTrigger.ON_HIT, power, 2, entity.EffectTarget.NEXT_DICE),
                        entity.EffectSpec.of(entity.EffectTrigger.ON_HIT, data.EffectRegistry.action("draw"), 1))),
                new CombatDice(2, 2, BLUNT)), List.of(entity.EffectSpec.of(entity.EffectTrigger.ON_USE, power, 1, entity.EffectTarget.CARD_DICE))), f.e1, 1);
        List<String> lines = new java.util.ArrayList<>();
        ClashScript s = f.runCapture(lines);
        ClashScript.Block block = s.blocks().get(0);
        check(lines.stream().anyMatch(l -> l.contains("[修正]")) && lines.stream().anyMatch(l -> l.contains("[抽牌]")),
                "（前提）區塊內確實有效果訊息");
        check(s.blocks().size() == 1 && block.beats().size() == 2, "① 區塊內有效果訊息：仍是 1 個區塊、2 個 Beat（拼點 + 滿出）");
        // ② 擲骰行尾端有修正註記仍能正確解析（6 vs 3；第二顆 2+1+2 = 5）
        ClashScript.Beat b0 = block.beats().get(0);
        ClashScript.Beat b1 = block.beats().get(1);
        check(lines.stream().anyMatch(l -> l.contains("擲出 6") && l.endsWith("（P1 修正 +1）")),
                "（前提）擲骰行尾端有修正註記");
        check(b0.rollA() == 6 && b0.rollB() == 3 && "勇者".equals(b0.winner()) && b0.damage() == 6,
                "② 有修正註記的拼點行：6 vs 3、勇者勝、傷害 6");
        check(!b1.hasPair() && b1.hasHit() && b1.damage() == 5 && b1.hpAfter() == 29,
                "② 有修正註記的直接命中行：傷害 5、木偶剩 29");
        // ③ 效果文字含「平手」不會誤判
        List<String> injected = new java.util.ArrayList<>();
        for (String l : lines) {
            injected.add(l);
            if (l.contains("擲出 6")) {
                injected.add("    * [無效] 勇者 的「拼點平手時：骰點 +1」沒有可作用的對象（沒有符合的骰子）");
            }
        }
        ClashScript.Beat t = ClashLogParser.parse(injected).blocks().get(0).beats().get(0);
        check(!t.tie() && "勇者".equals(t.winner()), "③ 效果文字含「平手」：不會被誤判成平手");
    }
}
