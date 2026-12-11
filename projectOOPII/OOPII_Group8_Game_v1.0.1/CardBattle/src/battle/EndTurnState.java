package battle;

import entity.GameCharacter;
import entity.StatusType;

/**
 * 結束階段：盤面清理（用過的牌進棄牌堆、骰子清空、反擊池清空、強壯換算）、勝負判定，沒分出勝負就進入下一回合。
 * 勝負規則見 {@link BattleContext#evaluateResult()}；戰鬥沒有回合數上限，也沒有平手。
 * 多波次：目前這波敵人全滅、我方有人存活、且還有下一波時，換下一波登場並直接進入下一回合。
 */
public class EndTurnState implements BattleState {

    @Override
    public String getName() {
        return "結束階段 (EndTurnState)";
    }

    @Override
    public void handle(BattleContext ctx) {
        for (GameCharacter c : ctx.allCharacters()) {
            c.discardUsedCards();
            c.clearCounterPool();          // 反擊池只在當回合有效
            c.advanceStatuses();           // 當回合強壯清空，下回合強壯轉入
        }
        for (GameCharacter c : ctx.allCharacters()) {
            if (c.isAlive() && !c.statusSnapshot().isEmpty()) {
                // 有任何狀態時列出全部狀態（StatusType 的順序），格式「名稱 N 層」；與基準戰鬥紀錄的格式一致
                StringBuilder sb = new StringBuilder("[狀態] " + c.getName() + "：");
                StatusType[] types = StatusType.values();
                for (int i = 0; i < types.length; i++) {
                    sb.append(i == 0 ? "" : "、").append(types[i].displayName()).append(' ')
                            .append(c.getStatus(types[i])).append(" 層");
                }
                ctx.log(sb.append("（下回合）").toString());
            }
        }

        BattleResult result = ctx.evaluateResult();
        if (result != null) {
            if (result == BattleResult.ENEMY_WIN && ctx.isSideDefeated(ctx.getEnemies())) {
                ctx.log("雙方同時全滅：依規則視為我方敗北。");
            }
            ctx.finish(result);
        } else if (ctx.isSideDefeated(ctx.getEnemies()) && ctx.hasNextWave()) {
            ctx.log("第 " + ctx.getWaveIndex() + " 波敵人全部倒下！");
            ctx.advanceWave();                     // 我方延續目前狀態（HP、Cost、手牌、牌庫、狀態、總回合數）
            ctx.nextTurn();
            ctx.setState(new PrepareState());
        } else {
            ctx.log("回合結束，盤面已清理。");
            ctx.nextTurn();
            ctx.setState(new PrepareState());
        }
    }
}
