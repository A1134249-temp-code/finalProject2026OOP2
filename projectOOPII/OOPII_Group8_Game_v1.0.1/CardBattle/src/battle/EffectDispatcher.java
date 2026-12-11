package battle;

import entity.CombatDice;
import entity.DiceFilter;
import entity.DiceSlot;
import entity.EffectContext;
import entity.EffectSpec;
import entity.EffectTarget;
import entity.EffectTrigger;
import entity.GameCharacter;
import entity.ResolvedTargets;
import entity.TargetKind;

import java.util.ArrayList;
import java.util.List;

/**
 * 效果派發：ClashState 在每個觸發時機呼叫 {@link #fireCard}（卡牌層級）或 {@link #fireDice}（骰子層級）。
 * <pre>
 * 1. 篩選：從卡牌或骰子的效果清單中挑出 trigger 等於這個時機的 EffectSpec；沒有就直接結束。
 * 2. 建立 EffectContext：發動者、對手、雙方的骰子槽位與 CardRun、這次的傷害、修正表 ModifierBoard。
 * 3. 對每條 EffectSpec 解析對象：角色對象（自己 / 對手 / 全體）只取存活者；
 *    骰子對象（這顆 / 下一顆 / 之後 / 整張卡，含對手的）先依 filter 篩選再依位置挑選。
 * 4. 有對象 -> action.execute(context, 對象, value)；沒有對象 -> 寫一行「[無效]」紀錄並說明原因，不拋例外。
 * </pre>
 * 這裡只做派發與對象解析，不做任何數值處理；數值與紀錄文字都由各個 EffectAction 負責。
 * 每種時機觸發幾次（卡牌層級至多 1 次等）由呼叫端 ClashState 控制。
 */
final class EffectDispatcher {

    /** 目前對決的對方資訊（提供 opponent / opponentSlot / opponentCard）。沒有對決時傳 null。 */
    record Clash(GameCharacter opponent, CardRun opponentRun, CardRun.Slot opponentSlot) {
        static Clash direct(GameCharacter victim) {
            return new Clash(victim, null, null);
        }
    }

    private final BattleContext ctx;
    private final ModifierBoard board;

    EffectDispatcher(BattleContext ctx, ModifierBoard board) {
        this.ctx = ctx;
        this.board = board;
    }

    /** 卡牌層級。run 為 null（沒有來源卡的反擊池骰子）時不做事。 */
    void fireCard(EffectTrigger t, CardRun run, Clash clash, int damage) {
        if (run == null) {
            return;
        }
        List<EffectSpec> specs = matching(run.card.getEffects(), t);
        if (specs.isEmpty()) {
            return;
        }
        if (t == EffectTrigger.ON_COMBAT_START) {
            run.owner.logEvent("[戰鬥開始] " + run.owner.getName() + " " + run.dieLabel() + "「" + run.card.getName() + "」");
        }
        EffectContext ec = context(t, run.owner, null, run, clash, damage);
        for (EffectSpec spec : specs) {
            execute(ec, spec);
        }
    }

    /** 骰子層級。slot 可為 null（測試直接塞進反擊池、沒有來源卡的骰子）：只有角色對象的效果有作用。 */
    void fireDice(EffectTrigger t, GameCharacter actor, CombatDice dice, CardRun.Slot slot, Clash clash, int damage) {
        List<EffectSpec> specs = matching(dice.effects(), t);
        if (specs.isEmpty()) {
            return;
        }
        EffectContext ec = context(t, actor, slot, slot == null ? null : slot.run(), clash, damage);
        for (EffectSpec spec : specs) {
            execute(ec, spec);
        }
    }

    private static List<EffectSpec> matching(List<EffectSpec> all, EffectTrigger t) {
        List<EffectSpec> out = new ArrayList<>();
        for (EffectSpec s : all) {
            if (s.trigger() == t) {
                out.add(s);
            }
        }
        return out;
    }

    private EffectContext context(EffectTrigger t, GameCharacter actor, CardRun.Slot slot, CardRun run,
                                  Clash clash, int damage) {
        GameCharacter opponent = clash == null ? null : clash.opponent();
        CardRun.Slot oppSlot = clash == null ? null : clash.opponentSlot();
        CardRun oppRun = clash == null ? null
                : clash.opponentRun() != null ? clash.opponentRun() : oppSlot == null ? null : oppSlot.run();
        return new EffectContext(t, actor, opponent, slot, oppSlot, run, oppRun, damage, board);
    }

