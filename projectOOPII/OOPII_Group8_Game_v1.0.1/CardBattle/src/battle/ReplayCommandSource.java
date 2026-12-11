package battle;

import entity.Card;
import entity.GameCharacter;

import java.util.List;
import java.util.Optional;

/**
 * 重播指令來源：依序送出每回合的「set …」與「confirm」。
 *  - 送出 set 前先檢查「這格手牌真的是這張卡」（hand.get(編號 - 1).id() == 卡牌 id），不符 -> replay_illegal。
 *  - 指令用完時**丟例外**而不是回傳 empty（empty 在 SelectionState 裡等於「確認開打」）：
 *    回合數已超過宣告值還被要求下一個指令 = 戰鬥沒有在宣告的回合內結束 -> replay_mismatch。
 *    因此不依賴計時器，就保證重播一定會停止。
 * 需搭配 BattleContext 的嚴格模式（setStrictCommands(true)），讓不合法的指令也直接丟例外。
 */
public final class ReplayCommandSource implements CommandSource {

    private final List<List<ReplayStep>> turns;
    private int turnIndex;
    private int stepIndex;

    public ReplayCommandSource(Replay replay) {
        this.turns = replay.turns();
    }

    @Override
    public Optional<String> nextCommand(BattleContext ctx) {
        if (turnIndex >= turns.size()) {
            throw new ReplayRejectedException("replay_mismatch",
                    "重播只有 " + turns.size() + " 回合，但戰鬥在第 " + turns.size() + " 回合後還沒有結束");
        }
        List<ReplayStep> steps = turns.get(turnIndex);
        if (stepIndex < steps.size()) {
            ReplayStep s = steps.get(stepIndex++);
            checkHand(ctx, s);
            return Optional.of(s.command());
        }
        turnIndex++;
        stepIndex = 0;
        return Optional.of("confirm");
    }

    private void checkHand(BattleContext ctx, ReplayStep s) {
        int dot = s.die().lastIndexOf('.');
        String name = dot < 0 ? "" : s.die().substring(0, dot);
        GameCharacter owner = null;
        for (GameCharacter c : ctx.aliveOf(ctx.getAllies())) {
            if (c.getName().equals(name)) {
                owner = c;
                break;
            }
        }
        String where = "第 " + (turnIndex + 1) + " 回合第 " + stepIndex + " 筆";
        if (owner == null) {
            throw new ReplayRejectedException("replay_illegal", where + "：找不到存活的我方角色「" + name + "」");
        }
        List<Card> hand = owner.getHand();
        if (s.handIndex() < 1 || s.handIndex() > hand.size()) {
            throw new ReplayRejectedException("replay_illegal", where + "：手牌編號 " + s.handIndex() + " 超出範圍（1~" + hand.size() + "）");
        }
        Card card = hand.get(s.handIndex() - 1);
        if (!card.id().equals(s.cardId())) {
            throw new ReplayRejectedException("replay_illegal", where + "：手牌第 " + s.handIndex() + " 張是 "
                    + card.id() + "，不是 " + s.cardId());
        }
    }

    /** 是否剛好用完所有回合（每一回合的配置與確認都送出了）。 */
    public boolean isExhausted() {
        return turnIndex == turns.size() && stepIndex == 0;
    }

    public int turnsConsumed() {
        return turnIndex;
    }
}
