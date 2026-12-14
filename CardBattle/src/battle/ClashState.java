package battle;

import entity.CombatDice;
import entity.EffectTrigger;
import entity.GameCharacter;
import entity.PooledDice;
import entity.SpeedDice;
import entity.StatusType;
import strategy.WinOutcome;

import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 交鋒結算：
 *  1. 把「全場存活角色」的所有速度骰子收集成 globalDiceList，依速度由大到小排序
 *     （同速時我方先於敵方，同一角色內維持原順序，因為排序是穩定的）。
 *  2. 遍歷清單；已結算的骰子直接跳過，避免重複行動。
 *  3. 雙方互相鎖定 -> 拼點，結算完兩顆骰子都標記為已結算。
 *     否則 -> 單方面攻擊，只標記發動者（被攻擊的骰子仍保有自己的行動）。
 *  4. 傷害永遠扣在「骰子所屬角色 (owner)」身上；倒下的角色不再行動。
 *
 * 閃避 / 反擊池：
 *  - 閃避骰（EVADE）打贏進攻骰：0 傷害、不觸發對方 onHit，閃避骰「保留重用」繼續與對方下一顆骰子拼點；
 *    輸了承受完整傷害；平手雙方抵消。閃避與任何防禦型骰子（防禦 / 閃避）相遇：雙方直接消耗，沒有傷害。
 *  - 進入交鋒階段時，所有反擊骰（isCounter）依「角色 → 速度骰順序 → 卡面由上而下」進入該角色的反擊池；
 *    卡牌全是反擊骰時，輪到那顆速度骰不主動發起攻擊。
 *  - 單方面攻擊、或拼點中對方骰子先用完時，卡面上「完全沒被使用過」的普通防禦 / 閃避骰依序進入反擊池。
 *  - 角色被進攻骰「單方面」攻擊時，若反擊池不為空，就從池頭取出一顆與來襲骰拼點：
 *    反擊骰 / 池內閃避骰勝利時留在池頭，其他情況（落敗、平手、普通防禦骰）移出池子。
 *  - 保留規則：「防禦骰落敗時，點數可抵銷對應的傷害」維持不變。
 *
 * 骰種策略與效果系統：
 *  - 骰種差異全部交給 DiceStrategy（poolsWhenIdle / retainedAfterWin / neutralWith / onWin / reductionWhenLosing…），
 *    這裡不自己判斷閃避 / 防禦等骰種。
 *  - 效果系統：每張已配置的卡建立一個 CardRun（骰子身分 = CardRun + index），修正值記在 ModifierBoard，
 *    觸發時機由 EffectDispatcher 派發（卡牌層級每種時機至多 1 次；骰子 PRE_ROLL 類每槽位每回合 1 次、POST_ROLL 類每次事件）。
 *  - 最終點數 = max(0, 原始擲骰 + 狀態加成 + 骰子修正)；拼點比最終點數，傷害也用最終點數。
 */
public class ClashState implements BattleState {

    @Override
    public String getName() {
        return "交鋒結算 (ClashState)";
    }

    private record Actor(GameCharacter owner, String label) {
        static Actor of(SpeedDice die) {
            return new Actor(die.getOwner(), die.getFullLabel());
        }
    }

    /** 一顆出手的骰子：誰擲、哪顆、槽位（測試直接塞進反擊池、沒有來源卡的骰子為 null）。 */
    private record Fighter(Actor actor, CombatDice dice, CardRun.Slot slot) {
        GameCharacter owner() {
            return actor.owner();
        }

        CardRun run() {
            return slot == null ? null : slot.run();
        }
    }

    private enum Verdict { A_WIN, B_WIN, TIE, NEUTRAL, ABORT }

    // ---- 這一次交鋒結算的執行期狀態（只存在戰鬥執行緒上、handle() 結束就丟棄）----
    private BattleContext ctx;
    private Map<SpeedDice, CardRun> runs;
    private ModifierBoard board;
    private EffectDispatcher fx;

    @Override
    public void handle(BattleContext ctx) {
        this.ctx = ctx;
        this.runs = new IdentityHashMap<>();
        this.board = new ModifierBoard();
        this.fx = new EffectDispatcher(ctx, board);
        try {
            resolveAll();
        } finally {
            this.runs = null;
            this.board = null;
            this.fx = null;
            this.ctx = null;
        }
        ctx.setState(new EndTurnState());
    }

