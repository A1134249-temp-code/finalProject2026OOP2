package strategy;

/**
 * 骰種策略：一種骰子「如何結算」的全部規則。
 * 無狀態，全遊戲共用單例（見 {@link DiceStrategies}）。ClashState 只透過這些方法判斷骰種差異，
 * 不必自己判斷 isEvade / isGuard / isDefense。
 */
public interface DiceStrategy {

    DamageType type();

    /** 斬擊 / 突刺 / 打擊 / 防禦 / 閃避。 */
    String name();

    /** 點數 -> 傷害（防禦型回傳 0）。 */
    int calculateDamage(int power, ResistanceProvider target);

    /** 拼點勝利時，對敗方造成的結果。 */
    WinOutcome onWin(DiceStrategy loser);

    /** 拼點落敗時，可抵銷的傷害（防禦：自己的點數；其餘 0）。 */
    default int reductionWhenLosing(int ownPower) {
        return 0;
    }

    /** 勝利後是否留在原地，繼續和對方下一顆骰子拼點（閃避對進攻骰）。 */
    default boolean retainedAfterWin(DiceStrategy loser) {
        return false;
    }

    /** 在反擊池中勝利後是否留在池頭（閃避 true；反擊骰另由 counter 旗標決定）。 */
    default boolean staysInPoolAfterWin() {
        return false;
    }

    /** 與對方相遇時是否互不構成傷害、雙方直接消耗（閃避 vs 防禦型）。 */
    default boolean neutralWith(DiceStrategy other) {
        return false;
    }

    /** 沒有對手骰子可拼、從未使用過時，是否進入反擊池（防禦型 true）。 */
    default boolean poolsWhenIdle() {
        return false;
    }

    // ---- 舊名稱（相容既有呼叫端與檢查程式）----
    default String getName() {
        return name();
    }

    default DamageType getDamageType() {
        return type();
    }
}
