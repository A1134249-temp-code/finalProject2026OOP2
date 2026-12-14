package server;

import battle.Replay;
import data.DataException;
import data.GameVersion;
import data.Json;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.PlayerSave;
import data.ReplayCodec;
import data.SaveCodec;
import data.TransferCodes;
import net.Protocol;
import net.ServerEndpoint;
import net.ServerRejectedException;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 獨立的遊戲伺服器：ServerSocket + 多執行緒，每條連線處理「一行 JSON 請求 → 一行 JSON 回應」。
 * 與 Client 的儲存完全分離，只讀寫自己的資料夾（預設 ./server_data/）：
 *   leaderboard.json（全球排行榜）、cloud_saves.json（以繼承碼為 key 的雲端存檔）、
 *   gamedata/（權威遊戲資料：cards / characters / levels）、gamedata_versions/（最近 20 個資料版本的快照）。
 * 不會讀 Client 的 resources/（Client 與 Server 的儲存分離）。
 * 啟動：java -cp out server.GameServer [--port 18888] [--host 127.0.0.1] [--store ./server_data] [--data ./server_data/gamedata] [--gui]
 */
public final class GameServer implements Closeable {

    /** 伺服器參數（測試時可縮小限流門檻）。 */
    public record Options(String bindHost, int maxSubmitsPerMinute, int maxBackupsPerMinute, int idleTimeoutMs,
                          int maxQueriesPerMinute) {
        /** 查詢（top / manifest / fetch_file）預設每 IP 每分鐘 60 次。 */
        public Options(String bindHost, int maxSubmitsPerMinute, int maxBackupsPerMinute, int idleTimeoutMs) {
            this(bindHost, maxSubmitsPerMinute, maxBackupsPerMinute, idleTimeoutMs, 60);
        }

        public static Options defaults() {
            return new Options(ServerEndpoint.DEFAULT_HOST, 20, 60, 30_000, 60);
        }
    }

    /** 歸類為「重播失敗」的錯誤碼（其他拒絕歸類為 SUBMIT_REJECTED）。 */
    private static final Set<String> REPLAY_FAILURES = Set.of("replay_invalid", "replay_too_long", "replay_illegal",
            "replay_mismatch", "replay_timeout");