    private void resolveAll() {
        List<SpeedDice> globalDiceList = ctx.globalDiceList();
        globalDiceList.sort(Comparator.comparingInt(SpeedDice::getSpeed).reversed());
        for (SpeedDice d : globalDiceList) {
            if (d.isLoaded()) {
                runs.put(d, new CardRun(d));
            }
        }

        ctx.log("");
        ctx.log("---------- 交鋒結算 ----------");
        // ① 戰鬥開始時：依結算順序（同速我方先），已配置且擁有者存活的卡
        for (SpeedDice d : globalDiceList) {
            if (d.isLoaded() && d.getOwner().isAlive()) {
                fx.fireCard(EffectTrigger.ON_COMBAT_START, runOf(d), null, 0);
            }
        }
        // ② 反擊池裝填（全反擊卡在這裡觸發卡牌 ON_USE）
        loadCounterPools();
        StringBuilder order = new StringBuilder("結算順序(速度高->低):");
        for (SpeedDice d : globalDiceList) {
            if (d.isLoaded()) {
                order.append("  ").append(d.describe());
            }
        }
        ctx.log(order.toString());

        for (SpeedDice die : globalDiceList) {
            if (ctx.isBattleOver()) {
                ctx.log("有一方陣營全滅，停止後續結算。");
                break;
            }
            if (!die.getOwner().isAlive() || die.isResolved() || !die.isLoaded()) {
                continue;
            }
            if (runOf(die).activeSlots().isEmpty()) {         // 全是反擊骰的卡：不主動發起攻擊
                die.setResolved(true);
                continue;
            }
            SpeedDice target = die.getTargetDice();
            if (target == null) {
                die.setResolved(true);
                continue;
            }

            boolean mutual = target.isLoaded() && !runOf(target).activeSlots().isEmpty() && !target.isResolved()
                    && target.getOwner().isAlive() && target.getTargetDice() == die;
            if (mutual) {
                resolveClash(die, target);
                die.setResolved(true);
                target.setResolved(true);
            } else if (!target.getOwner().isAlive()) {
                ctx.log(die.describe() + " 的目標 " + target.getOwner().getName() + " 已經倒下，行動取消。");
                die.setResolved(true);
            } else {
                resolveOneSided(die, target);
                die.setResolved(true);
            }
        }
    }

    private CardRun runOf(SpeedDice die) {
        return runs.computeIfAbsent(die, CardRun::new);
    }

    /** 卡牌層級 ON_USE：該卡第一次進入結算時（主動出手、被對方拼點、全反擊卡裝填）。 */
    private void ensureUsed(CardRun run, EffectDispatcher.Clash clash) {
        if (!run.used) {
            run.used = true;
            fx.fireCard(EffectTrigger.ON_USE, run, clash, 0);
        }
    }

    // ---------- 反擊池裝填 ----------
    private void loadCounterPools() {
        for (GameCharacter c : ctx.allCharacters()) {
            if (!c.isAlive()) {
                continue;
            }
            for (SpeedDice sd : c.getSpeedDice()) {
                if (!sd.isLoaded()) {
                    continue;
                }
                CardRun run = runOf(sd);
                for (CardRun.Slot slot : run.slots) {
                    CombatDice cd = slot.dice();
                    if (cd.isCounter()) {
                        c.addToCounterPool(new PooledDice(cd, run, slot.index));
                        ctx.log("[反擊池] " + c.getName() + " 裝填反擊骰 " + cd.label() + "（來自 " + sd.getLabel() + " 「"
                                + run.card.getName() + "」，池內 " + c.getCounterPool().size() + " 顆）");
                    }
                }
                if (run.activeSlots().isEmpty()) {
                    ensureUsed(run, null);            // 全反擊卡不會進入拼點，裝填時視為使用
                }
            }
        }
    }

