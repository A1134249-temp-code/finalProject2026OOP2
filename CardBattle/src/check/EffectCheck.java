package check;

import battle.BattleContext;
import battle.ClashState;
import data.EffectRegistry;
import entity.Card;
import entity.CharacterStats;
import entity.CombatDice;
import entity.DiceFilter;
import entity.DummyEnemy;
import entity.EffectScope;
import entity.EffectSpec;
import entity.EffectTarget;
import entity.EffectTrigger;
import entity.GameCharacter;
import entity.Player;
import entity.SpeedDice;
import entity.StatusTiming;
import entity.StatusType;
import strategy.DamageType;
import strategy.DiceStrategies;
import strategy.DiceStrategy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 效果引擎的檢查，可在無螢幕環境執行：
 * 觸發順序 / 次數 / 擊殺 / 反擊池 / 戰鬥開始 / 骰子修正 / 狀態 / 對象 / 舊格式等價遷移。
 * 所有骰子都用固定點數（min == max），結果可精確預測。
 * 執行: java -cp out check.EffectCheck
 */
public class EffectCheck {

    private static final DiceStrategy BLUNT = DiceStrategies.of(DamageType.BLUNT);
    private static final DiceStrategy GUARD = DiceStrategies.of(DamageType.GUARD);
    private static final DiceStrategy EVADE = DiceStrategies.of(DamageType.EVADE);
    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    // ---------------------------------------------------------------- 工具
    private static CombatDice d(DiceStrategy s, int v, EffectSpec... fx) {
        return new CombatDice(v, v, s, List.of(fx), false);
    }

    private static CombatDice dc(DiceStrategy s, int v, List<EffectSpec> fx) {
        return new CombatDice(v, v, s, fx, false);
    }

    private static CombatDice counter(DiceStrategy s, int v, List<EffectSpec> fx) {
        return new CombatDice(v, v, s, fx, true);
    }

    private static CombatDice atk(int v, EffectSpec... fx) { return d(BLUNT, v, fx); }
    private static CombatDice grd(int v, EffectSpec... fx) { return d(GUARD, v, fx); }
    private static CombatDice evd(int v, EffectSpec... fx) { return d(EVADE, v, fx); }

    private static Card card(List<EffectSpec> cardFx, CombatDice... dice) {
        return new Card("測試", 0, List.of(dice), cardFx);
    }

    private static Card card(CombatDice... dice) {
        return card(List.of(), dice);
    }

    private static EffectSpec power(EffectTrigger t, int v) {
        return EffectSpec.of(t, EffectRegistry.action("power"), v);
    }

    private static EffectSpec power(EffectTrigger t, int v, EffectTarget target) {
        return EffectSpec.of(t, EffectRegistry.action("power"), v, target);
    }

    private static EffectSpec power(EffectTrigger t, int v, EffectTarget target, DiceFilter f) {
        return EffectSpec.of(t, EffectRegistry.action("power"), v, target, f);
    }

    private static EffectSpec act(EffectTrigger t, String id, int v, EffectTarget target) {
        return EffectSpec.of(t, EffectRegistry.action(id), v, target);
    }

    /** 1 對 1（或多人）戰場：log 收集整場紀錄（含效果訊息）。 */
    private static class Arena {
        final List<String> log = new ArrayList<>();
        final BattleContext ctx;
        int seq;

        Arena(List<GameCharacter> allies, List<GameCharacter> enemies) {
            ctx = new BattleContext(allies, enemies, log::add, new Random(1), c -> Optional.empty());
        }

        void ally(SpeedDice die, Card card, SpeedDice target) {
            die.assign(card, target, ++seq);
        }

        void fight() {
            ctx.refreshTargeting();
            new ClashState().handle(ctx);
        }

        /** 某個出手者（例如「[勇者] P1」）在紀錄中的每一次最終點數。 */
        List<Integer> rolls(String label) {
            List<Integer> out = new ArrayList<>();
            Pattern p = Pattern.compile(Pattern.quote(label) + "\\[[^\\]]+\\] 擲出 (\\d+)");
            for (String line : log) {
                Matcher m = p.matcher(line);
                while (m.find()) {
                    out.add(Integer.parseInt(m.group(1)));
                }
            }
            return out;
        }

        long count(String text) {
            return log.stream().filter(l -> l.contains(text)).count();
        }

        String dump() {
            return String.join("\n", log);
        }
    }

    /** 勇者（3 顆速度骰，HP 30）vs 木偶（2 顆，HP 40）。p1 速 6、e1 速 5、其餘速 1。 */
    private static class Board extends Arena {
        final GameCharacter hero;
        final GameCharacter enemy;
        final SpeedDice p1, p2, p3, e1, e2;

