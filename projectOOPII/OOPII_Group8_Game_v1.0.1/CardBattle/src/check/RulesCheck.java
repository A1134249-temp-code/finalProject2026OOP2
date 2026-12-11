package check;

import battle.BattleContext;
import battle.BattleResult;
import battle.ClashState;
import battle.EndTurnState;
import battle.PrepareState;
import data.EffectRegistry;
import entity.Card;
import entity.CharacterStats;
import entity.CombatDice;
import entity.EffectSpec;
import entity.EffectTrigger;
import entity.DummyEnemy;
import entity.GameCharacter;
import entity.Player;
import entity.SpeedDice;
import strategy.DiceStrategy;
import strategy.StandardAttackStrategy;
import strategy.DamageType;
import strategy.GuardStrategy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * 不依賴 JUnit 的規則驗證程式：所有骰子都用「固定點數 (min==max)」，所以結果可精確預測。
 * 執行: java -cp out check.RulesCheck
 */
public class RulesCheck {

    private static final DiceStrategy BLUNT = new StandardAttackStrategy(DamageType.BLUNT);   // 木偶的打擊倍率為 1.0
    private static final DiceStrategy GUARD = new GuardStrategy();
    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    private static Card fixed(DiceStrategy s, int value, EffectSpec... effects) {
        return new Card("測試", 0, List.of(new CombatDice(value, value, s, List.of(effects))));
    }

    /**
     * 記錄觸發順序與參數（骰子層級的 EffectSpec + 測試用 RecorderAction；完整的觸發時機測試在 EffectCheck）。
     * 格式：id:use:施放者、id:win:勝方>敗方…
     */
    private static EffectSpec[] recorder(String id, List<String> out) {
        return new EffectSpec[]{
                RecorderAction.spec(EffectTrigger.ON_USE, new RecorderAction(out, ec -> id + ":use:" + ec.actor.getName())),
                RecorderAction.spec(EffectTrigger.ON_CLASH_WIN, new RecorderAction(out, ec -> id + ":win:" + ec.actor.getName() + ">" + ec.opponent.getName())),
                RecorderAction.spec(EffectTrigger.ON_HIT, new RecorderAction(out, ec -> id + ":hit:" + ec.actor.getName() + ">" + ec.opponent.getName())),
                RecorderAction.spec(EffectTrigger.ON_CLASH_LOSE, new RecorderAction(out, ec -> id + ":lose:" + ec.actor.getName() + ">" + ec.opponent.getName())),
        };
    }

    private static EffectSpec effect(EffectTrigger t, String actionId, int value) {
        return EffectSpec.of(t, EffectRegistry.action(actionId), value);
    }

    /** 通用戰場：任意數量的我方 / 敵方角色。 */
    private static class Arena {
        final List<String> log = new ArrayList<>();
        final BattleContext ctx;
        int seq = 0;

        Arena(List<GameCharacter> allies, List<GameCharacter> enemies) {
            ctx = new BattleContext(allies, enemies, log::add, new Random(1), c -> Optional.empty());
        }

        void allyAssign(SpeedDice die, Card card, SpeedDice target) {
            die.assign(card, target, ++seq);
        }

        void resolve() {
            ctx.refreshTargeting();
        }

        void fight() {
            ctx.refreshTargeting();
            new ClashState().handle(ctx);
        }
    }

    /** 標準 1 對 1 盤面：勇者 3 顆骰子 / 木偶 2 顆骰子，HP 30 / 40。 */
    private static class Board extends Arena {
        final GameCharacter playerRef;
        final GameCharacter enemyRef;
        final SpeedDice p1, p2, p3, e1, e2;