    private void execute(EffectContext ec, EffectSpec spec) {
        ResolvedTargets targets = resolve(ec, spec);
        if (targets.isEmpty()) {
            ec.actor.logEvent("[無效] " + ec.actor.getName() + " 的「" + spec.describe() + "」沒有可作用的對象（"
                    + reasonOf(spec.target()) + "）");
            return;
        }
        spec.action().execute(ec, targets, spec.value());
    }

    private static String reasonOf(EffectTarget t) {
        return switch (t) {
            case SELF -> "自己已倒下";
            case OPPONENT -> "沒有對手或對手已倒下";
            case ALL_ALLIES, ALL_ENEMIES -> "沒有存活的角色";
            case THIS_DICE, NEXT_DICE, AFTER_DICE, CARD_DICE -> "沒有符合的骰子";
            case OPP_THIS_DICE, OPP_NEXT_DICE, OPP_CARD_DICE -> "沒有對手的骰子或沒有符合的骰子";
        };
    }

    // ---------- 對象解析 ----------
    private ResolvedTargets resolve(EffectContext ec, EffectSpec spec) {
        if (spec.target().kind() == TargetKind.CHARACTER) {
            return ResolvedTargets.ofCharacters(characters(ec, spec.target()));
        }
        return ResolvedTargets.ofDice(dice(ec, spec.target(), spec.filter()));
    }

    private List<GameCharacter> characters(EffectContext ec, EffectTarget target) {
        List<GameCharacter> out = new ArrayList<>();
        switch (target) {
            case SELF -> addAlive(out, ec.actor);
            case OPPONENT -> addAlive(out, ec.opponent);
            case ALL_ALLIES -> out.addAll(ctx.aliveOf(ctx.isAlly(ec.actor) ? ctx.getAllies() : ctx.getEnemies()));
            case ALL_ENEMIES -> out.addAll(ctx.aliveOf(ctx.isAlly(ec.actor) ? ctx.getEnemies() : ctx.getAllies()));
            default -> throw new IllegalStateException("不是角色對象：" + target);
        }
        return out;
    }

    private static void addAlive(List<GameCharacter> out, GameCharacter c) {
        if (c != null && c.isAlive()) {
            out.add(c);
        }
    }

    private static List<DiceSlot> dice(EffectContext ec, EffectTarget target, DiceFilter filter) {
        CardRun.Slot self = (CardRun.Slot) ec.slot;
        CardRun.Slot opp = (CardRun.Slot) ec.opponentSlot;
        CardRun ownRun = (CardRun) ec.card;
        CardRun oppRun = (CardRun) ec.opponentCard;
        return switch (target) {
            case THIS_DICE -> self == null ? List.of() : filtered(List.of(self), filter);
            case NEXT_DICE -> first(after(self, filter));
            case AFTER_DICE -> after(self, filter);
            case CARD_DICE -> ownRun == null ? List.of() : filtered(ownRun.slots, filter);
            case OPP_THIS_DICE -> opp == null ? List.of() : filtered(List.of(opp), filter);
            case OPP_NEXT_DICE -> first(after(opp, filter));
            case OPP_CARD_DICE -> oppRun == null ? List.of() : filtered(oppRun.slots, filter);
            default -> throw new IllegalStateException("不是骰子對象：" + target);
        };
    }

    /** 同一張卡、同一類（主動骰 / 反擊骰）、排在 from 後面，且符合 filter 的骰子（先篩選、再依位置）。 */
    private static List<DiceSlot> after(CardRun.Slot from, DiceFilter filter) {
        if (from == null) {
            return List.of();
        }
        List<DiceSlot> out = new ArrayList<>();
        boolean counter = from.dice().isCounter();
        for (CardRun.Slot s : from.run().slots) {
            if (s.index > from.index && s.dice().isCounter() == counter && filter.matches(s.dice())) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<DiceSlot> filtered(List<CardRun.Slot> slots, DiceFilter filter) {
        List<DiceSlot> out = new ArrayList<>();
        for (CardRun.Slot s : slots) {
            if (filter.matches(s.dice())) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<DiceSlot> first(List<DiceSlot> list) {
        return list.isEmpty() ? List.of() : List.of(list.get(0));
    }
}