        Board() {
            this(new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9)),
                    new DummyEnemy("木偶", new CharacterStats(40, 5, 5, 2, 2, 1, 9)));
        }

        private Board(GameCharacter h, GameCharacter e) {
            super(List.of(h), List.of(e));
            hero = h;
            enemy = e;
            p1 = h.getSpeedDice().get(0);
            p2 = h.getSpeedDice().get(1);
            p3 = h.getSpeedDice().get(2);
            e1 = e.getSpeedDice().get(0);
            e2 = e.getSpeedDice().get(1);
            p1.setSpeed(6);
            e1.setSpeed(5);
            p2.setSpeed(1);
            p3.setSpeed(1);
            e2.setSpeed(1);
        }

        /** p1 與 e1 互相拼點。 */
        Board clash(Card heroCard, Card enemyCard) {
            e1.assign(enemyCard, p1, 0);
            ally(p1, heroCard, e1);
            fight();
            return this;
        }

        /** 勇者 p1 單方面攻擊空載的 e1。 */
        Board heroAlone(Card heroCard) {
            ally(p1, heroCard, e1);
            fight();
            return this;
        }
    }

    public static void main(String[] args) throws IOException {
        checker = new Checker("EffectCheck", args);
        triggerOrder();
        triggerCounts();
        killTriggers();
        counterPool();
        combatStart();
        diceModifiers();
        missingTargets();
        sameNameCopies();
        statuses();
        characterTargets();
        legacyEquivalence();

        System.exit(checker.finish());
    }

    // ---------------------------------------------------------------- 觸發順序
    static void triggerOrder() {
        checker.section("[觸發順序：卡牌層級與骰子層級的時機先後]");
        List<String> ev = new ArrayList<>();
        Board b = new Board();
        Card a = card(RecorderAction.all(ev, "A", EffectScope.CARD),
                dc(BLUNT, 5, RecorderAction.all(ev, "A1", EffectScope.DICE)),
                dc(BLUNT, 3, RecorderAction.all(ev, "A2", EffectScope.DICE)));
        Card e = card(RecorderAction.all(ev, "B", EffectScope.CARD), dc(BLUNT, 2, RecorderAction.all(ev, "B1", EffectScope.DICE)));
        b.clash(a, e);
        List<String> expected = List.of(
                "A:ON_COMBAT_START:CARD:勇者", "B:ON_COMBAT_START:CARD:木偶",
                "A:ON_USE:CARD:勇者>木偶", "B:ON_USE:CARD:木偶>勇者", "A:ON_CLASH:CARD:勇者>木偶", "B:ON_CLASH:CARD:木偶>勇者",
                "A1:ON_USE:DICE:勇者>木偶", "A1:ON_CLASH:DICE:勇者>木偶", "B1:ON_USE:DICE:木偶>勇者", "B1:ON_CLASH:DICE:木偶>勇者",
                "A1:ON_CLASH_WIN:DICE:勇者>木偶", "B1:ON_CLASH_LOSE:DICE:木偶>勇者", "A1:ON_HIT:DICE:勇者>木偶", "A:ON_HIT:CARD:勇者>木偶",
                "A2:ON_USE:DICE:勇者>木偶", "A2:ON_UNOPPOSED:DICE:勇者>木偶", "A2:ON_HIT:DICE:勇者>木偶");
        check(ev.equals(expected), "範例：A 卡 2 顆 vs B 卡 1 顆，A1 贏且命中、A2 滿出直接命中（卡 ON_HIT 只一次）"
                + (ev.equals(expected) ? "" : "\n        實際: " + ev));

        ev = new ArrayList<>();
        Board u = new Board();
        u.e1.assign(card(RecorderAction.all(ev, "E", EffectScope.CARD), dc(BLUNT, 3, RecorderAction.all(ev, "E1", EffectScope.DICE))), u.p1, 0);
        u.fight();
        List<String> one = List.of("E:ON_COMBAT_START:CARD:木偶", "E:ON_USE:CARD:木偶>勇者", "E:ON_UNOPPOSED:CARD:木偶>勇者",
                "E1:ON_USE:DICE:木偶>勇者", "E1:ON_UNOPPOSED:DICE:木偶>勇者", "E1:ON_HIT:DICE:木偶>勇者", "E:ON_HIT:CARD:木偶>勇者");
        check(ev.equals(one), "單方面：卡 ON_USE -> 卡 ON_UNOPPOSED -> 骰 ON_USE -> 骰 ON_UNOPPOSED -> ON_HIT"
                + (ev.equals(one) ? "" : "\n        實際: " + ev));

        for (String[] c : new String[][]{{"平手", "4", "4"}}) {
            ev = new ArrayList<>();
            new Board().clash(card(RecorderAction.all(ev, "A", EffectScope.CARD), dc(BLUNT, 4, RecorderAction.all(ev, "A1", EffectScope.DICE))),
                    card(RecorderAction.all(ev, "B", EffectScope.CARD), dc(BLUNT, 4, RecorderAction.all(ev, "B1", EffectScope.DICE))));
            check(ev.stream().noneMatch(x -> x.contains("WIN") || x.contains("LOSE") || x.contains("ON_HIT")),
                    c[0] + "：沒有 WIN / LOSE / HIT  實際: " + ev);
        }
        ev = new ArrayList<>();
        new Board().clash(card(dc(EVADE, 2, RecorderAction.all(ev, "A1", EffectScope.DICE))),
                card(dc(GUARD, 6, RecorderAction.all(ev, "B1", EffectScope.DICE))));
        check(ev.stream().noneMatch(x -> x.contains("WIN") || x.contains("LOSE") || x.contains("ON_HIT")),
                "閃避遇防禦（NEUTRAL）：沒有 WIN / LOSE / HIT  實際: " + ev);

        ev = new ArrayList<>();
        Board im = new Board();
        im.enemy.setResistance(DamageType.BLUNT, 0);
        im.heroAlone(card(RecorderAction.all(ev, "A", EffectScope.CARD), dc(BLUNT, 4, RecorderAction.all(ev, "A1", EffectScope.DICE))));
        check(ev.stream().noneMatch(x -> x.contains("ON_HIT")) && im.enemy.getHp() == 40, "對方免疫、傷害為 0：沒有 ON_HIT  實際: " + ev);

        ev = new ArrayList<>();
        new Board().clash(card(dc(EVADE, 5, RecorderAction.all(ev, "A1", EffectScope.DICE))),
                card(RecorderAction.all(ev, "B", EffectScope.CARD), dc(BLUNT, 3, RecorderAction.all(ev, "B1", EffectScope.DICE))));
        check(ev.stream().noneMatch(x -> x.contains("ON_HIT")) && ev.contains("A1:ON_CLASH_WIN:DICE:勇者>木偶"),
                "閃避成功：攻擊方沒有 ON_HIT（卡 / 骰都沒有），閃避方有 ON_CLASH_WIN");
    }

    static void triggerCounts() {
        checker.section("[觸發次數]");
        List<String> ev = new ArrayList<>();
        new Board().clash(card(RecorderAction.all(ev, "A", EffectScope.CARD),
                        dc(BLUNT, 5, RecorderAction.all(ev, "A1", EffectScope.DICE)), dc(BLUNT, 5, RecorderAction.all(ev, "A2", EffectScope.DICE))),
                card(atk(2)));
        check(ev.stream().filter(x -> x.contains("ON_HIT:DICE")).count() == 2 && ev.stream().filter(x -> x.contains("ON_HIT:CARD")).count() == 1,
                "兩顆都命中：骰 ON_HIT x2、卡 ON_HIT x1");

        ev = new ArrayList<>();
        Board ev2 = new Board().clash(card(dc(EVADE, 5, RecorderAction.all(ev, "V", EffectScope.DICE))), card(atk(3), atk(4)));
        check(ev.stream().filter(x -> x.startsWith("V:ON_CLASH:")).count() == 1
                        && ev.stream().filter(x -> x.startsWith("V:ON_CLASH_WIN")).count() == 2
                        && ev.stream().filter(x -> x.startsWith("V:ON_USE")).count() == 1 && ev2.hero.getHp() == 30,
                "閃避連贏兩次：骰 ON_USE x1、ON_CLASH x1（PRE_ROLL 每槽位每回合 1 次）、ON_CLASH_WIN x2（每次事件）  實際: " + ev);
    }

    static void killTriggers() {
        checker.section("[擊殺]");
        List<String> ev = new ArrayList<>();
        Board k = new Board();
        k.enemy.takeDamage(37);         // HP 3
        k.heroAlone(card(RecorderAction.all(ev, "A", EffectScope.CARD), dc(BLUNT, 5, RecorderAction.all(ev, "A1", EffectScope.DICE))));
        int hit = ev.indexOf("A1:ON_HIT:DICE:勇者>木偶");
        int kill = ev.indexOf("A1:ON_KILL:DICE:勇者>木偶");
        int cardKill = ev.indexOf("A:ON_KILL:CARD:勇者>木偶");
        check(!k.enemy.isAlive() && hit >= 0 && kill > hit && cardKill > kill, "擊殺：骰 ON_HIT -> 卡 ON_HIT -> 骰 ON_KILL -> 卡 ON_KILL  實際: " + ev);

        ev = new ArrayList<>();
        Board bleed = new Board();
        bleed.enemy.takeDamage(37);
        bleed.enemy.addBleed(4);
        bleed.p1.setSpeed(3);
        bleed.e1.assign(card(RecorderAction.all(ev, "E", EffectScope.CARD), dc(BLUNT, 3, RecorderAction.all(ev, "E1", EffectScope.DICE))), bleed.p1, 0);
        bleed.ally(bleed.p1, card(RecorderAction.all(ev, "A", EffectScope.CARD), dc(BLUNT, 1, RecorderAction.all(ev, "A1", EffectScope.DICE))), bleed.e1);
        bleed.fight();
        check(!bleed.enemy.isAlive() && ev.stream().noneMatch(x -> x.contains("ON_KILL")), "流血致死：任何一方都不觸發 ON_KILL  實際: " + ev);
    }

    static void counterPool() {
        checker.section("[反擊池]");
        List<String> ev = new ArrayList<>();
        Board b = new Board();
        b.p1.setSpeed(2);
        // 勇者 p1 裝全反擊卡（反擊打擊 5），木偶 e1 單方面攻擊勇者空載的 p2
        b.ally(b.p1, card(RecorderAction.all(ev, "R", EffectScope.CARD),
                counter(BLUNT, 5, RecorderAction.all(ev, "R1", EffectScope.DICE))), b.e1);
        b.e1.assign(card(RecorderAction.all(ev, "E", EffectScope.CARD), dc(BLUNT, 3, RecorderAction.all(ev, "E1", EffectScope.DICE))), b.p2, 0);
        b.fight();
        check(ev.contains("E1:ON_CLASH:DICE:木偶>勇者") && ev.stream().noneMatch(x -> x.startsWith("E1:ON_UNOPPOSED")),
                "被反擊池攔下：攻擊方骰子觸發 ON_CLASH、不觸發 ON_UNOPPOSED  實際: " + ev);
        check(ev.contains("R:ON_HIT:CARD:勇者>木偶") && ev.contains("R1:ON_HIT:DICE:勇者>木偶") && b.enemy.getHp() == 35,
                "反擊骰命中：觸發來源卡的卡 ON_HIT 與骰子 ON_HIT（來源經 PooledDice 帶回）");
        List<String> cardEvents = ev.stream().filter(x -> x.startsWith("R:")).map(x -> x.split(":")[1]).distinct().toList();
        check(List.of("ON_COMBAT_START", "ON_USE", "ON_HIT", "ON_KILL").containsAll(cardEvents) && cardEvents.contains("ON_USE"),
                "全反擊卡：卡牌層級只有 ON_COMBAT_START / ON_USE（裝填時）/ ON_HIT / ON_KILL  實際: " + cardEvents);
        int useAt = b.log.indexOf(b.log.stream().filter(l -> l.startsWith("結算順序")).findFirst().orElse(""));
        check(ev.indexOf("R:ON_USE:CARD:勇者") >= 0, "全反擊卡的卡 ON_USE 在裝填時觸發（沒有對手）");
        check(useAt > 0, "（紀錄中有「結算順序」行）");

        ev = new ArrayList<>();
        Board g = new Board();
        g.heroAlone(card(dc(GUARD, 3, RecorderAction.all(ev, "G1", EffectScope.DICE))));
        check(ev.isEmpty() && g.hero.getCounterPool().size() == 1, "防禦骰滿出進反擊池：當下沒有骰 ON_USE（不算使用）  實際: " + ev);

        ev = new ArrayList<>();
        Board g2 = new Board();
        g2.p1.setSpeed(6);
        g2.e1.setSpeed(3);
        g2.ally(g2.p1, card(dc(GUARD, 6, RecorderAction.all(ev, "G1", EffectScope.DICE))), g2.e1);     // e1 空載 -> 單方面，防禦骰進池
        g2.e2.setSpeed(2);
        g2.e2.assign(card(atk(3)), g2.p2, 0);                                                              // 之後木偶攻擊勇者
        g2.fight();
        check(ev.contains("G1:ON_USE:DICE:勇者>木偶") && ev.contains("G1:ON_CLASH:DICE:勇者>木偶") && ev.contains("G1:ON_CLASH_WIN:DICE:勇者>木偶"),
                "之後從反擊池出手：才觸發骰 ON_USE / ON_CLASH / ON_CLASH_WIN  實際: " + ev);
    }

    static void combatStart() {
        checker.section("[戰鬥開始時]");
        GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 2, 1, 9));
        GameCharacter dA = new DummyEnemy("木偶A", new CharacterStats(40, 5, 5, 2, 2, 1, 9));
        GameCharacter dB = new DummyEnemy("木偶B", new CharacterStats(40, 5, 5, 2, 1, 1, 9));
        Arena a = new Arena(List.of(hero), List.of(dA, dB));
        SpeedDice h1 = hero.getSpeedDice().get(0);
        SpeedDice h2 = hero.getSpeedDice().get(1);
        SpeedDice a1 = dA.getSpeedDice().get(0);
        SpeedDice a2 = dA.getSpeedDice().get(1);
        SpeedDice b1 = dB.getSpeedDice().get(0);
        h1.setSpeed(5); a1.setSpeed(5); h2.setSpeed(2); a2.setSpeed(7); b1.setSpeed(9);
        List<String> ev = a.log;            // 和戰鬥紀錄寫在同一個清單，才能比較先後
        a1.assign(card(List.of(RecorderAction.spec(EffectTrigger.ON_COMBAT_START, RecorderAction.tagged(ev, "A1", EffectScope.CARD))), atk(1)), h2, 0);
        a2.assign(card(List.of(RecorderAction.spec(EffectTrigger.ON_COMBAT_START, RecorderAction.tagged(ev, "A2", EffectScope.CARD))), atk(1)), h2, 0);
        b1.assign(card(List.of(RecorderAction.spec(EffectTrigger.ON_COMBAT_START, RecorderAction.tagged(ev, "B1", EffectScope.CARD))), atk(1)), h2, 0);
        a.ally(h1, card(List.of(RecorderAction.spec(EffectTrigger.ON_COMBAT_START, RecorderAction.tagged(ev, "H1", EffectScope.CARD))), atk(1)), a1);
        dB.takeDamage(40);                  // 木偶B 已倒下：它的卡不觸發
        a.fight();
        List<String> starts = ev.stream().filter(x -> x.contains(":ON_COMBAT_START:")).map(x -> x.split(":")[0]).toList();
        check(starts.equals(List.of("A2", "H1", "A1")), "順序同結算順序（速 7 -> 同速 5 我方先 -> 敵方）；死亡角色不觸發  實際: " + starts);
        int orderLine = -1;
        for (int i = 0; i < ev.size(); i++) {
            if (ev.get(i).startsWith("結算順序")) {
                orderLine = i;
            }
        }
        int lastStart = -1;
        for (int i = 0; i < ev.size(); i++) {
            if (ev.get(i).contains(":ON_COMBAT_START:")) {
                lastStart = i;
            }
        }
        check(lastStart >= 0 && lastStart < orderLine, "戰鬥開始效果早於「結算順序」行");

        Board empty = new Board();
        List<String> ev2 = new ArrayList<>();
        empty.e1.assign(card(List.of(RecorderAction.spec(EffectTrigger.ON_COMBAT_START, RecorderAction.tagged(ev2, "E", EffectScope.CARD))), atk(1)), empty.p1, 0);
        empty.fight();
        check(ev2.equals(List.of("E:ON_COMBAT_START:CARD:木偶")), "空載骰沒有卡，不觸發；有裝卡的照常觸發（opponent = null）");
    }

    // ---------------------------------------------------------------- 骰子修正
    static void diceModifiers() {
        checker.section("[骰子修正：各種對象與時機的點數修正]");
        Board s1 = new Board().clash(card(List.of(power(EffectTrigger.ON_USE, 2, EffectTarget.CARD_DICE)), atk(3), atk(3)), card(atk(4)));
        check(s1.rolls("[勇者] P1").equals(List.of(5, 5)) && s1.enemy.getHp() == 30 && s1.count("（P1 修正 +2）") == 2,
                "1. 使用時本卡所有骰子 +2：3 -> 5，贏過 4  點數: " + s1.rolls("[勇者] P1"));

        Board s2 = new Board().clash(card(List.of(power(EffectTrigger.ON_USE, 1, EffectTarget.CARD_DICE, DiceFilter.ATTACK)), atk(3), grd(3)),
                card(atk(3), atk(4)));
        check(s2.rolls("[勇者] P1").equals(List.of(4, 3)), "2. 使用時本卡進攻骰 +1：防禦骰不受影響  點數: " + s2.rolls("[勇者] P1"));

        Board s3 = new Board().heroAlone(card(atk(5, power(EffectTrigger.ON_HIT, 2, EffectTarget.NEXT_DICE)), atk(3)));
        check(s3.rolls("[勇者] P1").equals(List.of(5, 5)), "3. 第一顆命中後，下一顆 +2  點數: " + s3.rolls("[勇者] P1"));

        Board s4 = new Board().clash(card(atk(5, power(EffectTrigger.ON_CLASH_WIN, 1, EffectTarget.AFTER_DICE)), atk(3), atk(3)), card(atk(4)));
        check(s4.rolls("[勇者] P1").equals(List.of(5, 4, 4)), "4. 拼點勝利時，本卡後面所有骰子 +1  點數: " + s4.rolls("[勇者] P1"));

        Board s5 = new Board().clash(card(atk(3, power(EffectTrigger.ON_CLASH, 3))), card(atk(5)));
        check(s5.rolls("[勇者] P1").equals(List.of(6)) && s5.enemy.getHp() == 34, "5. 拼點時此骰 +3：3 -> 6 贏過 5");

        Board s6 = new Board().heroAlone(card(atk(3, power(EffectTrigger.ON_UNOPPOSED, 2))));
        Board s6b = new Board().clash(card(atk(3, power(EffectTrigger.ON_UNOPPOSED, 2))), card(atk(1)));
        check(s6.rolls("[勇者] P1").equals(List.of(5)) && s6b.rolls("[勇者] P1").equals(List.of(3)),
                "6. 單方面攻擊時此骰 +2（拼點時不觸發）  單方面: " + s6.rolls("[勇者] P1") + " 拼點: " + s6b.rolls("[勇者] P1"));

        Board s7 = new Board().clash(card(atk(3, power(EffectTrigger.ON_CLASH, -2, EffectTarget.OPP_THIS_DICE))), card(atk(4)));
        check(s7.rolls("[木偶] E1").equals(List.of(2)) && s7.enemy.getHp() == 37, "7. 拼點時對手此骰 -2：在對手擲骰前生效（4 -> 2）");

        Board s8 = new Board().clash(card(atk(5, power(EffectTrigger.ON_CLASH_WIN, -1, EffectTarget.OPP_NEXT_DICE)), atk(5)), card(atk(3), atk(4)));
        check(s8.rolls("[木偶] E1").equals(List.of(3, 3)), "8. 拼點勝利時對手下一顆 -1：4 -> 3  點數: " + s8.rolls("[木偶] E1"));

        Board s9 = new Board().clash(card(List.of(power(EffectTrigger.ON_CLASH, -1, EffectTarget.OPP_CARD_DICE)), atk(3), atk(3)), card(atk(4), atk(4)));
        check(s9.rolls("[木偶] E1").equals(List.of(3, 3)) && s9.hero.getHp() == 30 && s9.enemy.getHp() == 40,
                "9. 拼點時對手整張卡 -1：兩顆都 4 -> 3，和勇者的 3 平手");

        Board s16 = new Board().clash(card(atk(2, power(EffectTrigger.ON_CLASH_LOSE, 2, EffectTarget.NEXT_DICE, DiceFilter.DEFENSE)), atk(2), grd(2)),
                card(atk(5), atk(5), atk(5)));
        check(s16.rolls("[勇者] P1").equals(List.of(2, 2, 4)),
                "16. [斬, 斬, 防] 第 1 顆 NEXT_DICE + DEFENSE：先篩選再取第一顆 -> 第 3 顆 +2、第 2 顆沒有  點數: " + s16.rolls("[勇者] P1"));

        Board s16b = new Board().clash(card(atk(5, power(EffectTrigger.ON_HIT, -1, EffectTarget.OPP_NEXT_DICE))), card(atk(3), atk(4)));
        check(s16b.rolls("[木偶] E1").equals(List.of(3, 3)), "16b. 拼點獲勝並命中：對手落敗骰子的下一顆 -1（4 -> 3）  點數: " + s16b.rolls("[木偶] E1"));
        Board s16d = new Board().clash(card(atk(5, power(EffectTrigger.ON_HIT, -1, EffectTarget.OPP_NEXT_DICE))), card(evd(6), atk(4)));
        check(s16d.rolls("[木偶] E1").equals(List.of(6, 4)) && s16d.count("[修正]") == 0,
                "16b. 被閃避（0 傷害）：不觸發，對手下一顆維持 4  點數: " + s16d.rolls("[木偶] E1"));

        Board s16c = new Board().clash(card(List.of(power(EffectTrigger.ON_HIT, -1, EffectTarget.OPP_CARD_DICE)), atk(5), atk(5)),
                card(atk(3), atk(4), atk(4)));
        check(s16c.rolls("[木偶] E1").equals(List.of(3, 3, 3)), "16c. 本卡第一次命中（對決中）：對手整張卡 -1  點數: " + s16c.rolls("[木偶] E1"));
        Board s16e = new Board().heroAlone(card(List.of(power(EffectTrigger.ON_HIT, -1, EffectTarget.OPP_CARD_DICE)), atk(5)));
        check(s16e.count("[無效]") == 1, "16c. 第一次命中是直接命中：沒有對手的卡 -> [無效]");

        Board keep = new Board().clash(card(evd(3, power(EffectTrigger.ON_CLASH, 2))), card(atk(4), atk(4)));
        check(keep.rolls("[勇者] P1").equals(List.of(5, 5)) && keep.count("[修正]") == 1 && keep.hero.getHp() == 30,
                "修正持續整回合：閃避重用的第二次擲骰仍是 +2，而且不重複疊加  點數: " + keep.rolls("[勇者] P1"));

        Board floor = new Board().clash(card(atk(3, power(EffectTrigger.ON_CLASH, -9, EffectTarget.OPP_THIS_DICE))), card(atk(4)));
        check(floor.rolls("[木偶] E1").equals(List.of(0)), "最終點數下限 0（4 - 9 -> 0）");
    }

    static void missingTargets() {
        checker.section("[對象不存在：不做事、寫 [無效]、不拋例外]");
        Board last = new Board().heroAlone(card(atk(3), atk(3, power(EffectTrigger.ON_HIT, 2, EffectTarget.NEXT_DICE))));
        check(last.count("[無效]") == 1 && last.rolls("[勇者] P1").equals(List.of(3, 3)), "最後一顆的 NEXT_DICE -> [無效]");
        Board nofilter = new Board().heroAlone(card(atk(3, power(EffectTrigger.ON_HIT, 2, EffectTarget.AFTER_DICE, DiceFilter.DEFENSE)), atk(3)));
        check(nofilter.count("[無效]") == 1, "沒有符合 filter 的骰子 -> [無效]");
        Board opp = new Board().heroAlone(card(atk(3, power(EffectTrigger.ON_USE, -1, EffectTarget.OPP_THIS_DICE))));
        check(opp.count("[無效]") == 1 && opp.enemy.getHp() == 37, "單方面時的 OPP_THIS_DICE -> [無效]");
        Board direct = new Board().heroAlone(card(atk(3, power(EffectTrigger.ON_HIT, -1, EffectTarget.OPP_NEXT_DICE))));
        check(direct.count("[無效]") == 1, "直接命中時的 ON_HIT + OPP_NEXT_DICE -> [無效]");
        boolean ok = true;
        try {
            Board dead = new Board();
            dead.enemy.takeDamage(37);
            dead.heroAlone(card(atk(5, act(EffectTrigger.ON_HIT, "bleed", 2, EffectTarget.OPPONENT))));
            ok = !dead.enemy.isAlive() && dead.count("[無效]") == 1 && dead.enemy.getBleed() == 0;
        } catch (RuntimeException e) {
            ok = false;
        }
        check(ok, "命中即擊殺：流血的對象（對手）已倒下 -> [無效]，不拋例外");
    }

    static void sameNameCopies() {
        checker.section("[同名卡兩張副本（copy() 共用 CombatDice 實例）]");
        Card original = card(atk(3, power(EffectTrigger.ON_CLASH_WIN, 2, EffectTarget.NEXT_DICE)), atk(3));
        Card copy = original.copy();
        check(original.getDice().get(0) == copy.getDice().get(0), "（前提）副本與原卡共用同一個 CombatDice 實例");
        Board b = new Board();
        b.p2.setSpeed(4);
        b.e1.assign(card(atk(1)), b.p1, 0);
        b.ally(b.p1, original, b.e1);          // p1 和 e1 拼點並獲勝 -> p1 的第 2 顆 +2
        b.ally(b.p2, copy, b.e2);              // p2 單方面攻擊空載的 e2 -> 沒有拼點勝利
        b.fight();
        check(b.rolls("[勇者] P1").equals(List.of(3, 5)) && b.rolls("[勇者] P2").equals(List.of(3, 3)),
                "修正記在 (CardRun, index)：P1 第 2 顆 +2，P2 的同一顆不受影響  P1: " + b.rolls("[勇者] P1") + " P2: " + b.rolls("[勇者] P2"));
    }

    static void statuses() {
        checker.section("[狀態一般化：強壯 / 流血的層數、加成與衰減]");
        GameCharacter h = new Player("勇者", new CharacterStats(30, 5, 5, 2, 1, 1, 9));
        h.addNextTurnStrength(2);
        check(h.getStrength() == 0 && h.getNextTurnStrength() == 2 && h.getPendingStatus(StatusType.STRENGTH) == 2, "下回合強壯先放在 pending");
        h.addBleed(3);
        h.advanceStatuses();
        check(h.getStrength() == 2 && h.getNextTurnStrength() == 0 && h.getBleed() == 3, "advanceStatuses：強壯轉入、流血保留");
        check(h.statusPowerBonus(atk(1)) == 2 && h.statusPowerBonus(grd(1)) == 0 && h.statusPowerBonus(evd(1)) == 0,
                "STRENGTH 只加進攻骰");
        check(h.statusSnapshot().get(StatusType.STRENGTH) == 2 && h.statusSnapshot().get(StatusType.BLEED) == 3,
                "statusSnapshot 列出所有非 0 狀態  實際: " + h.statusSnapshot());
        h.advanceStatuses();
        check(h.getStrength() == 0 && h.getBleed() == 3 && !h.statusSnapshot().containsKey(StatusType.STRENGTH), "強壯只持續一回合");
        h.addStatus(StatusType.BLEED, 2, StatusTiming.NEXT_TURN);
        h.advanceStatuses();
        check(h.getBleed() == 5, "NEXT_TURN 的流血在回合結束時加進去（decay(流血) = 原層數）");
        check(h.triggerBleed() == 5 && h.getBleed() == 2, "triggerBleed：受到等同層數的傷害，之後減半");

        Board g = new Board();
        g.hero.addNextTurnStrength(2);
        g.hero.advanceStatuses();
        g.clash(card(grd(3)), card(atk(4)));
        check(g.rolls("[勇者] P1").equals(List.of(3)) && g.count("強壯") == 0, "防禦骰擲骰不加強壯，也沒有強壯註記");
        Board a = new Board();
        a.hero.addNextTurnStrength(1);
        a.hero.advanceStatuses();
        a.clash(card(atk(3, power(EffectTrigger.ON_CLASH, 2))), card(atk(4)));
        String line = a.log.stream().filter(l -> l.contains("[勇者] P1[") && l.contains("擲出")).findFirst().orElse("");
        check(a.rolls("[勇者] P1").equals(List.of(6)) && line.endsWith("（勇者 強壯 +1）（P1 修正 +2）"),
                "最終點數 = 原始 + 強壯 + 修正（3+1+2 = 6），尾端附註記：" + line);
    }

    static void characterTargets() {
        checker.section("[角色對象]");
        GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 1, 1, 9));
        GameCharacter ally = new Player("盾兵", new CharacterStats(30, 5, 5, 2, 1, 1, 9));
        GameCharacter fallen = new Player("弓手", new CharacterStats(30, 5, 5, 2, 1, 1, 9));
        GameCharacter dA = new DummyEnemy("木偶A", new CharacterStats(40, 5, 5, 2, 1, 1, 9));
        GameCharacter dB = new DummyEnemy("木偶B", new CharacterStats(40, 5, 5, 2, 1, 1, 9));
        Arena a = new Arena(List.of(hero, ally, fallen), List.of(dA, dB));
        fallen.takeDamage(30);
        dB.takeDamage(40);
        a.ally(hero.getSpeedDice().get(0), card(List.of(
                act(EffectTrigger.ON_COMBAT_START, "strength", 1, EffectTarget.ALL_ALLIES),
                act(EffectTrigger.ON_COMBAT_START, "bleed", 1, EffectTarget.ALL_ENEMIES)), atk(1)), dA.getSpeedDice().get(0));
        a.fight();
        check(hero.getNextTurnStrength() == 1 && ally.getNextTurnStrength() == 1 && fallen.getNextTurnStrength() == 0,
                "ALL_ALLIES：只含存活的我方（倒下的弓手沒有）");
        check(dA.getBleed() == 1 && dB.getBleed() == 0, "ALL_ENEMIES：只含存活的敵方");
        check(a.count("[強壯] 勇者 下一回合獲得 1 層強壯") == 1 && a.count("[流血] 木偶A 獲得 1 層流血") == 1, "紀錄走 logEvent（「    * 」前綴）");
        check(a.log.stream().filter(l -> l.contains("[強壯]") || l.contains("[流血]")).allMatch(l -> l.startsWith("    * ")),
                "效果訊息都有「    * 」前綴（ClashLogParser 會略過）");

        boolean ok;
        try {
            Board b = new Board();
            b.p1.setSpeed(2);
            b.ally(b.p1, card(List.of(act(EffectTrigger.ON_USE, "bleed", 1, EffectTarget.OPPONENT)), counter(BLUNT, 3, List.of())), b.e1);
            b.fight();                // 全反擊卡裝填時的 ON_USE：沒有對手（opponent = null）
            ok = b.count("[無效]") == 1;
        } catch (RuntimeException e) {
            ok = false;
        }
        check(ok, "OPPONENT 為 null（全反擊卡裝填時的 ON_USE）：[無效]、不拋例外");
    }

    // ---------------------------------------------------------------- 等價遷移
    /**
     * 4 張正式卡（新格式）與模擬 for_test 卡（舊格式 effectIds）用固定 seed 打同一局，
     * 和基準紀錄（resources/test/golden_battle.log，由 GoldenBattleLog 產生）逐行比較。
     * 基準紀錄與目前輸出之間有兩處可預期的差異，比較前先處理：
     *  1. 調息架勢的 restore_cost 是卡牌層級效果，盤面標記為「卡牌 ◆」（基準紀錄是「骰子 ★」）-> 比較時移除 ★ / ◆。
     *  2. 命中即擊殺時，流血的對象（對手）已倒下，目前會多寫一行 [無效]（基準紀錄沒有）-> 只允許緊接在「剩餘 HP 0/」之後出現。
     * 其他任何差異都代表戰鬥規則被意外改變了。
     */
    static void legacyEquivalence() throws IOException {
        checker.section("[基準紀錄比對：正式卡 + 舊格式 for_test 卡，固定 seed 的戰鬥紀錄與基準紀錄相同]");
        Path golden = Path.of("resources", "test", "golden_battle.log");
        Path legacyCards = Path.of("resources", "test", "legacy_effect_cards.json");
        if (!Files.exists(golden) || !Files.exists(legacyCards)) {
            check(false, "找不到基準紀錄 / 舊格式的 cards.json（請在專案根目錄執行）");
            return;
        }
        List<String> expected = normalize(Files.readAllLines(golden, StandardCharsets.UTF_8));
        compareWithGolden(expected, GoldenBattleLog.runAll(TestEnv.TEST_DATA),
                "專案 cards.json（4 張正式卡已遷移成新格式）+ 舊格式 for_test 卡");
        compareWithGolden(expected, GoldenBattleLog.runAll(TestEnv.TEST_DATA, legacyCards),
                "舊格式的 cards.json（4 張正式卡也是 effectIds 寫法，走自動轉換）+ 舊格式 for_test 卡");
        check(expected.stream().filter(l -> l.contains("[抽牌]")).count() > 50 && expected.stream().filter(l -> l.contains("[恢復]")).count() > 20
                        && expected.stream().filter(l -> l.contains("[流血]")).count() > 20 && expected.stream().filter(l -> l.contains("[強壯]")).count() > 20,
                "（基準紀錄確實涵蓋 4 種舊特效：抽牌 / 恢復 / 流血 / 強壯）");
    }

    private static void compareWithGolden(List<String> expected, String text, String what) {
        List<String> actualRaw = Arrays.asList(text.split("\n", -1));
        List<String> actual = new ArrayList<>();
        int invalidAfterKill = 0;
        boolean strayInvalid = false;
        for (int i = 0; i < actualRaw.size(); i++) {
            String line = actualRaw.get(i);
            if (line.startsWith("    * [無效]")) {
                String prev = i > 0 ? actualRaw.get(i - 1) : "";
                if (line.contains("沒有對手或對手已倒下") && prev.matches(".*剩餘 HP 0/\\d+$")) {
                    invalidAfterKill++;
                    continue;
                }
                strayInvalid = true;
            }
            actual.add(line);
        }
        actual = normalize(actual);
        if (!actual.isEmpty() && actual.get(actual.size() - 1).isEmpty()) {
            actual = actual.subList(0, actual.size() - 1);
        }
        int firstDiff = -1;
        for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
            String e = i < expected.size() ? expected.get(i) : "<結束>";
            String a = i < actual.size() ? actual.get(i) : "<結束>";
            if (!e.equals(a)) {
                firstDiff = i;
                checker.info("    第一個差異（第 " + (i + 1) + " 行）\n      基準: " + e + "\n      目前: " + a);
                break;
            }
        }
        check(firstDiff < 0 && !strayInvalid, what + "：" + GoldenBattleLog.SEEDS.length + " 場固定 seed 戰鬥、共 "
                + expected.size() + " 行紀錄完全相同（另有 " + invalidAfterKill + " 行「命中即擊殺 -> 流血對象已倒下」的 [無效]，對象已倒下時的記錄）");
    }

    private static List<String> normalize(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            out.add(l.replace("★", "").replace("◆", ""));
        }
        return out;
    }
}
