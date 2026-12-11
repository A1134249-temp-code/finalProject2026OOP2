package data;

/** 資料檔格式錯誤 / 內容不合法。訊息會包含檔案與欄位路徑，方便直接定位。 */
public class DataException extends RuntimeException {

    public DataException(String message) {
        super(message);
    }

    public DataException(String message, Throwable cause) {
        super(message, cause);
    }
}
