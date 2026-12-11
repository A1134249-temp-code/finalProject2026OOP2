package battle;

import java.util.List;

/**
 * 一場戰鬥的重播：seed + 每回合的最終配置（依 assignSeq 由小到大）。
 * 選牌階段不消耗亂數、配置也不會把卡移出手牌，所以「同一個 seed + 依序重新配置每回合的最終配置」就能還原同一場戰鬥。
 *
 * @param v           格式版本（目前 1）
 * @param rules       錄製時 Client 的規則版本（data.GameVersion.RULES_VERSION）
 * @param seed        戰鬥 seed
 * @param dataVersion 錄製時的遊戲資料整體指紋（data.DataFingerprint）
 * @param turns       turns.get(i) = 第 i+1 回合的最終配置；空清單 = 這回合沒有配置任何卡
 */
public record Replay(int v, int rules, long seed, String dataVersion, List<List<ReplayStep>> turns) {

    public static final int FORMAT_VERSION = 1;

    public Replay {
        dataVersion = dataVersion == null ? "" : dataVersion;
        turns = turns.stream().map(List::copyOf).toList();
    }

    public int turnCount() {
        return turns.size();
    }
}
