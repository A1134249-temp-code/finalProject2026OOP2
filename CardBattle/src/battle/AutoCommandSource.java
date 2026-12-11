package battle;

import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Random;

/** 自動產生指令的玩家（測試 / 展示用）：每位我方角色各自隨機配置，並傾向應戰正在鎖定自己的敵方骰子。 */
public class AutoCommandSource implements CommandSource {

    private final Random random;
    private final Queue<String> queue = new ArrayDeque<>();
    private int plannedTurn = -1;

    public AutoCommandSource(Random random) {
        this.random = random;
    }

    @Override
    public Optional<String> nextCommand(BattleContext ctx) {
        if (ctx.getTurn() != plannedTurn) {
            plan(ctx);
            plannedTurn = ctx.getTurn();
        }
        String cmd = queue.isEmpty() ? "confirm" : queue.poll();
        ctx.log("指令> " + cmd + "   (自動)");
        return Optional.of(cmd);
    }

    private void plan(BattleContext ctx) {
        queue.clear();
        List<SpeedDice> enemyDice = ctx.aliveDice(ctx.getEnemies());
        if (enemyDice.isEmpty()) {
            return;
        }

        for (GameCharacter me : ctx.aliveOf(ctx.getAllies())) {
            List<Card> unused = new ArrayList<>(me.getHand());
            int budget = me.getCost();

            for (SpeedDice mine : me.getSpeedDice()) {
                final int remaining = budget;
                List<Card> affordable = unused.stream().filter(c -> c.getCost() <= remaining).toList();
                if (affordable.isEmpty()) {
                    continue;
                }
                Card card = affordable.get(random.nextInt(affordable.size()));
                unused.remove(card);
                budget -= card.getCost();

                SpeedDice target = enemyDice.get(random.nextInt(enemyDice.size()));
                if (random.nextInt(10) < 6) {
                    for (SpeedDice e : enemyDice) {
                        if (e.isLoaded() && e.getDeclaredTarget() == mine) {   // 直接應戰
                            target = e;
                            break;
                        }
                    }
                }
                queue.add("set " + ref(mine) + " " + (me.getHand().indexOf(card) + 1) + " " + ref(target));
            }
        }
    }

    private String ref(SpeedDice die) {
        return die.getOwner().getName() + "." + die.getLabel();
    }
}
