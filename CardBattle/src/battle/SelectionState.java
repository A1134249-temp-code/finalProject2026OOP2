package battle;

import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 配置階段：指令迴圈。每次配置 / 取消都會重算目標並重印盤面，直到玩家確認開打。 */
public class SelectionState implements BattleState {

    /** 骰子查詢結果：成功時 die 不為 null，失敗時 error 不為 null。 */
    private record Lookup(SpeedDice die, String error) {
    }

    @Override
    public String getName() {
        return "配置階段 (SelectionState)";
    }

    @Override
    public void handle(BattleContext ctx) {
        ctx.refreshTargeting();
        BoardRenderer.render(ctx);
        ctx.log("(輸入 help 查看指令說明)");

        boolean confirmed = false;
        while (!confirmed) {
            Optional<String> input = ctx.getCommandSource().nextCommand(ctx);
            if (input.isEmpty()) {
                ctx.log("(輸入已結束，視為確認開打)");
                break;
            }
            String line = input.get().trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] t = line.split("\\s+");
            switch (t[0].toLowerCase()) {
                case "set", "s", "配置" -> applyResult(ctx, t.length == 4
                        ? assign(ctx, t[1], t[2], t[3])
                        : "格式: set <我方骰> <手牌編號> <敵方骰>");
                case "cancel", "c", "取消" -> applyResult(ctx, t.length == 2
                        ? cancel(ctx, t[1])
                        : "格式: cancel <我方骰>");
                case "confirm", "ok", "確認開打" -> confirmed = true;
                case "show", "盤面" -> BoardRenderer.render(ctx);
                case "help", "h", "說明" -> BoardRenderer.printHelp(ctx);
                default -> ctx.reportCommandError("未知指令「" + t[0] + "」，輸入 help 查看說明。");
            }
        }

        lockBoard(ctx);
        ctx.setState(new ClashState());
    }

    /** error 為 null 代表成功：重算目標並重印盤面；否則只印錯誤訊息。 */
    private void applyResult(BattleContext ctx, String error) {
        if (error != null) {
            ctx.reportCommandError(error);
            return;
        }
        ctx.refreshTargeting();
        BoardRenderer.render(ctx);
    }

    private String assign(BattleContext ctx, String dieText, String cardText, String targetText) {
        Lookup mine = findDice(ctx.getAllies(), dieText);
        if (mine.error() != null) {
            return mine.error();
        }
        Lookup theirs = findDice(ctx.getEnemies(), targetText);
        if (theirs.error() != null) {
            return theirs.error();
        }

        SpeedDice die = mine.die();
        SpeedDice target = theirs.die();
        GameCharacter owner = die.getOwner();       // 卡牌與 Cost 都以骰子的擁有者為準
        List<Card> hand = owner.getHand();

        int cardNo = parseNumber(cardText);
        if (cardNo < 1 || cardNo > hand.size()) {
            return owner.getName() + " 的手牌編號必須在 1~" + hand.size();
        }
        Card card = hand.get(cardNo - 1);

        SpeedDice holder = owner.findDiceHolding(card);
        if (holder != null && holder != die) {
            return card.getName() + " 已經配置在 " + holder.getLabel() + "，請先取消。";
        }
        int committed = owner.equippedCost() - (die.isLoaded() ? die.getEquippedCard().getCost() : 0);
        if (committed + card.getCost() > owner.getCost()) {
            return owner.getName() + " 的 Cost 不足：已預約 " + committed + "，這張牌要 " + card.getCost()
                    + "，目前只有 " + owner.getCost() + "。";
        }

        die.assign(card, target, ctx.nextAssignSeq());
        return null;
    }

    private String cancel(BattleContext ctx, String dieText) {
        Lookup mine = findDice(ctx.getAllies(), dieText);
        if (mine.error() != null) {
            return mine.error();
        }
        SpeedDice die = mine.die();
        if (!die.isLoaded()) {
            return die.getFullLabel() + " 本來就是空載。";
        }
        die.unassign();
        return null;
    }

    /**
     * 在指定陣營的存活角色中尋找骰子。
     * 支援 "P2"、"2"（數字會自動補上該陣營的骰子前綴）、"勇者.P2"。
     */
    private Lookup findDice(List<GameCharacter> side, String token) {
        String name = null;
        String label = token.trim();
        int dot = label.lastIndexOf('.');
        if (dot >= 0) {
            name = label.substring(0, dot);
            label = label.substring(dot + 1);
        }
        if (label.matches("\\d+") && !side.isEmpty()) {
            label = side.get(0).getDicePrefix() + label;
        }

        List<SpeedDice> found = new ArrayList<>();
        for (GameCharacter c : side) {
            if (!c.isAlive() || (name != null && !c.getName().equalsIgnoreCase(name))) {
                continue;
            }
            for (SpeedDice d : c.getSpeedDice()) {
                if (d.getLabel().equalsIgnoreCase(label)) {
                    found.add(d);
                }
            }
        }
        if (found.isEmpty()) {
            return new Lookup(null, "找不到骰子「" + token + "」（已倒下的角色不能選）");
        }
        if (found.size() > 1) {
            SpeedDice sample = found.get(0);
            return new Lookup(null, "「" + token + "」不明確，請寫成「角色名.骰子」，例如 "
                    + sample.getOwner().getName() + "." + sample.getLabel());
        }
        return new Lookup(found.get(0), null);
    }

    private int parseNumber(String text) {
        String digits = text.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? -1 : Integer.parseInt(digits);
    }

    /** 確認開打：真正扣除每位角色的 Cost，鎖定盤面。 */
    private void lockBoard(BattleContext ctx) {
        ctx.refreshTargeting();
        for (GameCharacter c : ctx.allCharacters()) {
            if (c.isAlive()) {
                c.spendCost(c.equippedCost());
            }
        }
        ctx.log("盤面已鎖定，各角色支付 Cost，準備交鋒！");
    }
}