    // ---------- 拼點 ----------
    private void resolveClash(SpeedDice a, SpeedDice b) {
        ctx.log("[拼點] " + a.describe() + " 「" + a.getEquippedCard().getName() + "」 <=> "
                + b.describe() + " 「" + b.getEquippedCard().getName() + "」");

        CardRun runA = runOf(a);
        CardRun runB = runOf(b);
        EffectDispatcher.Clash vsB = new EffectDispatcher.Clash(b.getOwner(), runB, null);
        EffectDispatcher.Clash vsA = new EffectDispatcher.Clash(a.getOwner(), runA, null);
        ensureUsed(runA, vsB);            // 雙方卡牌都確定執行 -> 卡牌 ON_USE，再 ON_CLASH（先 A 後 B）
        ensureUsed(runB, vsA);
        if (!runA.clashFired) {
            runA.clashFired = true;
            fx.fireCard(EffectTrigger.ON_CLASH, runA, vsB, 0);
        }
        if (!runB.clashFired) {
            runB.clashFired = true;
            fx.fireCard(EffectTrigger.ON_CLASH, runB, vsA, 0);
        }

        Actor actorA = Actor.of(a);
        Actor actorB = Actor.of(b);
        List<CardRun.Slot> la = runA.activeSlots();
        List<CardRun.Slot> lb = runB.activeSlots();
        int ia = 0;
        int ib = 0;
        boolean retainedA = false;
        boolean retainedB = false;

        while (ia < la.size() && ib < lb.size()) {
            if (!a.getOwner().isAlive() || !b.getOwner().isAlive()) {
                return;
            }
            Fighter fa = fighter(actorA, la.get(ia));
            Fighter fb = fighter(actorB, lb.get(ib));
            Verdict v = duel(fa, fb);
            if (v == Verdict.ABORT) {
                return;
            }
            // 策略決定勝方是否留在原地，和對方的下一顆骰子拼點（閃避骰擋下進攻骰）
            retainedA = v == Verdict.A_WIN && fa.dice().strategy().retainedAfterWin(fb.dice().strategy());
            retainedB = v == Verdict.B_WIN && fb.dice().strategy().retainedAfterWin(fa.dice().strategy());
            if (!retainedA) {
                ia++;
            }
            if (!retainedB) {
                ib++;
            }
        }
        if (retainedA) {
            ia++;       // 對方已經沒有骰子可拼：這顆骰子參與過拼點，算「已使用」，不進反擊池
        }
        if (retainedB) {
            ib++;
        }
        while (ia < la.size()) {
            if (!a.getOwner().isAlive() || !b.getOwner().isAlive()) {
                return;
            }
            overflow(fighter(actorA, la.get(ia++)), b.getOwner());
        }
        while (ib < lb.size()) {
            if (!a.getOwner().isAlive() || !b.getOwner().isAlive()) {
                return;
            }
            overflow(fighter(actorB, lb.get(ib++)), a.getOwner());
        }
    }

    private static Fighter fighter(Actor actor, CardRun.Slot slot) {
        return new Fighter(actor, slot.dice(), slot);
    }

    // ---------- 單方面攻擊 ----------
    private void resolveOneSided(SpeedDice attacker, SpeedDice target) {
        GameCharacter victim = target.getOwner();
        String why = target.isLoaded() ? target.getLabel() + " 無法應戰" : target.getLabel() + " 空載";
        ctx.log("[單方面攻擊] " + attacker.describe() + " 「" + attacker.getEquippedCard().getName()
                + "」 -> " + victim.getName() + "（" + why + "）");

        CardRun run = runOf(attacker);
        EffectDispatcher.Clash direct = EffectDispatcher.Clash.direct(victim);
        ensureUsed(run, direct);
        if (!run.unopposedFired) {
            run.unopposedFired = true;
            fx.fireCard(EffectTrigger.ON_UNOPPOSED, run, direct, 0);
        }
        Actor actor = Actor.of(attacker);
        for (CardRun.Slot slot : run.activeSlots()) {
            if (!attacker.getOwner().isAlive() || !victim.isAlive()) {
                return;
            }
            overflow(fighter(actor, slot), victim);
        }
    }

    /**
     * 沒有對手骰子可以拼的戰鬥骰子：
     *  - 策略 poolsWhenIdle（防禦 / 閃避）：從沒被使用過，進入自己的反擊池（不算使用，不觸發 ON_USE）；
     *  - 其他：若對方反擊池不為空，由池頭迎擊；否則直接命中（骰子 ON_USE -> ON_UNOPPOSED -> 擲骰）。
     */
    private void overflow(Fighter attacker, GameCharacter victim) {
        CombatDice cd = attacker.dice();
        if (cd.strategy().poolsWhenIdle()) {
            CardRun run = attacker.run();
            attacker.owner().addToCounterPool(new PooledDice(cd, run, run == null ? -1 : attacker.slot().index));
            ctx.log("  " + attacker.actor().label() + "[" + cd.label() + "] 沒有可以防禦的攻擊，改為進入反擊池（池內 "
                    + attacker.owner().getCounterPool().size() + " 顆）。");
            return;
        }
        PooledDice pooled = victim.peekCounter();
        if (pooled != null) {
            Fighter pool = new Fighter(new Actor(victim, "[" + victim.getName() + "] 反擊池"), pooled.dice(),
                    (CardRun.Slot) pooled.slot());
            Verdict v = duel(attacker, pool);
            if (v == Verdict.ABORT) {
                return;
            }
            // 反擊骰 / 策略指定留在池頭的骰子（閃避）勝利：留在池頭；其餘（落敗、平手、普通防禦骰）移出
            boolean keep = v == Verdict.B_WIN && (pooled.dice().isCounter() || pooled.dice().strategy().staysInPoolAfterWin());
            if (!keep && victim.peekCounter() == pooled) {
                victim.pollCounter();
            }
            return;
        }
        EffectDispatcher.Clash direct = EffectDispatcher.Clash.direct(victim);
        preRoll(attacker, EffectTrigger.ON_UNOPPOSED, direct);
        int roll = rollDie(attacker);
        if (roll < 0) {
            return;
        }
        ctx.log("  " + attacker.actor().label() + "[" + cd.label() + "] 擲出 " + roll + "，無人阻擋，直接命中。"
                + notes(attacker));
        strike(attacker, roll, victim, 0, false, direct);
    }

