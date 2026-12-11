package server;

import battle.Replay;
import data.LeaderboardEntry;
import net.ServerRejectedException;

/**
 * 成績上傳的驗證：正式環境 = 格式（ScoreValidator）-> 規則 / 資料版本 -> 進度（ProgressionVerifier）-> 重播（ReplayVerifier）。
 * 測試可以注入只檢查格式的 {@link FormatOnlyVerifier}（NetCheck 用來偽造回合數，測試排名、改名、限流）。
 * 通過時正常返回並回傳驗證結果；不通過丟 ServerRejectedException（錯誤碼見 net.Protocol）。
 */
public interface ScoreVerifier extends AutoCloseable {

    /** 一次上傳請求的內容。replay 可為 null（pv &lt; 2 或沒有夾帶）。snapshot = 這個請求開始時取得的現行資料。 */
    record Submission(String transferCode, LeaderboardEntry entry, Replay replay, int pv,
                      GameDataRepository.Snapshot snapshot) {
    }

    /** 通過時的結果：verified = 是否經過重播驗證；dataVersion = 驗證時使用的資料版本（沒有重播時為空字串）。 */
    record Verdict(boolean verified, String dataVersion) {
    }

    Verdict verify(Submission s) throws ServerRejectedException;

    /** 釋放資源（例如重播執行緒池）；GameServer.close() 時呼叫。 */
    @Override
    default void close() {
    }
}
