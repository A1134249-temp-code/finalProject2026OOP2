package net;

import java.io.IOException;

/** 連上了 Server，但 Server 明確拒絕這個請求（驗證失敗、限流、找不到…）。與「連不上」不同，不應該當作離線處理。 */
public class ServerRejectedException extends IOException {

    private final String code;

    public ServerRejectedException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