    /** 對決中，f 這一方看到的「對手」資訊。 */
    private static EffectDispatcher.Clash clashFor(Fighter other) {
        return new EffectDispatcher.Clash(other.owner(), other.run(), other.slot());
    }

    /** 擲骰前的骰子層級效果：ON_USE（若未觸發）-> 第二個時機（ON_CLASH / ON_UNOPPOSED，若未觸發）。 */
    private void preRoll(Fighter f, EffectTrigger second, EffectDispatcher.Clash clash) {
        for (EffectTrigger t : new EffectTrigger[]{EffectTrigger.ON_USE, second}) {
            if (f.slot() != null) {
                if (!f.slot().preRollFired.add(t)) {
                    continue;                       // 每槽位每回合只觸發一次（閃避重用時不會重複疊加）
                }
            }
            fx.fireDice(t, f.owner(), f.dice(), f.slot(), clash, 0);
        }
    }

    // ---------- 一次對決（卡牌拼點 / 反擊池迎擊共用）----------
    private Verdict duel(Fighter a, Fighter b) {
        // 雙方的 PRE_ROLL 效果都跑完才擲第一顆骰子（「拼點時對手此骰 -2」一定在對手擲骰前生效）
        preRoll(a, EffectTrigger.ON_CLASH, clashFor(b));
        preRoll(b, EffectTrigger.ON_CLASH, clashFor(a));
        int ra = rollDie(a);
        if (ra < 0) {
            return Verdict.ABORT;
        }
        int rb = rollDie(b);
        if (rb < 0) {
            return Verdict.ABORT;
        }
        CombatDice da = a.dice();
        CombatDice db = b.dice();
        if (ctx.isLogging()) {
            ctx.log(String.format("  %s[%s] 擲出 %d   vs   %s[%s] 擲出 %d%s",
                    a.actor().label(), da.label(), ra, b.actor().label(), db.label(), rb, notes(a) + notes(b)));
        }

        // 策略決定「互不構成傷害」（閃避遇上防禦型骰子）：不論點數，雙方直接消耗
        if (da.strategy().neutralWith(db.strategy()) || db.strategy().neutralWith(da.strategy())) {
            ctx.log("  -> 閃避與防禦型骰子互不構成傷害，雙方骰子直接消耗。");
            return Verdict.NEUTRAL;
        }
        if (ra == rb) {
            ctx.log("  -> 平手，雙方骰子抵消。");
            return Verdict.TIE;
        }
        boolean aWins = ra > rb;
        Fighter winner = aWins ? a : b;
        Fighter loser = aWins ? b : a;
        int winRoll = aWins ? ra : rb;
        int loseRoll = aWins ? rb : ra;

        WinOutcome outcome = winner.dice().strategy().onWin(loser.dice().strategy());
        ctx.log("  -> " + winner.actor().label() + " 獲勝，" + loser.actor().label() + " 的該顆骰子損毀。"
                + (outcome == WinOutcome.DODGE ? "閃避成功，閃避骰保留。" : ""));
        fx.fireDice(EffectTrigger.ON_CLASH_WIN, winner.owner(), winner.dice(), winner.slot(), clashFor(loser), 0);
        fx.fireDice(EffectTrigger.ON_CLASH_LOSE, loser.owner(), loser.dice(), loser.slot(), clashFor(winner), 0);

        switch (outcome) {
            // 攻擊動畫照常播出，但 0 傷害、不觸發命中
            case DODGE -> strike(loser, loseRoll, winner.owner(), 0, true, clashFor(winner));
            case BLOCK -> ctx.log("  -> 防禦骰獲勝，擋下了攻擊，沒有造成傷害。");
            // 輸家可依策略抵銷傷害（防禦骰 = 自己的點數；閃避骰落敗沒有減傷）
            case HIT -> strike(winner, winRoll, loser.owner(),
                    loser.dice().strategy().reductionWhenLosing(loseRoll), false, clashFor(loser));
        }
        return aWins ? Verdict.A_WIN : Verdict.B_WIN;
    }

