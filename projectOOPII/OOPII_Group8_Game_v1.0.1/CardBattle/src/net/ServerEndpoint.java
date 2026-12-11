package net;

/** Server 位址。預設 127.0.0.1:18888；可用 -Dcardbattle.server=host:port 覆蓋。 */
public record ServerEndpoint(String host, int port) {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 18888;

    public static ServerEndpoint fromSystem() {
        String v = System.getProperty("cardbattle.server");
        if (v == null || v.isBlank()) {
            return new ServerEndpoint(DEFAULT_HOST, DEFAULT_PORT);
        }
        try {
            int i = v.lastIndexOf(':');
            if (i < 0) {
                return new ServerEndpoint(v.trim(), DEFAULT_PORT);
            }
            return new ServerEndpoint(v.substring(0, i).trim(), Integer.parseInt(v.substring(i + 1).trim()));
        } catch (NumberFormatException e) {
            System.err.println("[網路] cardbattle.server 格式應為 host:port，已改用預設值");
            return new ServerEndpoint(DEFAULT_HOST, DEFAULT_PORT);
        }
    }

    @Override
    public String toString() {
        return host + ":" + port;
    }
}