        Board() {
            this(new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9)),
                    new DummyEnemy("木偶", new CharacterStats(40, 5, 5, 2, 2, 1, 9)));
        }

        private Board(GameCharacter p, GameCharacter e) {
            super(List.of(p), List.of(e));
            this.playerRef = p;
            this.enemyRef = e;
            this.p1 = p.getSpeedDice().get(0);
            this.p2 = p.getSpeedDice().get(1);
            this.p3 = p.getSpeedDice().get(2);
            this.e1 = e.getSpeedDice().get(0);
            this.e2 = e.getSpeedDice().get(1);
        }
    }

    public static void main(String[] args) {
        checker = new Checker("RulesCheck", args);
        standardStrategy();
        prepareSorting();
        deckCycle();
        rule1DirectClash();
        rule2Intercept();
        rule3FailedIntercept();
        rule4Override();
        rule5EmptyDice();
        guardAndResolvedFlags();
        evadeRules();
        counterPoolRules();
        realEffects();
        multiCharacterOwnershipAndGlobalOrder();
        battleResultRules();
        multiWaveRules();

        System.exit(checker.finish());
    }

    // ---------------------------------------------------------------
    static void prepareSorting() {
        checker.section("[速度骰] PrepareState：擲完速度骰子立刻排序，P1 永遠最快");
        boolean allSorted = true;
        boolean labelsOk = true;
        for (int seed = 1; seed <= 30; seed++) {
            GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 3, 2, 4, 1, 9));
            GameCharacter shield = new Player("盾兵", new CharacterStats(30, 5, 3, 2, 3, 1, 9));
            GameCharacter dummy = new DummyEnemy("木偶A", new CharacterStats(30, 5, 3, 2, 3, 1, 9));
            BattleContext ctx = new BattleContext(List.of(hero, shield), List.of(dummy),
                    m -> { }, new Random(seed), c -> Optional.empty());
            new PrepareState().handle(ctx);
            ctx.nextTurn();
            new PrepareState().handle(ctx);            // 第 2 回合也要檢查
            for (GameCharacter c : ctx.allCharacters()) {
                List<SpeedDice> dice = c.getSpeedDice();
                for (int i = 0; i < dice.size(); i++) {
                    if (i > 0 && dice.get(i - 1).getSpeed() < dice.get(i).getSpeed()) {
                        allSorted = false;
                    }
                    if (!dice.get(i).getLabel().equals(c.getDicePrefix() + (i + 1))) {
                        labelsOk = false;
                    }
                }
            }
        }
        check(allSorted, "30 組亂數 x 2 回合：每個角色的速度骰子清單都是由大到小");
        check(labelsOk, "排序後編號依序為 P1, P2, ... / E1, E2, ...（P1 是最快的）");
    }

    // ---------------------------------------------------------------
    static void standardStrategy() {
        checker.section("[傷害] StandardAttackStrategy：傷害 = 骰子點數 x 抗性倍率，沒有額外公式");
        GameCharacter dummy = new DummyEnemy("木偶", new CharacterStats(40, 5, 3, 2, 1, 1, 9));   // 斬 x0.5 / 突 x1.5 / 打 x1.0
        DiceStrategy slash = new StandardAttackStrategy(DamageType.SLASH);
        DiceStrategy pierce = new StandardAttackStrategy(DamageType.PIERCE);
        DiceStrategy blunt = new StandardAttackStrategy(DamageType.BLUNT);

        check(slash.calculateDamage(4, dummy) == 2, "斬擊 4 x 0.5 = 2");
        check(pierce.calculateDamage(4, dummy) == 6, "突刺 4 x 1.5 = 6");
        check(blunt.calculateDamage(4, dummy) == 4, "打擊 4 x 1.0 = 4");
        GameCharacter tough = new Player("硬", new CharacterStats(10, 1, 1, 1, 1, 1, 1));
        tough.setResistance(DamageType.PIERCE, 0.5);
        check(pierce.calculateDamage(4, tough) == 2, "突刺對抗性 0.5：4 x 0.5 = 2（不再有「無視一半抗性」）");
        tough.setResistance(DamageType.BLUNT, 0.1);
        check(blunt.calculateDamage(3, tough) == 0, "打擊 3 x 0.1 = 0（不再有「至少 1 點」的保底）");
        tough.setResistance(DamageType.SLASH, 0);
        check(slash.calculateDamage(9, tough) == 0, "免疫（x0）= 0");
        check(slash.getName().equals("斬擊") && pierce.getDamageType() == DamageType.PIERCE, "名稱與屬性由 DamageType 決定");
        boolean rejected = false;
        try {
            new StandardAttackStrategy(DamageType.GUARD);
        } catch (IllegalArgumentException e) {
            rejected = true;
        }
        check(rejected, "防禦屬性不能建立標準攻擊策略（防禦骰用 GuardStrategy）");
    }

    // ---------------------------------------------------------------
    static void deckCycle() {
        checker.section("[卡牌循環] 抽牌庫 -> 手牌 -> 棄牌堆 -> 牌庫空了洗回");
        List<Card> deck = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            deck.add(fixed(BLUNT, 1));
        }
        GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 1, 1, 9));
        GameCharacter dummy = new DummyEnemy("木偶", new CharacterStats(40, 5, 5, 2, 1, 1, 9));
        hero.setDeck(deck);
        BattleContext ctx = new BattleContext(List.of(hero), List.of(dummy), m -> { }, new Random(5), c -> Optional.empty());

        boolean conserved = true;
        boolean reshuffled = false;
        boolean initialOk = false;
        for (int turn = 1; turn <= 20; turn++) {
            new PrepareState().handle(ctx);
            if (turn == 1) {
                initialOk = hero.getHand().size() == 4 && hero.getDrawPileSize() == 2;
            }
            if (!hero.getHand().isEmpty()) {
                hero.getSpeedDice().get(0).assign(hero.getHand().get(0), dummy.getSpeedDice().get(0), 1);
            }
            new EndTurnState().handle(ctx);
            int total = hero.getHand().size() + hero.getDrawPileSize() + hero.getDiscardPileSize();
            if (total != 6) {
                conserved = false;
            }
            if (turn > 1 && hero.getDiscardPileSize() == 1 && hero.getDrawPileSize() > 1) {
                reshuffled = true;      // 棄牌堆被洗回牌庫後，棄牌堆重新從 1 開始累積
            }
        }
        check(initialOk, "第 1 回合：抽 4 張，牌庫剩 2 張");
        check(conserved, "20 回合內 手牌 + 牌庫 + 棄牌堆 永遠 = 6 張（沒有卡牌消失或重複）");
        check(reshuffled, "牌庫抽完後，棄牌堆會洗回牌庫繼續使用");
    }

    // ---------------------------------------------------------------
    static void rule1DirectClash() {
        checker.section("[規則一] 直接應戰：無視速度，無條件合法");
        Board b = new Board();
        b.e1.setSpeed(9); b.p1.setSpeed(1);
        b.e1.assign(fixed(BLUNT, 3), b.p1, 0);
        b.allyAssign(b.p1, fixed(BLUNT, 4), b.e1);
        b.resolve();
        check(b.p1.getTargetDice() == b.e1 && b.e1.getTargetDice() == b.p1, "P1 與 E1 互相鎖定");
        b.fight();
        check(b.playerRef.getHp() == 30 && b.enemyRef.getHp() == 36, "拼點 4 vs 3：P1 獲勝，木偶 -4，勇者不受傷");
    }

    static void rule2Intercept() {
        checker.section("[規則二] 強制攔截：速度嚴格大於 -> 目標被吸走");
        Board b = new Board();
        b.e1.setSpeed(5); b.p2.setSpeed(6);
        b.e1.assign(fixed(BLUNT, 3), b.p1, 0);
        b.allyAssign(b.p2, fixed(BLUNT, 5), b.e1);
        b.resolve();
        check(b.e1.getTargetDice() == b.p2 && b.p2.getTargetDice() == b.e1, "E1 的目標轉移到 P2，互相鎖定");
        check(b.p1.getTargetDice() == null, "P1 脫離攻擊");
        b.fight();
        check(b.playerRef.getHp() == 30 && b.enemyRef.getHp() == 35, "P2(5) 勝 E1(3)：木偶 -5，勇者沒有受傷");
    }

    static void rule3FailedIntercept() {
        checker.section("[規則三] 攔截失敗 -> 單方面攻擊，且 E1 仍然攻擊 P1");
        Board b = new Board();
        b.e1.setSpeed(5); b.p2.setSpeed(4);
        b.e1.assign(fixed(BLUNT, 3), b.p1, 0);
        b.allyAssign(b.p2, fixed(BLUNT, 4), b.e1);
        b.resolve();
        check(b.e1.getTargetDice() == b.p1, "E1 的目標沒有改變 (仍為 P1)");
        check(b.p2.getTargetDice() == b.e1, "P2 仍指向 E1");
        b.fight();
        check(b.playerRef.getHp() == 27 && b.enemyRef.getHp() == 36, "E1 單方面攻擊 P1 空載 (勇者 -3)；P2 單方面攻擊 E1 (木偶 -4)");

        checker.section("[規則三補充] 速度相同不算大於 -> 攔截失敗");
        Board t = new Board();
        t.e1.setSpeed(5); t.p2.setSpeed(5);
        t.e1.assign(fixed(BLUNT, 3), t.p1, 0);
        t.allyAssign(t.p2, fixed(BLUNT, 4), t.e1);
        t.resolve();
        check(t.e1.getTargetDice() == t.p1, "同速攔截失敗");
        t.fight();
        check(t.playerRef.getHp() == 27 && t.enemyRef.getHp() == 36, "同速時 P2 先結算，也不會讓 E1 的攻擊被取消");
    }

    static void rule4Override() {
        checker.section("[規則四] 目標覆蓋：以最後操作者為準");
        Board b = new Board();
        b.e1.setSpeed(5); b.p2.setSpeed(6); b.p3.setSpeed(7);
        b.e1.assign(fixed(BLUNT, 3), b.p1, 0);
        b.allyAssign(b.p2, fixed(BLUNT, 5), b.e1);
        b.allyAssign(b.p3, fixed(BLUNT, 2), b.e1);
        b.resolve();
        check(b.e1.getTargetDice() == b.p3 && b.p3.getTargetDice() == b.e1, "E1 改為與 P3 拼點");
        check(b.p2.getTargetDice() == b.e1 && b.e1.getTargetDice() != b.p2, "P2 降級為單方面攻擊");
        b.fight();
        check(b.playerRef.getHp() == 27 && b.enemyRef.getHp() == 35, "P3 拼點落敗(勇者 -3)，P2 單方面攻擊(木偶 -5)");

        checker.section("[規則四補充] 後來的 P3 速度不足 -> 不會搶走");
        Board c = new Board();
        c.e1.setSpeed(5); c.p2.setSpeed(6); c.p3.setSpeed(4);
        c.e1.assign(fixed(BLUNT, 3), c.p1, 0);
        c.allyAssign(c.p2, fixed(BLUNT, 5), c.e1);
        c.allyAssign(c.p3, fixed(BLUNT, 2), c.e1);
        c.resolve();
        check(c.e1.getTargetDice() == c.p2, "E1 仍與 P2 拼點，P3 只能單方面攻擊");

        checker.section("[規則四補充] 配置順序改變，結果跟著改變（永遠以最新配置為準）");
        Board d = new Board();
        d.e1.setSpeed(5); d.p2.setSpeed(6); d.p3.setSpeed(7);
        d.e1.assign(fixed(BLUNT, 3), d.p1, 0);
        d.allyAssign(d.p3, fixed(BLUNT, 2), d.e1);
        d.allyAssign(d.p2, fixed(BLUNT, 5), d.e1);
        d.resolve();
        check(d.e1.getTargetDice() == d.p2, "最後操作的 P2 取得 E1 的注意力");
        d.p3.unassign();
        d.resolve();
        check(d.e1.getTargetDice() == d.p2 && d.p3.getTargetDice() == null, "取消 P3 後盤面正確重算");
    }

    static void rule5EmptyDice() {
        checker.section("[規則五] 空載骰子被指向且無人攔截 -> 角色直接承受單方面攻擊");
        Board b = new Board();
        b.e1.setSpeed(5);
        b.e1.assign(fixed(BLUNT, 3), b.p1, 0);
        b.resolve();
        check(!b.p1.isLoaded() && b.p1.getTargetDice() == null, "空載骰子沒有目標，無法拼點");
        b.fight();
        check(b.playerRef.getHp() == 27, "勇者承受 3 點單方面攻擊");
    }

    static void guardAndResolvedFlags() {
        checker.section("[其他] 防禦骰與 isResolved 標記");
        Board b = new Board();
        b.e1.setSpeed(5);
        b.e1.assign(fixed(BLUNT, 8), b.p1, 0);
        b.allyAssign(b.p1, fixed(GUARD, 5), b.e1);
        b.fight();
        check(b.playerRef.getHp() == 27, "攻擊 8 贏過防禦 5：傷害 8-5=3");
        check(b.p1.isResolved() && b.e1.isResolved(), "拼點後雙方骰子都被標記為已結算");

        Board g = new Board();
        g.e1.setSpeed(5);
        g.e1.assign(fixed(BLUNT, 3), g.p1, 0);
        g.allyAssign(g.p1, fixed(GUARD, 5), g.e1);
        g.fight();
        check(g.playerRef.getHp() == 30, "防禦 5 贏過攻擊 3：完全擋下");
    }

    // ================= 閃避骰 / 反擊池 / 真實特效 =================
    private static final DiceStrategy EVADE = new strategy.EvadeStrategy();

    private static CombatDice die(DiceStrategy st, int v, boolean counter, EffectSpec... fx) {
        return new CombatDice(v, v, st, List.of(fx), counter);
    }

    private static CombatDice atk(int v) { return die(BLUNT, v, false); }
    private static CombatDice grd(int v) { return die(GUARD, v, false); }
    private static CombatDice evd(int v) { return die(EVADE, v, false); }

    private static Card cardOf(CombatDice... dice) {
        return new Card("測試", 0, List.of(dice));
    }

    /** p1(速6) 與 e1(速5) 互相拼點：hero 出 heroDice、敵人出 enemyDice。 */
    private static Board clashBoard(Card hero, Card enemy) {
        Board b = new Board();
        b.p1.setSpeed(6);
        b.e1.setSpeed(5);
        b.e1.assign(enemy, b.p1, 0);
        b.allyAssign(b.p1, hero, b.e1);
        b.fight();
        return b;
    }

    /** 敵人 e1 單方面攻擊空載的 p1。 */
    private static Board enemyOneSided(Card enemy, CombatDice... heroPool) {
        Board b = new Board();
        b.p1.setSpeed(3);
        b.e1.setSpeed(5);
        for (CombatDice d : heroPool) {
            b.playerRef.addToCounterPool(d);
        }
        b.e1.assign(enemy, b.p1, 0);
        b.fight();
        return b;
    }

    static void evadeRules() {
        checker.section("[閃避骰] 勝利保留重用、與防禦型骰子互相消耗");
        Board w = clashBoard(cardOf(evd(5)), cardOf(atk(3), atk(4)));
        check(w.playerRef.getHp() == 30 && w.enemyRef.getHp() == 40, "閃避 5 贏過 3：0 傷害；保留重用，再贏過 4（勇者 HP 30）");
        check(w.playerRef.getCounterPool().isEmpty(), "拼點中用過的閃避骰是「已使用」：不進反擊池");

        Board l = clashBoard(cardOf(evd(3)), cardOf(atk(5)));
        check(l.playerRef.getHp() == 25, "閃避 3 輸給 5：承受完整傷害 5（沒有減傷）");

        Board t = clashBoard(cardOf(evd(5)), cardOf(atk(5), atk(4)));
        check(t.playerRef.getHp() == 26, "閃避平手：雙方抵消、閃避不重用，第二顆攻擊 4 直接命中");

        Board g = clashBoard(cardOf(evd(2)), cardOf(grd(6), atk(4)));
        check(g.playerRef.getHp() == 26 && g.enemyRef.getHp() == 40, "閃避遇防禦：不論點數沒有傷害、雙方消耗；之後攻擊 4 直接命中");

        List<String> ev = new ArrayList<>();
        Board r = new Board();
        r.p1.setSpeed(6); r.e1.setSpeed(5);
        r.e1.assign(cardOf(die(BLUNT, 3, false, recorder("E", ev))), r.p1, 0);
        r.allyAssign(r.p1, cardOf(die(EVADE, 5, false, recorder("A", ev))), r.e1);
        r.fight();
        check(!ev.contains("E:hit:木偶>勇者") && ev.contains("A:win:勇者>木偶"), "閃避成功：攻擊方不觸發 onHit，閃避方觸發 onClashWin  實際: " + ev);
    }

    static void counterPoolRules() {
        checker.section("[反擊池] 反擊骰進池、迎擊單方面攻擊");
        Board b = enemyOneSided(cardOf(atk(3)));
        check(b.playerRef.getHp() == 27, "（對照）沒有反擊池時攻擊直接命中");

        Board load = new Board();
        load.p1.setSpeed(6); load.e1.setSpeed(5);
        load.allyAssign(load.p1, cardOf(die(BLUNT, 4, true), die(GUARD, 3, true)), load.e1);
        load.e1.assign(cardOf(atk(3)), load.p1, 0);
        load.fight();
        check(load.playerRef.getCounterPool().size() == 2 && load.playerRef.getHp() == 30,
                "開場裝填全部反擊骰（進攻 + 防禦各一）；全反擊卡不主動攻擊，來襲攻擊被池頭反擊骰擋下，勇者 HP 30");
        check(load.enemyRef.getHp() == 36, "池頭進攻反擊骰 4 贏過 3：留在池頭，並對敵人造成 4 傷害");

        Board lose = new Board();
        lose.p1.setSpeed(6); lose.e1.setSpeed(5);
        lose.allyAssign(lose.p1, cardOf(die(BLUNT, 4, true)), lose.e1);
        lose.e1.assign(cardOf(atk(3), atk(5)), lose.p1, 0);
        lose.fight();
        check(lose.playerRef.getHp() == 25 && lose.playerRef.getCounterPool().isEmpty(),
                "反擊骰贏第一顆後保留；輸給第二顆(5)後移出池子，勇者 -5");

        Board pooled = new Board();
        pooled.p1.setSpeed(6); pooled.e1.setSpeed(2);
        pooled.allyAssign(pooled.p1, cardOf(atk(3), grd(4), evd(3)), pooled.e1);
        pooled.fight();
        check(pooled.playerRef.getCounterPool().size() == 2 && pooled.enemyRef.getHp() == 37,
                "單方面攻擊時，卡面上沒用過的普通防禦與閃避骰進入反擊池（尾端）");

        Board ev = enemyOneSided(cardOf(atk(3), atk(4)), evd(6));
        check(ev.playerRef.getHp() == 30 && ev.playerRef.getCounterPool().size() == 1, "池內閃避骰勝利：保留在池頭，連擋兩顆");

        Board g = enemyOneSided(cardOf(atk(3), atk(4)), grd(5));
        check(g.playerRef.getHp() == 26 && g.playerRef.getCounterPool().isEmpty(), "池內普通防禦骰擋下第一顆後消耗，第二顆直接命中");

        Board gl = enemyOneSided(cardOf(atk(6)), grd(2));
        check(gl.playerRef.getHp() == 26 && gl.playerRef.getCounterPool().isEmpty(), "池內防禦骰落敗：仍減傷 2（6-2=4），且被消耗");

        Board def = enemyOneSided(cardOf(grd(3)), atk(4));
        check(def.playerRef.getCounterPool().size() == 1 && def.enemyRef.getCounterPool().size() == 1,
                "來襲的是防禦骰：不觸發反擊池，防禦骰進入敵方自己的反擊池");

        Board et = enemyOneSided(cardOf(atk(3)), evd(6));
        new EndTurnState().handle(et.ctx);
        check(et.playerRef.getCounterPool().isEmpty(), "回合結束清空反擊池");
        Board dead = enemyOneSided(cardOf(atk(3)), grd(1));
        dead.playerRef.takeDamage(999);
        check(dead.playerRef.getCounterPool().isEmpty(), "角色死亡時反擊池清空");
    }

    static void realEffects() {
        checker.section("[效果] 四個效果真實生效");
        Board d = new Board();
        d.playerRef.setDeck(List.of(fixed(BLUNT, 1), fixed(BLUNT, 1), fixed(BLUNT, 1)));
        d.p1.setSpeed(6); d.e1.setSpeed(2);
        d.allyAssign(d.p1, cardOf(die(BLUNT, 5, false, effect(EffectTrigger.ON_HIT, "draw", 1))), d.e1);
        d.fight();
        check(d.playerRef.getHand().size() == 1, "DrawOnHit：命中後抽 1 張");

        Board r = new Board();
        r.playerRef.spendCost(2);
        int before = r.playerRef.getCost();
        r.p1.setSpeed(6); r.e1.setSpeed(2);
        r.allyAssign(r.p1, new Card("測試", 0, List.of(die(BLUNT, 5, false)), List.of(effect(EffectTrigger.ON_USE, "restore_cost", 1))), r.e1);
        r.fight();
        check(r.playerRef.getCost() == before + 1, "RestoreCost：使用時 Cost +1");
        Board r2 = new Board();
        int full = r2.playerRef.getCost();
        r2.p1.setSpeed(6); r2.e1.setSpeed(2);
        r2.allyAssign(r2.p1, new Card("測試", 0, List.of(die(BLUNT, 5, false)), List.of(effect(EffectTrigger.ON_USE, "restore_cost", 1))), r2.e1);
        r2.fight();
        check(r2.playerRef.getCost() == Math.min(full + 1, r2.playerRef.getMaxCost()), "RestoreCost 不會超過上限");

        Board bl = new Board();
        bl.p1.setSpeed(6); bl.e1.setSpeed(2);
        bl.allyAssign(bl.p1, cardOf(die(BLUNT, 5, false, effect(EffectTrigger.ON_HIT, "bleed", 2))), bl.e1);
        bl.fight();
        check(bl.enemyRef.getBleed() == 2 && bl.enemyRef.getHp() == 35, "BleedOnHit：命中後目標流血 +2");

        Board bt = enemyOneSided(cardOf(atk(3)));
        Board bleeding = new Board();
        bleeding.enemyRef.addBleed(4);
        bleeding.p1.setSpeed(3); bleeding.e1.setSpeed(5);
        bleeding.e1.assign(cardOf(atk(3)), bleeding.p1, 0);
        bleeding.fight();
        check(bleeding.enemyRef.getHp() == 36 && bleeding.enemyRef.getBleed() == 2 && bleeding.playerRef.getHp() == 27,
                "流血：擲進攻骰時受到 4 點傷害，流血減半為 2；攻擊照常命中");

        Board death = new Board();
        death.enemyRef.takeDamage(37);          // HP 3
        death.enemyRef.addBleed(4);
        death.p1.setSpeed(3); death.e1.setSpeed(5);
        death.e1.assign(cardOf(atk(3)), death.p1, 0);
        death.fight();
        new EndTurnState().handle(death.ctx);
        check(!death.enemyRef.isAlive() && death.playerRef.getHp() == 30, "流血致死：該顆攻擊作廢，勇者不受傷");
        check(death.ctx.getResult() == BattleResult.PLAYER_WIN, "流血致死後回合結束判定我方獲勝  實際: " + death.ctx.getResult());

        Board st = new Board();
        st.p1.setSpeed(6); st.e1.setSpeed(5);
        st.e1.assign(cardOf(atk(3)), st.p1, 0);
        st.allyAssign(st.p1, cardOf(die(BLUNT, 5, false, effect(EffectTrigger.ON_CLASH_WIN, "strength", 1))), st.e1);
        st.fight();
        check(st.playerRef.getStrength() == 0 && st.playerRef.getNextTurnStrength() == 1, "StrengthOnClashWin：拼點勝利，下回合強壯 +1（本回合不加）");
        new EndTurnState().handle(st.ctx);
        check(st.playerRef.getStrength() == 1 && st.playerRef.getNextTurnStrength() == 0, "回合結束：下回合強壯轉為本回合強壯");

        Board sp = new Board();
        sp.playerRef.addNextTurnStrength(2);
        sp.playerRef.advanceStatuses();
        sp.p1.setSpeed(6); sp.e1.setSpeed(2);
        sp.allyAssign(sp.p1, cardOf(atk(3)), sp.e1);
        sp.fight();
        check(sp.enemyRef.getHp() == 35, "強壯 2 層：進攻骰 3 + 2 = 5 點傷害");
        sp.playerRef.advanceStatuses();
        check(sp.playerRef.getStrength() == 0, "強壯只持續一回合");
    }

    // ---------------------------------------------------------------
    static void multiWaveRules() {
        checker.section("[多波次戰鬥]");
        GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9));
        GameCharacter w1 = new DummyEnemy("木偶A", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        GameCharacter w2a = new DummyEnemy("木偶B", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        GameCharacter w2b = new DummyEnemy("木偶C", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        hero.setDeck(new ArrayList<>(List.of(cardOf(atk(3)), cardOf(atk(3)), cardOf(atk(3)), cardOf(atk(3)))));
        List<String> log = new ArrayList<>();
        BattleContext ctx = new BattleContext(List.of(hero), List.of(w1), List.of(List.of(w2a, w2b)),
                log::add, new Random(3), c -> Optional.empty());
        check(ctx.getWaveCount() == 2 && ctx.getWaveIndex() == 1 && ctx.getEnemies().equals(List.of(w1)), "開局：共 2 波、目前第 1 波");

        hero.draw(2);
        hero.takeDamage(7);
        hero.addBleed(2);
        hero.addNextTurnStrength(1);
        hero.getSpeedDice().get(0).assign(cardOf(atk(3)), w1.getSpeedDice().get(0), 1);
        hero.addToCounterPool(atk(2));
        int hp = hero.getHp();
        int hand = hero.getHand().size();
        int cost = hero.getCost();
        int turn = ctx.getTurn();
        w1.takeDamage(999);
        new EndTurnState().handle(ctx);
        check(!ctx.isFinished() && ctx.getWaveIndex() == 2 && ctx.getEnemies().equals(List.of(w2a, w2b)),
                "第 1 波清場、我方存活：不結束，換第 2 波登場");
        check(ctx.getTurn() == turn + 1 && ctx.getState() instanceof PrepareState, "總回合數 +1，直接進入下一回合的 PrepareState");
        check(hero.getHp() == hp && hero.getCost() == cost && hero.getBleed() == 2 && hero.getStrength() == 1,
                "我方 HP / Cost / 狀態延續（HP " + hero.getHp() + "，流血 " + hero.getBleed() + "，強壯 " + hero.getStrength() + "）");
        check(hero.getHand().size() == hand,
                "手牌延續（沒有被清空或重洗）");
        check(hero.getCounterPool().isEmpty() && hero.getSpeedDice().stream().noneMatch(SpeedDice::isLoaded), "清空反擊池與已配置骰子");
        check(log.stream().anyMatch(l -> l.contains("=== 第 2 波敵人登場")), "戰鬥日誌記錄「第 2 波敵人登場」");

        w2a.takeDamage(999);
        new EndTurnState().handle(ctx);
        check(!ctx.isFinished(), "第 2 波還有人活著：不判勝負");
        w2b.takeDamage(999);
        new EndTurnState().handle(ctx);
        check(ctx.getResult() == BattleResult.PLAYER_WIN, "最後一波全滅、我方存活 -> PLAYER_WIN  實際: " + ctx.getResult());

        GameCharacter hero2 = new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9));
        GameCharacter e1 = new DummyEnemy("木偶A", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        GameCharacter e2 = new DummyEnemy("木偶B", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        BattleContext lose = new BattleContext(List.of(hero2), List.of(e1), List.of(List.of(e2)), m -> { }, new Random(3), c -> Optional.empty());
        hero2.takeDamage(999);
        new EndTurnState().handle(lose);
        check(lose.getResult() == BattleResult.ENEMY_WIN && lose.getWaveIndex() == 1, "第 1 波我方全滅 -> 直接 ENEMY_WIN（不會進第 2 波）");

        GameCharacter hero3 = new Player("勇者", new CharacterStats(30, 5, 5, 2, 3, 1, 9));
        GameCharacter f1 = new DummyEnemy("木偶A", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        GameCharacter f2 = new DummyEnemy("木偶B", new CharacterStats(20, 5, 5, 2, 2, 1, 9));
        BattleContext lateLose = new BattleContext(List.of(hero3), List.of(f1), List.of(List.of(f2)), m -> { }, new Random(3), c -> Optional.empty());
        f1.takeDamage(999);
        new EndTurnState().handle(lateLose);
        hero3.takeDamage(999);
        new EndTurnState().handle(lateLose);
        check(lateLose.getResult() == BattleResult.ENEMY_WIN && lateLose.getWaveIndex() == 2, "第 2 波我方全滅 -> ENEMY_WIN");
    }

    static void battleResultRules() {
        checker.section("[勝負規則] 沒有平手、沒有回合上限；我方全滅一律敗北");
        check(List.of(BattleResult.values()).stream().map(Enum::name).toList().equals(List.of("PLAYER_WIN", "ENEMY_WIN")),
                "BattleResult 只剩 PLAYER_WIN / ENEMY_WIN（已移除 DRAW）");

        Scenario both = new Scenario(new ArrayList<>(), false);
        both.hero.takeDamage(999);
        both.shield.takeDamage(999);
        both.dummyA.takeDamage(999);
        both.dummyB.takeDamage(999);
        new EndTurnState().handle(both.arena.ctx);
        check(both.arena.ctx.isFinished() && both.arena.ctx.getResult() == BattleResult.ENEMY_WIN,
                "雙方同時全滅 -> 判定敵方獲勝（我方敗北）  實際: " + both.arena.ctx.getResult());

        Scenario win = new Scenario(new ArrayList<>(), false);
        win.shield.takeDamage(999);                       // 我方陣亡 1 人、仍有勇者存活
        win.dummyA.takeDamage(999);
        win.dummyB.takeDamage(999);
        new EndTurnState().handle(win.arena.ctx);
        check(win.arena.ctx.getResult() == BattleResult.PLAYER_WIN, "我方至少 1 人存活且敵方全滅 -> 我方獲勝  實際: " + win.arena.ctx.getResult());

        Scenario lose = new Scenario(new ArrayList<>(), false);
        lose.hero.takeDamage(999);
        lose.shield.takeDamage(999);
        new EndTurnState().handle(lose.arena.ctx);
        check(lose.arena.ctx.getResult() == BattleResult.ENEMY_WIN, "我方全滅、敵方仍有人 -> 敵方獲勝");

        Scenario going = new Scenario(new ArrayList<>(), false);
        for (int i = 0; i < 120; i++) {                   // 沒有回合上限：超過 50 回合仍然繼續
            new EndTurnState().handle(going.arena.ctx);
        }
        check(!going.arena.ctx.isFinished() && going.arena.ctx.getTurn() == 121,
                "雙方都存活時，打到第 121 回合戰鬥仍繼續（沒有回合上限）  回合: " + going.arena.ctx.getTurn());

        Scenario overkill = new Scenario(new ArrayList<>(), false);
        check(overkill.arena.ctx.evaluateResult() == null, "evaluateResult：雙方都存活 -> 尚未分出勝負 (null)");
        overkill.hero.takeDamage(999);
        overkill.shield.takeDamage(999);
        overkill.dummyA.takeDamage(999);
        overkill.dummyB.takeDamage(999);
        check(overkill.arena.ctx.evaluateResult() == BattleResult.ENEMY_WIN, "evaluateResult：雙方皆全滅 -> ENEMY_WIN");
    }

    // ---------------------------------------------------------------
    static void multiCharacterOwnershipAndGlobalOrder() {
        checker.section("[多角色] 傷害扣在 owner 身上、全域依速度結算、倒下者不再行動");
        List<String> ev = new ArrayList<>();
        Scenario sc = new Scenario(ev, false);
        sc.arena.fight();
        check(sc.hero.getHp() == 30, "勇者(拼點勝利)沒有受傷");
        check(sc.shield.getHp() == 25, "盾兵承受 木偶A 的 3 點 + 木偶B 的 2 點單方面攻擊");
        check(sc.dummyA.getHp() == 40, "木偶A 沒有受傷");
        check(sc.dummyB.getHp() == 36, "木偶B 被勇者擊中 4 點");
        List<String> uses = ev.stream().filter(x -> x.contains(":use:")).map(x -> x.split(":")[0]).toList();
        check(uses.equals(List.of("H", "B0", "A", "B1")),
                "跨角色全域排序：勇者(6)與木偶B.E1(3)拼點 -> 木偶A(5) -> 木偶B.E2(2)，B.E1 不會重複行動  實際: " + uses);

        ev = new ArrayList<>();
        Scenario dead = new Scenario(ev, true);     // 木偶B 只剩 1 HP
        dead.arena.fight();
        check(!dead.dummyB.isAlive(), "木偶B 在拼點中被擊倒");
        check(dead.shield.getHp() == 27, "木偶B 倒下後它的其他骰子不再行動，盾兵只受到木偶A 的 3 點");
        check(!dead.arena.ctx.isBattleOver(), "木偶A 仍存活，戰鬥尚未結束");
    }

    /** 2 vs 2 固定盤面：勇者 / 盾兵 vs 木偶A / 木偶B。 */
    private static class Scenario {
        final GameCharacter hero = new Player("勇者", new CharacterStats(30, 5, 5, 2, 2, 1, 9));
        final GameCharacter shield = new Player("盾兵", new CharacterStats(30, 5, 5, 2, 2, 1, 9));
        final GameCharacter dummyA = new DummyEnemy("木偶A", new CharacterStats(40, 5, 5, 2, 2, 1, 9));
        final GameCharacter dummyB = new DummyEnemy("木偶B", new CharacterStats(40, 5, 5, 2, 2, 1, 9));
        final Arena arena;

        Scenario(List<String> ev, boolean bAlmostDead) {
            arena = new Arena(List.of(hero, shield), List.of(dummyA, dummyB));
            if (bAlmostDead) {
                dummyB.takeDamage(39);
            }
            SpeedDice h0 = hero.getSpeedDice().get(0);
            SpeedDice s0 = shield.getSpeedDice().get(0);
            SpeedDice a0 = dummyA.getSpeedDice().get(0);
            SpeedDice b0 = dummyB.getSpeedDice().get(0);
            SpeedDice b1 = dummyB.getSpeedDice().get(1);

            h0.setSpeed(6); a0.setSpeed(5); b0.setSpeed(3); b1.setSpeed(2);
            hero.getSpeedDice().get(1).setSpeed(1);
            shield.getSpeedDice().get(0).setSpeed(1); shield.getSpeedDice().get(1).setSpeed(1);
            dummyA.getSpeedDice().get(1).setSpeed(1);

            a0.assign(fixed(BLUNT, 3, recorder("A", ev)), s0, 0);     // 木偶A -> 盾兵 (空載)
            b0.assign(fixed(BLUNT, 2, recorder("B0", ev)), h0, 0);    // 木偶B.E1 -> 勇者
            b1.assign(fixed(BLUNT, 2, recorder("B1", ev)), s0, 0);    // 木偶B.E2 -> 盾兵 (空載)
            arena.allyAssign(h0, fixed(BLUNT, 4, recorder("H", ev)), b0);   // 勇者直接應戰 木偶B.E1
        }
    }
}
