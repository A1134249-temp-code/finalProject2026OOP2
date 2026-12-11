package gui.view;

import entity.SpeedDice;

import java.awt.Color;

/**
 * 「如果我把這顆骰子指向那顆敵方骰子，會發生什麼事？」的唯讀預測。
 *
 * 規則與 Model 的 TargetingResolver 相同（直接應戰 / 嚴格大於才攔截 / 空載目標），
 * 但只讀取、絕不修改 Model，所以滑鼠懸停預覽不會污染真正的戰局資料。
 * （實際配置仍由 Model 在收到 set 指令後重新判定。）
 */
final class ClashPredictor {

    record Prediction(boolean clash, String pill, Color pillColor, String message) {
    }

    private ClashPredictor() {
    }

    static Prediction predict(SpeedDice mine, SpeedDice enemy) {
        // 規則五：空載的敵方骰子沒有攻擊可攔
        if (!enemy.isLoaded()) {
            return new Prediction(false, "單方面", Theme.TL_ALLY,
                    enemy.getFullLabel() + " 空載，沒有攻擊可以攔截：將對 " + enemy.getOwner().getName() + " 發動單方面攻擊。");
        }
        // 規則一：直接應戰
        if (enemy.getDeclaredTarget() == mine) {
            return new Prediction(true, "拼點", Theme.TL_CLASH,
                    enemy.getFullLabel() + " 正指向 " + mine.getFullLabel() + "：直接應戰，無視速度，必定拼點。");
        }
        SpeedDice current = enemy.getTargetDice();
        String currentLabel = current == null ? "無" : current.getFullLabel();

        // 規則二：速度嚴格大於 -> 攔截成功
        if (mine.getSpeed() > enemy.getSpeed()) {
            String note = "";
            if (current != null && current != mine && current.isLoaded()
                    && current.getTargetDice() == enemy && current.getOwner() != enemy.getOwner()) {
                note = "（原本與它拼點的 " + current.getFullLabel() + " 會降級為單方面攻擊）";
            }
            return new Prediction(true, "拼點", Theme.TL_CLASH,
                    "速度 " + mine.getSpeed() + " > " + enemy.getSpeed() + "：攔截成功。" + enemy.getFullLabel()
                            + " 的目標由 " + currentLabel + " 轉移到 " + mine.getFullLabel() + "，將拼點。" + note);
        }
        // 規則三：攔截失敗
        return new Prediction(false, "單方面", Theme.TL_ALLY,
                "速度 " + mine.getSpeed() + " 未嚴格大於 " + enemy.getSpeed() + "：攔截失敗，只能單方面攻擊。"
                        + enemy.getFullLabel() + " 仍指向 " + currentLabel + "。");
    }
}