    private final int requestedPort;
    private final Options options;
    private final GameDataRepository repository;
    private final LeaderboardStore leaderboard;
    private final CloudSaveStore cloudSaves;
    private final ScoreVerifier verifier;
    private final RateLimiter submitLimiter;
    private final RateLimiter backupLimiter;
    private final RateLimiter queryLimiter;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "server-conn");
        t.setDaemon(true);
        return t;
    });
    private final ServerStats stats = new ServerStats();
    private final List<Consumer<ServerEvent>> listeners = new CopyOnWriteArrayList<>();
    /** setLogger 的轉接：把事件格式化成一行文字；null = 不輸出。 */
    private volatile Consumer<String> logger = line -> System.out.println("[Server] " + line);
    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    /** 正式配置：遊戲資料讀 storeDir/gamedata，成績經過完整驗證（格式 -> 進度 -> 重播）。 */
    public GameServer(int port, Path storeDir) {
        this(port, storeDir, Options.defaults());
    }

    public GameServer(int port, Path storeDir, Options options) {
        this(port, storeDir, GameDataRepository.inStore(storeDir), options, null);
    }

    /** 測試用：注入驗證器（例如只檢查格式的 FormatOnlyVerifier）。不會出現在命令列參數中。 */
    public GameServer(int port, Path storeDir, Options options, ScoreVerifier verifier) {
        this(port, storeDir, GameDataRepository.inStore(storeDir), options, verifier);
    }

    /** 測試用：正式的驗證流程，但重播驗證器的資源上限可調（例如製造 server_busy / replay_timeout）。 */
    public GameServer(int port, Path storeDir, Options options, ReplayVerifier replays) {
        this(port, storeDir, GameDataRepository.inStore(storeDir), options, replays, null);
    }

    /** verifier 為 null = 正式的 StandardVerifier。 */
    public GameServer(int port, Path storeDir, GameDataRepository repository, Options options, ScoreVerifier verifier) {
        this(port, storeDir, repository, options, null, verifier);
    }

    private GameServer(int port, Path storeDir, GameDataRepository repository, Options options, ReplayVerifier replays,
                       ScoreVerifier verifier) {
        this.requestedPort = port;
        this.options = options;
        this.repository = repository;
        this.leaderboard = new LeaderboardStore(storeDir.resolve(LeaderboardStore.FILE_NAME));
        this.cloudSaves = new CloudSaveStore(storeDir.resolve(CloudSaveStore.FILE_NAME));
        this.verifier = verifier != null ? verifier
                : new StandardVerifier(repository, leaderboard, replays != null ? replays : new ReplayVerifier());
        this.submitLimiter = new RateLimiter(options.maxSubmitsPerMinute(), 60_000);
        this.backupLimiter = new RateLimiter(options.maxBackupsPerMinute(), 60_000);
        this.queryLimiter = new RateLimiter(options.maxQueriesPerMinute(), 60_000);
    }

    /** 既有的文字輸出（命令列）：每個事件格式化成一行「HH:mm:ss [類別] 來源 訊息」；null 表示不輸出。 */
    public void setLogger(Consumer<String> logger) {
        this.logger = logger == null ? l -> { } : logger;
    }

    /** 事件監聽（在連線執行緒被呼叫；GUI 請自行切回 EDT）。 */
    public void addEventListener(Consumer<ServerEvent> listener) {
        listeners.add(listener);
    }

    public void removeEventListener(Consumer<ServerEvent> listener) {
        listeners.remove(listener);
    }

    public ServerStats stats() {
        return stats;
    }

    public Options options() {
        return options;
    }

    public boolean isRunning() {
        return running;
    }

    void emit(ServerEvent.Kind kind, String remote, String message) {
        ServerEvent e = new ServerEvent(java.time.Instant.now(), kind, remote, message);
        stats.count(kind);
        try {
            logger.accept(e.format());
        } catch (RuntimeException ignored) {
            // 輸出失敗不影響伺服器
        }
        for (Consumer<ServerEvent> l : listeners) {
            try {
                l.accept(e);
            } catch (RuntimeException ignored) {
                // 監聽器的錯誤不影響伺服器
            }
        }
    }

    /** 管理介面：重新載入 gamedata/（來源：重新載入（磁碟）；失敗維持舊版），並送出 DATA_RELOAD 事件。 */
    public GameDataRepository.ReloadResult reloadData() {
        return reloadData(VersionSource.RELOAD, "", 0);
    }

    /** 重新載入並在版本資訊記錄來源與備註（編輯器套用、還原時使用）。事件日誌用 v12 這種名稱。 */
    public GameDataRepository.ReloadResult reloadData(VersionSource source, String note, int restoredFrom) {
        GameDataRepository.ReloadResult r = repository.reload(source, note, restoredFrom);
        String label = repository.labelOf(repository.current().version());
        emit(r.ok() ? ServerEvent.Kind.DATA_RELOAD : ServerEvent.Kind.ERROR, "-",
                r.ok() ? (r.changed() ? source.label(restoredFrom) + "：" + r.message() : "重新載入：資料沒有變更（" + label + "）")
                        : "重新載入資料失敗，維持舊版 " + label + "：" + r.message());
        return r;
    }

    /** 開始監聽（port = 0 表示由系統挑一個空的 port，用 {@link #getPort()} 取得）。 */
    public synchronized GameServer start() throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(InetAddress.getByName(options.bindHost()), requestedPort));
        running = true;
        acceptThread = new Thread(this::acceptLoop, "server-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        emit(ServerEvent.Kind.LIFECYCLE, "-", "監聽中 " + options.bindHost() + ":" + serverSocket.getLocalPort()
                + "（資料版本 " + repository.describe(repository.current().version()) + "）");
        return this;
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    public GameDataRepository repository() {
        return repository;
    }

    public LeaderboardStore leaderboard() {
        return leaderboard;
    }

    public CloudSaveStore cloudSaves() {
        return cloudSaves;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                pool.execute(() -> serve(s));
            } catch (IOException e) {
                if (running) {
                    emit(ServerEvent.Kind.ERROR, "-", "接受連線失敗：" + e.getMessage());
                }
            }
        }
    }

    private void serve(Socket socket) {
        String remote = socket.getInetAddress().getHostAddress();
        stats.connectionOpened();
        try (socket) {
            socket.setSoTimeout(options.idleTimeoutMs());
            // 加緩衝：Protocol.readLine 一次讀 1 byte，直接讀 socket 會變成每個 byte 一次系統呼叫
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            String line;
            while (running && (line = Protocol.readLine(in)) != null) {
                Map<String, Object> response = handle(line, remote);
                // 每個回應（成功或失敗）都附上目前的資料版本，線上的 Client 因此能在下一次往來時發現資料更新
                response.put("dataVersion", repository.current().version());
                Protocol.writeLine(out, response);
            }
        } catch (SocketTimeoutException e) {
            // 閒置太久，關閉連線
        } catch (IOException e) {
            if (running) {
                emit(ServerEvent.Kind.ERROR, remote, "連線中斷：" + e.getMessage());
            }
        } finally {
            stats.connectionClosed();
        }
    }

    // ------------------------------------------------------------------
    // 請求處理
    // ------------------------------------------------------------------
    Map<String, Object> handle(String line, String remote) {
        try {
            Object parsed = Json.parse(line);
            if (!(parsed instanceof Map<?, ?> req)) {
                return Protocol.error("bad_request", "請求必須是 JSON 物件");
            }
            Object op = req.get("op");
            if (Protocol.OP_SUBMIT.equals(op)) {
                return submit(req, remote);
            } else if (Protocol.OP_TOP.equals(op)) {
                return top(req, remote);
            } else if (Protocol.OP_MANIFEST.equals(op)) {
                return manifest(remote);
            } else if (Protocol.OP_FETCH_FILE.equals(op)) {
                return fetchFile(req, remote);
            } else if (Protocol.OP_BACKUP.equals(op)) {
                return backup(req, remote);
            } else if (Protocol.OP_RESTORE.equals(op)) {
                return restore(req, remote);
            }
            return Protocol.error("bad_request", "不認得的操作：" + op);
        } catch (ServerRejectedException e) {
            if ("rate_limited".equals(e.code())) {
                emit(ServerEvent.Kind.RATE_LIMITED, remote, e.getMessage());
            }
            return Protocol.error(e.code(), e.getMessage());
        } catch (DataException | ClassCastException | IllegalArgumentException e) {
            return Protocol.error("bad_request", String.valueOf(e.getMessage()));
        } catch (RuntimeException e) {
            emit(ServerEvent.Kind.ERROR, remote, "處理請求時發生例外：" + e);
            return Protocol.error("server_error", "伺服器內部錯誤");
        }
    }

    private static String requireCode(Map<?, ?> req) throws ServerRejectedException {
        String code = TransferCodes.normalize(req.get("code") instanceof String s ? s : "");
        if (!TransferCodes.isValid(code)) {
            throw new ServerRejectedException("bad_code", "繼承碼格式不正確（應為 CB-XXXX-XXXX）");
        }
        return code;
    }

    private Map<String, Object> submit(Map<?, ?> req, String remote) throws ServerRejectedException {
        String code = requireCode(req);
        if (!submitLimiter.tryAcquire(remote)) {
            throw new ServerRejectedException("rate_limited", "上傳太頻繁，請稍後再試");
        }
        LeaderboardEntry entry = LeaderboardCodec.fromJson(req.get("entry"), "entry");
        int pv = req.get("pv") instanceof Long n ? n.intValue() : 1;          // 沒帶 pv 視為 1
        Replay replay = null;
        if (req.get("replay") != null) {
            try {
                replay = ReplayCodec.fromJson(req.get("replay"), "replay");
            } catch (DataException e) {
                emit(ServerEvent.Kind.REPLAY_FAILED, remote, "[replay_invalid] 重播格式錯誤：" + e.getMessage());
                throw new ServerRejectedException("replay_invalid", "重播格式錯誤：" + e.getMessage());
            }
        }
        GameDataRepository.Snapshot snapshot = repository.current();        // 整個請求使用同一份資料
        ScoreVerifier.Verdict verdict;
        try {
            verdict = verifier.verify(new ScoreVerifier.Submission(code, entry, replay, pv, snapshot));
        } catch (ServerRejectedException e) {
            String who = entry.displayName() + " " + entry.levelId() + " " + entry.turns() + " 回合";
            if (REPLAY_FAILURES.contains(e.code())) {
                emit(ServerEvent.Kind.REPLAY_FAILED, remote, who + " [" + e.code() + "] " + e.getMessage());
            } else if (!"rate_limited".equals(e.code())) {
                emit(ServerEvent.Kind.SUBMIT_REJECTED, remote, who + " [" + e.code() + "] " + e.getMessage());
            }
            throw e;
        }
        LeaderboardService.SubmitResult result = leaderboard.submit(code, entry.withVerdict(verdict.verified(), verdict.dataVersion()));
        emit(ServerEvent.Kind.SUBMIT_OK, remote, entry.displayName() + " " + entry.levelId() + " " + entry.turns() + " 回合"
                + (verdict.verified() ? "（重播驗證通過）" : "（未驗證）") + " → " + result);
        Map<String, Object> res = Protocol.ok();
        res.put("result", result.name());
        res.put("verified", verdict.verified());
        return res;
    }

    private void limitQuery(String remote) throws ServerRejectedException {
        if (!queryLimiter.tryAcquire(remote)) {
            throw new ServerRejectedException("rate_limited", "查詢太頻繁，請稍後再試");
        }
    }

    /** 現行資料版本與各檔指紋、大小（不需要繼承碼）。 */
    private Map<String, Object> manifest(String remote) throws ServerRejectedException {
        limitQuery(remote);
        GameDataRepository.Snapshot snap = repository.current();
        emit(ServerEvent.Kind.DATA_SYNC, remote, "查詢資料版本（" + repository.labelOf(snap.version()) + "）");
        Map<String, Object> res = Protocol.ok();
        res.put("pv", (long) Protocol.PROTOCOL_VERSION);
        res.put("rulesVersion", (long) GameVersion.RULES_VERSION);
        res.put("version", snap.version());
        List<Object> files = new ArrayList<>();
        for (Map.Entry<String, String> e : snap.fileHashes().entrySet()) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", e.getKey());
            f.put("hash", e.getValue());
            f.put("size", (long) snap.fileTexts().get(e.getKey()).getBytes(StandardCharsets.UTF_8).length);
            files.add(f);
        }
        res.put("files", files);
        return res;
    }

    /**
     * name 只能是固定的 3 個鍵，直接查 Map（不用請求內容組路徑，所以沒有 ../ 路徑穿越的問題）；
     * 內容取自記憶體中的 fileTexts，不在請求當下讀磁碟。
     */
    private Map<String, Object> fetchFile(Map<?, ?> req, String remote) throws ServerRejectedException {
        limitQuery(remote);
        GameDataRepository.Snapshot snap = repository.current();
        Object name = req.get("name");
        String content = name instanceof String n ? snap.fileTexts().get(n) : null;
        if (content == null) {
            emit(ServerEvent.Kind.DATA_SYNC, remote, "拒絕下載不在白名單內的檔案：" + name);
            throw new ServerRejectedException("forbidden_file", "不能下載這個檔案：" + name);
        }
        emit(ServerEvent.Kind.DATA_SYNC, remote, "下載 " + name);
        Map<String, Object> res = Protocol.ok();
        res.put("name", name);
        res.put("hash", snap.fileHashes().get(name));
        res.put("content", content);
        return res;
    }

    private Map<String, Object> top(Map<?, ?> req, String remote) throws ServerRejectedException {
        limitQuery(remote);
        Object level = req.get("levelId");
        if (!(level instanceof String levelId) || repository.current().data().level(levelId) == null) {
            throw new ServerRejectedException("invalid_level", "不存在的關卡：" + level);
        }
        int limit = req.get("limit") instanceof Number n ? n.intValue() : 10;
        limit = Math.max(1, Math.min(100, limit));
        String code = req.get("code") instanceof String s ? TransferCodes.normalize(s) : "";
        LeaderboardService.Board board = leaderboard.query(levelId, limit, code);
        emit(ServerEvent.Kind.QUERY, remote, "排行榜 " + levelId);
        Map<String, Object> res = Protocol.ok();
        res.putAll(LeaderboardCodec.boardToJson(board));
        return res;
    }

    private Map<String, Object> backup(Map<?, ?> req, String remote) throws ServerRejectedException {
        String code = requireCode(req);
        if (!backupLimiter.tryAcquire(remote)) {
            throw new ServerRejectedException("rate_limited", "備份太頻繁，請稍後再試");
        }
        List<String> warnings = new ArrayList<>();
        PlayerSave save = SaveCodec.fromJson(repository.current().data(), req.get("save"), warnings);
        if (!save.transferCode().equals(code)) {
            throw new ServerRejectedException("code_mismatch", "存檔內的繼承碼與請求的繼承碼不一致");
        }
        cloudSaves.put(code, SaveCodec.toJson(save));
        emit(ServerEvent.Kind.BACKUP, remote, "備份存檔 " + save.displayName() + "（" + CloudSaveStore.mask(code) + "）");
        // 玩家改名後，排行榜上這位玩家所有關卡的舊名稱要一起更新（用繼承碼雜湊 ownerId 辨識是同一個人）
        if (leaderboard.renamePlayer(code, save.playerName(), save.playerTag())) {
            emit(ServerEvent.Kind.BACKUP, remote, "排行榜同步更新名稱 → " + save.displayName());
        }
        return Protocol.ok();
    }

    private Map<String, Object> restore(Map<?, ?> req, String remote) throws ServerRejectedException {
        String code = requireCode(req);
        Object save = cloudSaves.get(code);
        if (save == null) {
            emit(ServerEvent.Kind.RESTORE, remote, "找不到雲端存檔（" + CloudSaveStore.mask(code) + "）");
            throw new ServerRejectedException("not_found", "找不到這組繼承碼的雲端存檔");
        }
        emit(ServerEvent.Kind.RESTORE, remote, "還原存檔（" + CloudSaveStore.mask(code) + "）");
        Map<String, Object> res = Protocol.ok();
        res.put("save", save);
        return res;
    }

    @Override
    public synchronized void close() {
        boolean wasRunning = running;
        running = false;
        if (wasRunning) {
            emit(ServerEvent.Kind.LIFECYCLE, "-", "已停止");
        }
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
            // 關閉時的錯誤不重要
        }
        pool.shutdownNow();
        verifier.close();
    }

    // ------------------------------------------------------------------
    public static void main(String[] args) throws Exception {
        GameServer server = launch(args);
        if (server != null) {
            System.out.println("[Server] 按 Ctrl+C 結束");
            Thread.currentThread().join();
        }
    }

    private static final String USAGE = "用法：java -cp out server.GameServer [--port 18888] [--host 127.0.0.1] "
            + "[--store server_data] [--data server_data/gamedata] [--query-limit 60] [--gui]";

    /**
     * 解析參數並啟動。無頭模式（預設）回傳已啟動的 GameServer；--gui 而且有螢幕時開啟管理介面並回傳 null
     * （管理介面自己建立 / 停止 GameServer）；--gui 但 GraphicsEnvironment.isHeadless() 時印出警告並改用無頭模式。
     * 參數錯誤或資料載入失敗時印出原因並回傳 null（main 直接結束）。
     */
    public static GameServer launch(String[] args) throws IOException {
        int port = ServerEndpoint.DEFAULT_PORT;
        String host = ServerEndpoint.DEFAULT_HOST;
        Path store = Path.of("server_data");
        Path dataDir = null;                    // 預設 <store>/gamedata（Server 不讀 Client 的 resources/data）
        boolean gui = false;
        int queryLimit = 60;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--port" -> port = Integer.parseInt(args[++i]);
                    case "--host" -> host = args[++i];
                    case "--store" -> store = Path.of(args[++i]);
                    case "--data" -> dataDir = Path.of(args[++i]);
                    case "--gui" -> gui = true;
                    case "--query-limit" -> queryLimit = Integer.parseInt(args[++i]);   // 同一個 IP 很多 Client（Demo、教室）時調高
                    default -> {
                        System.err.println(USAGE);
                        return null;
                    }
                }
            }
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            System.err.println(USAGE);
            return null;
        }
        Path data = dataDir != null ? dataDir : store.resolve("gamedata");
        if (queryLimit < 1) {
            System.err.println(USAGE);
            return null;
        }
        Options options = new Options(host, 20, 60, 30_000, queryLimit);
        if (gui && openConsole(store, data, options, port)) {
            return null;                        // 管理介面接手（有螢幕時）；沒有螢幕時 openConsole 印出警告並回傳 false
        }
        GameDataRepository repo;
        try {
            repo = new GameDataRepository(data, store.resolve("gamedata_versions"));
        } catch (DataException e) {
            System.err.println("[Server] 遊戲資料載入失敗：" + e.getMessage());
            return null;
        }
        repo.current().data().loadWarnings().forEach(w -> System.err.println("[Server] [資料警告] " + w));
        GameServer server = new GameServer(port, store, repo, options, null);
        server.start();
        System.out.println("[Server] 資料夾：" + store.toAbsolutePath());
        return server;
    }

    /**
     * 用反射開啟 server.gui.ServerConsole：server 套件不直接依賴 server.gui，沒有 --gui 時就不會載入任何 Swing / AWT 類別。
     * 是否有螢幕（GraphicsEnvironment.isHeadless()）由 ServerConsole.tryLaunch 判斷，沒有螢幕時回傳 false。
     */
    private static boolean openConsole(Path store, Path data, Options options, int port) {
        try {
            return (Boolean) consoleEntryPoint().invoke(null, store, data, options, port);
        } catch (ReflectiveOperationException | LinkageError e) {
            System.err.println("[Server] 無法開啟管理介面，改用無頭模式：" + e);
            return false;
        }
    }

    /** 反射目標的類別與方法名稱（字串，編譯器檢查不到；ServerAdminCheck 會驗證它們真的存在）。 */
    public static final String CONSOLE_CLASS = "server.gui.ServerConsole";
    public static final String CONSOLE_METHOD = "tryLaunch";

    /**
     * 取得管理介面的進入點（只做查找、不執行，不會建立任何視窗）。ServerConsole 被改名、搬移或改了參數時丟例外，
     * 讓 ServerAdminCheck 在無螢幕環境就抓到，不必等到真的執行 --gui。
     */
    public static java.lang.reflect.Method consoleEntryPoint() throws ReflectiveOperationException {
        java.lang.reflect.Method m = Class.forName(CONSOLE_CLASS, false, GameServer.class.getClassLoader())
                .getMethod(CONSOLE_METHOD, Path.class, Path.class, Options.class, int.class);
        if (m.getReturnType() != boolean.class || !java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
            throw new NoSuchMethodException(CONSOLE_CLASS + "." + CONSOLE_METHOD + " 必須是 static boolean");
        }
        return m;
    }
}
