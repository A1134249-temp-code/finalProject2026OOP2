package battle;

import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 錄製重播：包住真正的指令來源（Decorator），不改變任何指令，只在旁邊記錄。
 * <pre>
 * 1. 每次 SelectionState 要下一個指令時轉交給 inner，原封不動回傳。
 * 2. 取走的指令是「確認開打」時，快照這回合的最終配置：
 *    存活的我方角色 -> 已配置且有目標的速度骰 -> 依 assignSeq（配置先後）排序。
 * 3. 每顆骰子記成一筆 ReplayStep：[我方骰, 手牌編號（1 起算）, 卡牌 id, 敵方骰]。
 * 4. 戰鬥結束後 {@link #toReplay} 加上 seed、資料版本、規則版本，組成可上傳的 Replay。
 * </pre>
 * 只記最終配置，所以反悔步驟（先配置、取消、改配）自動被排除；選牌不消耗亂數，
 * 因此「同一個 seed + 每回合的最終配置」就能在伺服器上重演出同一場戰鬥。
 */
public final class ReplayRecorder implements CommandSource {

    private final CommandSource inner;
    private final List<List<ReplayStep>> turns = new ArrayList<>();

    public ReplayRecorder(CommandSource inner) {
        this.inner = inner;
    }

    @Override
    public Optional<String> nextCommand(BattleContext ctx) {
        Optional<String> c = inner.nextCommand(ctx);
        if (c.isPresent() && isConfirm(c.get())) {
            turns.add(snapshot(ctx));
        }
        return c;
    }

    /** 和 SelectionState 一致：confirm / ok / 確認開打（不分大小寫、去頭尾空白）。 */
    public static boolean isConfirm(String command) {
        String t = command.trim().toLowerCase();
        return t.equals("confirm") || t.equals("ok") || t.equals("確認開打");
    }

    private static List<ReplayStep> snapshot(BattleContext ctx) {
        List<SpeedDice> loaded = new ArrayList<>();
        for (GameCharacter c : ctx.aliveOf(ctx.getAllies())) {
            for (SpeedDice d : c.getSpeedDice()) {
                if (d.isLoaded() && d.getDeclaredTarget() != null) {
                    loaded.add(d);
                }
            }
        }
        loaded.sort(Comparator.comparingInt(SpeedDice::getAssignSeq));
        List<ReplayStep> steps = new ArrayList<>();
        for (SpeedDice d : loaded) {
            GameCharacter owner = d.getOwner();
            int handIndex = owner.getHand().indexOf(d.getEquippedCard()) + 1;   // Card 沒覆寫 equals：比對的是同一個物件
            steps.add(new ReplayStep(ref(d), handIndex, d.getEquippedCard().id(), ref(d.getDeclaredTarget())));
        }
        return steps;
    }

    static String ref(SpeedDice die) {
        return die.getOwner().getName() + "." + die.getLabel();
    }

    /** 目前已錄到的回合數。 */
    public int turnCount() {
        return turns.size();
    }

    public Replay toReplay(long seed, String dataVersion, int rulesVersion) {
        return new Replay(Replay.FORMAT_VERSION, rulesVersion, seed, dataVersion, turns);
    }
}
