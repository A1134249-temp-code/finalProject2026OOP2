package net;

import data.Json;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Map;
import java.util.function.Consumer;

/** 一次請求用一條連線（連線 → 送一行 → 讀一行 → 關閉）。連不上或逾時一律丟 IOException，絕不會無限等待。 */
public class SocketClient {

    private final ServerEndpoint endpoint;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private volatile Consumer<String> dataVersionObserver = v -> { };

    public SocketClient(ServerEndpoint endpoint) {
        this(endpoint, 700, 3000);
    }

    public SocketClient(ServerEndpoint endpoint, int connectTimeoutMs, int readTimeoutMs) {
        this.endpoint = endpoint;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    public ServerEndpoint endpoint() {
        return endpoint;
    }

    /** Server 每個回應（成功或失敗）都附上目前的 dataVersion，收到時通知 observer（在呼叫 request 的執行緒）。 */
    public void setDataVersionObserver(Consumer<String> observer) {
        this.dataVersionObserver = observer == null ? v -> { } : observer;
    }

    /** 成功回傳整個回應物件（ok = true）；Server 回 ok = false 時丟 {@link ServerRejectedException}。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> request(Map<String, Object> request) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(endpoint.host(), endpoint.port()), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);
            OutputStream out = socket.getOutputStream();
            InputStream in = new BufferedInputStream(socket.getInputStream());   // readLine 逐 byte 讀，要有緩衝
            Protocol.writeLine(out, request);
            String line = Protocol.readLine(in);
            if (line == null) {
                throw new IOException("Server 沒有回應就關閉了連線");
            }
            Object parsed;
            try {
                parsed = Json.parse(line);
            } catch (RuntimeException e) {
                throw new IOException("Server 回應格式錯誤：" + e.getMessage(), e);
            }
            if (!(parsed instanceof Map<?, ?> map)) {
                throw new IOException("Server 回應格式錯誤");
            }
            Map<String, Object> response = (Map<String, Object>) map;
            if (response.get("dataVersion") instanceof String v) {
                try {
                    dataVersionObserver.accept(v);
                } catch (RuntimeException ignored) {
                    // 通知失敗不影響這次請求
                }
            }
            if (!Boolean.TRUE.equals(response.get("ok"))) {
                throw new ServerRejectedException(String.valueOf(response.get("error")),
                        String.valueOf(response.getOrDefault("message", response.get("error"))));
            }
            return response;
        }
    }
}