    /**
     * 擲骰：原始點數 -> （進攻骰）流血發作 -> 加上狀態加成與骰子修正，最低 0。擲骰者因流血倒下時回傳 -1。
     * 原始點數先擲（亂數消耗順序固定，固定 seed 的戰鬥紀錄才會和基準紀錄完全一致）；流血致死時這顆骰子作廢。
     */
    private int rollDie(Fighter f) {
        CombatDice cd = f.dice();
        int raw = cd.roll(ctx.getRandom());
        if (cd.isAttack()) {                        // 流血發作維持專門處理（只有進攻骰），紀錄格式不變
            GameCharacter owner = f.owner();
            int layers = owner.getBleed();
            if (layers > 0) {
                int damage = owner.triggerBleed();
                if (ctx.isLogging()) {
                    ctx.log(String.format("  ~ [%s] 流血發作，受到 %d 點傷害，剩餘 HP %d/%d（流血 %d -> %d）",
                            owner.getName(), damage, owner.getHp(), owner.getMaxHp(), layers, owner.getBleed()));
                }
                if (!owner.isAlive()) {
                    ctx.log("  ~ " + owner.getName() + " 因流血倒下，這顆骰子作廢。");
                    return -1;
                }
            }
        }
        if (f.slot() != null) {
            f.slot().rollCount++;
        }
        return Math.max(0, raw + f.owner().statusPowerBonus(cd) + board.powerOf(f.slot()));
    }

    /** 擲骰行尾端的註記：狀態加成（例如「（勇者 強壯 +1）」）與骰子修正（例如「（P1 修正 +2）」）。 */
    private String notes(Fighter f) {
        StringBuilder sb = new StringBuilder();
        GameCharacter owner = f.owner();
        for (StatusType t : StatusType.values()) {
            int bonus = t.powerBonus(f.dice(), owner.getStatus(t));
            if (bonus != 0) {
                sb.append("（").append(owner.getName()).append(' ').append(t.displayName()).append(' ')
                        .append(ModifierBoard.signed(bonus)).append("）");
            }
        }
        int mod = board.powerOf(f.slot());
        if (mod != 0) {
            sb.append("（").append(f.run().dieLabel()).append(" 修正 ").append(ModifierBoard.signed(mod)).append("）");
        }
        return sb.toString();
    }

    // ---------- 傷害結算（策略模式）+ 命中 / 擊殺 ----------
    private void strike(Fighter attacker, int roll, GameCharacter victim, int reduction, boolean dodged,
                        EffectDispatcher.Clash clash) {
        CombatDice cd = attacker.dice();
        int damage = dodged ? 0 : cd.strategy().calculateDamage(roll, victim);    // <- 策略模式
        if (reduction > 0) {
            damage = Math.max(0, damage - reduction);
        }
        int actual = victim.takeDamage(damage);

        if (ctx.isLogging()) {
            double resist = victim.getResistance(cd.strategy().type());
            String extra = dodged ? ", 被閃避" : reduction > 0 ? ", 防禦減免 " + reduction : "";
            ctx.log(String.format("  -> %s 的%s (骰子 %d, %s倍率 x%.2f%s) 對 %s 造成 %d 點傷害，剩餘 HP %d/%d",
                    attacker.actor().label(), cd.strategy().name(), roll,
                    cd.strategy().type().getDisplayName(), resist, extra,
                    victim.getName(), actual, victim.getHp(), victim.getMaxHp()));
        }

        if (actual <= 0) {   // 確實造成傷害才觸發命中
            return;
        }
        CardRun run = attacker.run();
        fx.fireDice(EffectTrigger.ON_HIT, attacker.owner(), cd, attacker.slot(), clash, actual);
        if (run != null && !run.hitFired) {
            run.hitFired = true;
            fx.fireCard(EffectTrigger.ON_HIT, run, clash, actual);
        }
        if (!victim.isAlive()) {
            fx.fireDice(EffectTrigger.ON_KILL, attacker.owner(), cd, attacker.slot(), clash, actual);
            if (run != null && !run.killFired) {
                run.killFired = true;
                fx.fireCard(EffectTrigger.ON_KILL, run, clash, actual);
            }
        }
    }
}
