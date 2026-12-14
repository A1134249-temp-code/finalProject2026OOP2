package battle;

import entity.SpeedDice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 目標與攔截判定（規則一～規則五）。
 *
 * 每次盤面變動都「從頭重算」：
 *   1. 敵方骰子的實際目標先回到 AI 的原始意圖
 *   2. 我方骰子依「配置順序」逐顆套用，後配置者覆蓋先配置者（規則四）
 * 因此不論玩家怎麼反覆修改，結果永遠只由「目前的配置」決定。
 * 傳入的清單是各陣營「所有存活角色」的速度骰子（不論屬於哪個角色）。
 */
public final class TargetingResolver {

    private TargetingResolver() {
    }

    /** @return 這次判定產生的說明訊息（用於預覽） */
    public static List<String> resolve(List<SpeedDice> allyDice, List<SpeedDice> enemyDice) {
        return resolve(allyDice, enemyDice, true);
    }

    /**
     * describe = false 時只設定目標、不組說明訊息（回傳空清單）：訊息只有戰鬥紀錄會用，
     * 不記錄的戰鬥（Server 重播驗證、批次模擬）不必花時間組字串。describe 只影響回傳的訊息，不影響設定的目標。
     */
    public static List<String> resolve(List<SpeedDice> allyDice, List<SpeedDice> enemyDice, boolean describe) {
        List<String> events = describe ? new ArrayList<>() : null;

        for (SpeedDice e : enemyDice) {
            e.setTargetDice(e.isLoaded() ? e.getDeclaredTarget() : null);
        }
        for (SpeedDice p : allyDice) {
            p.setTargetDice(null);
        }

        List<SpeedDice> ordered = allyDice.stream()
                .filter(p -> p.isLoaded() && p.getDeclaredTarget() != null)
                .sorted(Comparator.comparingInt(SpeedDice::getAssignSeq))
                .toList();

        for (SpeedDice p : ordered) {
            SpeedDice e = p.getDeclaredTarget();
            p.setTargetDice(e);

            // 規則五：目標是空載骰子，沒有攻擊可攔，只能單方面攻擊
            if (!e.isLoaded()) {
                if (describe) {
                    events.add(p.describe() + " 指向空載的 " + e.describe() + "：將對其發動單方面攻擊。");
                }
                continue;
            }

            // 規則一：直接應戰（e 原本就指向 p），無條件合法
            if (e.getDeclaredTarget() == p) {
                SpeedDice old = e.getTargetDice();
                e.setTargetDice(p);
                if (describe && old != p) {
                    events.add(p.describe() + " 直接應戰 " + e.describe() + "：" + e.getFullLabel()
                            + " 重新鎖定 " + p.getFullLabel() + " 並拼點。" + demoteNote(old, e));
                } else if (describe) {
                    events.add(p.describe() + " 直接應戰 " + e.describe() + "：雙方鎖定，將進行拼點。");
                }
                continue;
            }

            // 規則二 / 三 / 四：嘗試攔截，速度必須「嚴格大於」
            if (p.getSpeed() > e.getSpeed()) {
                SpeedDice old = e.getTargetDice();
                e.setTargetDice(p);
                if (describe) {
                    events.add(p.describe() + " 攔截 " + e.describe() + " 成功：" + e.getFullLabel() + " 的目標由 "
                            + (old == null ? "無" : old.getFullLabel()) + " 轉移到 " + p.getFullLabel() + "，將拼點。"
                            + demoteNote(old, e));
                }
            } else if (describe) {
                events.add(p.describe() + " 攔截 " + e.describe() + " 失敗（速度必須嚴格大於對方）："
                        + e.getFullLabel() + " 仍指向 "
                        + (e.getTargetDice() == null ? "無" : e.getTargetDice().getFullLabel())
                        + "，" + p.getFullLabel() + " 只能單方面攻擊。");
            }
        }
        return events == null ? List.of() : events;
    }

    /** 被搶走目標的舊骰子：若它原本正在和 e 拼點，則降級為單方面攻擊；否則只是變安全。 */
    private static String demoteNote(SpeedDice old, SpeedDice e) {
        if (old == null) {
            return "";
        }
        if (old.isLoaded() && old.getTargetDice() == e && old.getOwner() != e.getOwner()) {
            return " 原本與 " + e.getFullLabel() + " 拼點的 " + old.describe() + " 降級為單方面攻擊。";
        }
        return " " + old.getFullLabel() + " 暫時脫離攻擊。";
    }
}
