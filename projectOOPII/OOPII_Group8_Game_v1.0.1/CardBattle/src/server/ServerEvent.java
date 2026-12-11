package server;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 伺服器事件：由連線執行緒送出，給管理介面的事件日誌、統計與命令列輸出使用。
 *
 * @param time    發生時間
 * @param kind    類別
 * @param remote  來源（IP；伺服器自己為 "-"）
 * @param message 給人看的說明
 */
public record ServerEvent(Instant time, Kind kind, String remote, String message) {

    public enum Kind {
        LIFECYCLE("系統"),
        QUERY("查詢"),
        SUBMIT_OK("上榜"),
        SUBMIT_REJECTED("拒絕"),
        REPLAY_FAILED("重播失敗"),
        RATE_LIMITED("限流"),
        BACKUP("備份"),
        RESTORE("還原"),
        DATA_SYNC("同步"),
        DATA_RELOAD("資料"),
        ERROR("錯誤");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** 中文類別名稱（日誌用方括號文字區分，不用顏色）。 */
        public String label() {
            return label;
        }
    }

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    public ServerEvent {
        remote = remote == null || remote.isEmpty() ? "-" : remote;
        message = message == null ? "" : message;
    }

    /** 一行文字：HH:mm:ss [類別] 來源 訊息。 */
    public String format() {
        return CLOCK.format(time) + " [" + kind.label() + "] " + remote + " " + message;
    }
}
