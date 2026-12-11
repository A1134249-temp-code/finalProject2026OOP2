package data;

import java.io.IOException;
import java.util.List;

/**
 * 排行榜服務介面。Server 端由 {@code server.LeaderboardStore}（檔案）實作，
 * Client 端由 {@code net.RemoteLeaderboard}（Socket）實作；GUI 與流程控制只依賴 {@code net.OnlineService}。
 * 「誰是誰」一律由繼承碼決定，名稱 / Tag 只是顯示用。
 */
public interface LeaderboardService {

    enum SubmitResult {
        /** 這位玩家在這一關第一次上榜。 */
        ADDED,
        /** 比自己原本的紀錄更快，已更新。 */
        IMPROVED,
        /** 沒有比自己原本的紀錄更快，不更動榜單。 */
        NOT_IMPROVED
    }

    /**
     * 某關的查詢結果：前 N 名、查詢者自己的名次（1 起算，沒通關為 0）與自己的最佳紀錄（沒有為 null）。
     */
    record Board(List<LeaderboardEntry> top, int myRank, LeaderboardEntry mine) {
        public Board {
            top = List.copyOf(top);
        }
    }

    /** 送出成績。每位玩家（以繼承碼辨識）每關只留最佳一筆。 */
    SubmitResult submit(String transferCode, LeaderboardEntry entry) throws IOException;

    /**
     * 送出成績並附上重播。預設實作忽略重播（Server 端的 LeaderboardStore 在驗證之後才被呼叫）；
     * Client 端的 net.RemoteLeaderboard 會把重播一起送出。
     */
    default SubmitResult submit(String transferCode, LeaderboardEntry entry, battle.Replay replay) throws IOException {
        return submit(transferCode, entry);
    }

    /** 某關排行（回合數少者在前；同回合先達成者在前）最多 limit 筆，加上 transferCode 這位玩家的名次。 */
    Board query(String levelId, int limit, String transferCode) throws IOException;
}
