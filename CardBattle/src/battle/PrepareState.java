package battle;

import entity.GameCharacter;

import java.util.List;

/**
 * 準備階段：恢復 Cost、抽牌、擲速度骰子並「立刻排序」，最後產生敵方 AI 的攻擊意圖。
 * 排序後每個角色的 P1 / E1 永遠是自己最快的骰子。
 */
public class PrepareState implements BattleState {

    private static final int INITIAL_HAND = 4;
    private static final int DRAW_PER_TURN = 1;

    @Override
    public String getName() {
        return "準備階段 (PrepareState)";
    }

    @Override
    public void handle(BattleContext ctx) {
        ctx.log("");
        ctx.log("========== 第 " + ctx.getTurn() + " 回合 ==========");

        for (GameCharacter c : ctx.allCharacters()) {
            if (!c.isAlive()) {
                continue;
            }
            if (ctx.getTurn() == 1) {
                c.shuffleDeck();
                c.draw(INITIAL_HAND);
            } else {
                c.regenCost();
                c.draw(DRAW_PER_TURN);
            }
            c.rollSpeedDice();
            c.sortSpeedDice();      // 擲完立刻排序（由大到小）並重新編號
        }

        // 排序之後才產生意圖（意圖指向的是骰子物件本身，不受編號影響）
        List<GameCharacter> aliveAllies = ctx.aliveOf(ctx.getAllies());
        for (GameCharacter enemy : ctx.aliveOf(ctx.getEnemies())) {
            enemy.planIntents(aliveAllies);
        }

        ctx.setState(new SelectionState());
    }

}
