package battle;

import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayList;
import java.util.List;

/** 把盤面與「預期交鋒預覽」依陣營分組轉成文字。只負責輸出，不修改任何遊戲資料。 */
public final class BoardRenderer {

    private BoardRenderer() {
    }

    public static void render(BattleContext ctx) {
        if (!ctx.isLogging()) {         // 盤面只是文字輸出、不改任何狀態，沒人看就不組字串
            return;
        }
        ctx.log("");
        ctx.log("------------- 第 " + ctx.getTurn() + " 回合 · 配置階段 -------------");
        renderSide(ctx, "【我方陣營】", ctx.getAllies(), true);
        renderSide(ctx, "【敵方陣營】", ctx.getEnemies(), false);

        ctx.log("【我方手牌】");
        for (GameCharacter c : ctx.aliveOf(ctx.getAllies())) {
            ctx.log("[" + c.getName() + "]");
            List<Card> hand = c.getHand();
            if (hand.isEmpty()) {
                ctx.log("  (沒有手牌)");
            }
            for (int i = 0; i < hand.size(); i++) {
                SpeedDice holder = c.findDiceHolding(hand.get(i));
                String mark = holder == null ? "" : "   <- 已配置於 " + holder.getLabel();
                ctx.log("  [" + (i + 1) + "] " + hand.get(i) + mark);
            }
        }

        ctx.log("【預期交鋒預覽】");
        for (String line : previewLines(ctx)) {
            ctx.log(line);
        }
    }

    public static void printHelp(BattleContext ctx) {
        ctx.log("指令說明:");
        ctx.log("  set <我方骰> <該角色的手牌編號> <敵方骰>   配置卡牌並指定目標 (別名: s / 配置)");
        ctx.log("  cancel <我方骰>                            取消該骰子的配置 (別名: c / 取消)");
        ctx.log("  confirm                                    鎖定盤面、開始交鋒 (別名: ok / 確認開打)");
        ctx.log("  show                                       重新顯示盤面 (別名: 盤面)");
        ctx.log("  骰子寫法: P2 或 2（全場只有一顆符合時）；有多個角色都有 P2 時，請寫「角色名.P2」。");
        ctx.log("  範例: set P2 1 E1   /   set 勇者.P2 1 木偶A.E1");
    }

    private static void renderSide(BattleContext ctx, String title, List<GameCharacter> side, boolean isAllySide) {
        ctx.log(title);
        for (GameCharacter c : side) {
            if (!c.isAlive()) {
                ctx.log("[" + c.getName() + "] HP: 0/" + c.getMaxHp() + "  (已倒下)");
                continue;
            }
            String reserved = isAllySide ? " (已預約 " + c.equippedCost() + ")" : "";
            ctx.log(String.format("[%s] HP: %d/%d  Cost: %d/%d%s  牌庫%d 棄牌%d",
                    c.getName(), c.getHp(), c.getMaxHp(), c.getCost(), c.getMaxCost(), reserved,
                    c.getDrawPileSize(), c.getDiscardPileSize()));
            for (SpeedDice d : c.getSpeedDice()) {
                ctx.log("  " + describe(d));
            }
        }
    }

    private static String describe(SpeedDice d) {
        if (!d.isLoaded()) {
            return d + " [空載]";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(d).append(" [").append(d.getEquippedCard()).append("]");
        SpeedDice target = d.getTargetDice();
        sb.append(" -> 目標: ").append(target == null ? "無" : target.getFullLabel());
        if (d.getDeclaredTarget() != null && target != d.getDeclaredTarget()) {
            sb.append("  (原意圖 ").append(d.getDeclaredTarget().getFullLabel()).append("，已被攔截)");
        }
        return sb.toString();
    }

    private static List<String> previewLines(BattleContext ctx) {
        List<String> out = new ArrayList<>();

        for (String event : ctx.getTargetingEvents()) {
            out.add("  * " + event);
        }

        boolean any = false;
        for (SpeedDice d : ctx.globalDiceList()) {
            SpeedDice t = d.getTargetDice();
            if (!d.isLoaded() || t == null) {
                continue;
            }
            any = true;
            boolean mutual = t.isLoaded() && t.getTargetDice() == d;
            if (mutual) {
                if (ctx.isAlly(d.getOwner())) {   // 每組拼點只列一次
                    out.add("  [拼點]   " + d.describe() + " <=> " + t.describe());
                }
            } else {
                out.add("  [單方面] " + d.describe() + " -> " + t.getOwner().getName() + "（" + explain(t) + "）");
            }
        }
        if (!any) {
            out.add("  (尚未配置任何卡牌)");
        }
        return out;
    }

    private static String explain(SpeedDice t) {
        if (!t.isLoaded()) {
            return t.getLabel() + " 空載，無法應戰";
        }
        SpeedDice next = t.getTargetDice();
        return t.getLabel() + " 正針對 " + (next == null ? "無" : next.getFullLabel()) + "，並未與其交鋒";
    }
}
