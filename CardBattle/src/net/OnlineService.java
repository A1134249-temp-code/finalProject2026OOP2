package net;

import data.GameData;
import data.LeaderboardCache;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.LeaderboardService.Board;
import data.LeaderboardService.SubmitResult;
import data.PersonalHistory;
import data.PlayerSave;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Client 端所有「需要網路」的事情都從這裡走：雲端備份、成績上傳、查排行榜、以繼承碼還原存檔。
 *
 * - 備份 / 上傳 / 補傳都在背景執行緒（單一執行緒，順序固定）執行，絕不卡住畫面；連不上 Server 也不會當機。
 * - 連不上時：成績留在個人紀錄裡（synced = false），存檔標記「尚未備份」，Server 恢復連線後自動補上。
 * - 查排行榜成功就覆寫本機快取；連不上時改讀快取並回報 offline = true。
 * 回呼（callback）在背景執行緒被呼叫，GUI 端自己用 SwingUtilities.invokeLater 切回事件執行緒。
 *
 * 啟用資料同步（{@link #enableDataSync}）後，啟動時與「從離線恢復連線」時的順序固定為
 * 資料同步 -> 雲端備份 -> 補傳成績。資料狀態為 MODIFIED（玩家保留本機資料或尚未選擇）或 CLIENT_OUTDATED 時，
 * {@link #localOnlyReason()} 回傳原因，正式關卡的成績記為 LOCAL_ONLY、不上傳。
 *
 * 重試與版本偵測：
 * - 可重試的錯誤（rate_limited / server_busy / server_error）回報 RETRY_LATER，不把連線狀態改成離線，
 *   並在 {@link #DEFAULT_RETRY_DELAY_MS}（30 秒）後自動再補傳一次（玩家一直在線上也不必等下一場或重開遊戲）。
 * - Server 的每個回應都附上目前的 dataVersion；和本機知道的版本不同時，在背景觸發一次資料同步（Server 改了資料，
 *   線上的 Client 在下一次和 Server 往來時就會發現，不必重開）。
 */
public final class OnlineService implements Closeable {

    public enum CloudStatus { UNKNOWN, SYNCED, PENDING, OFFLINE }

    /**
     * 上傳結果。OFFLINE = 連不上，紀錄保持 PENDING，恢復連線時補傳；
     * RETRY_LATER = 連得上但伺服器暫時不收（rate_limited / server_busy / server_error），紀錄保持 PENDING，約 30 秒後自動補傳；
     * REJECTED = Server 明確拒絕；LOCAL_ONLY = 只留在本機不送出（本機資料非官方、沒有重播、遊戲版本過舊）。
     */
    public enum UploadStatus { ADDED, IMPROVED, NOT_IMPROVED, OFFLINE, RETRY_LATER, REJECTED, LOCAL_ONLY }

    /** 可重試的錯誤之後，自動再補傳的等待時間。 */
    public static final long DEFAULT_RETRY_DELAY_MS = 30_000;

    /** client_outdated 時寫進個人紀錄的原因。 */
    public static final String OUTDATED_NOTE = "遊戲版本已更新，舊版本的成績無法驗證";

    public record UploadOutcome(UploadStatus status, String message) {
    }

    /**
     * 排行榜查詢結果。offline = 連不上，顯示的是快取；stale = 連得上但伺服器暫時不回答（例如查詢被限流），顯示的是快取、
     * 畫面標示「暫時無法更新」。
     */
    public record BoardResult(Board board, boolean offline, boolean stale) {
        public BoardResult(Board board, boolean offline) {
            this(board, offline, false);
        }
    }

    /** 資料同步的通知（在背景執行緒被呼叫）。 */
    public interface DataSyncListener {
        /** 資料狀態改變。 */
        default void statusChanged(DataSyncStatus status) {
        }

        /** 本機資料被修改過：請玩家選擇 {@link #chooseSyncOfficial()} 或 {@link #chooseKeepLocal()}。 */
        default void modifiedDetected(DataSync.Check check) {
        }

        /** 新資料已下載並取代本機檔案：請在安全時機熱重載（AppController.applyNewData）。 */
        default void dataUpdated(DataSync.Applied applied) {
        }

        /** 下載或驗證失敗（本機檔案維持原樣）。 */
        default void syncFailed(String message) {
        }
    }

    /** 本機資料非官方時，正式關卡成績只留在本機的原因。 */
    public static final String MODIFIED_NOTE = "本機遊戲資料不是官方版本";
    public static final String CLIENT_OUTDATED_NOTE = "遊戲程式需要更新，成績無法驗證";

    private volatile GameData data;
    private final LeaderboardService leaderboard;
    private final CloudSaveClient cloud;
    private final LeaderboardCache cache;
    private final PersonalHistory history;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "net-sync");
        t.setDaemon(true);
        return t;
    });

    private volatile Consumer<CloudStatus> statusListener = s -> { };
    private volatile CloudStatus status = CloudStatus.UNKNOWN;
    private volatile PlayerSave latestSave;
    private volatile boolean backedUp;

    private volatile DataSync dataSync;
    private volatile DataSyncListener dataListener = new DataSyncListener() { };
    private volatile DataSyncStatus dataStatus = DataSyncStatus.UNVERIFIED;
    private volatile DataSync.Check lastCheck;
    private volatile boolean keepLocal;
    private final AtomicBoolean versionCheckQueued = new AtomicBoolean();

    private final ScheduledExecutorService retryTimer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "online-retry");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean retryScheduled = new AtomicBoolean();
    private volatile long retryDelayMs = DEFAULT_RETRY_DELAY_MS;

    public OnlineService(GameData data, SocketClient client, LeaderboardCache cache, PersonalHistory history) {
        this(data, new RemoteLeaderboard(client), new CloudSaveClient(client), cache, history);
        client.setDataVersionObserver(this::noticeServerVersion);
    }

    public OnlineService(GameData data, LeaderboardService leaderboard, CloudSaveClient cloud,
                         LeaderboardCache cache, PersonalHistory history) {
        this.data = data;
        this.leaderboard = leaderboard;
        this.cloud = cloud;
        this.cache = cache;
        this.history = history;
    }

    public PersonalHistory history() {
        return history;
    }

    /** 熱更新後換成新的遊戲資料（OnlineService 只用 GameData 做存檔編解碼）。 */
    public void setData(GameData newData) {
        this.data = newData;
    }

    public GameData data() {
        return data;
    }

    // ------------------------------------------------------------------
    // 遊戲資料同步
    // ------------------------------------------------------------------
    /** 啟用資料同步（GuiMain 與 SyncCheck 使用；沒有啟用時狀態一直是 UNVERIFIED，不影響上傳）。 */
    public void enableDataSync(DataSync sync) {
        this.dataSync = sync;
        sync.client().setDataVersionObserver(this::noticeServerVersion);
    }

    public DataSync dataSync() {
        return dataSync;
    }

    /**
     * Server 回應附帶的 dataVersion（任何執行緒）。和最近一次檢查到的 Server 版本不同（或還沒確認過）時，
     * 在背景排一次資料同步；同一時間最多排一次，避免同步本身的請求再觸發同步。
     */
    void noticeServerVersion(String serverVersion) {
        if (dataSync == null || serverVersion == null) {
            return;
        }
        DataSync.Check c = lastCheck;
        boolean known = c != null && c.manifest() != null && serverVersion.equals(c.manifest().version());
        if (!known && versionCheckQueued.compareAndSet(false, true)) {
            submitTask(() -> {
                try {
                    DataSync.Check now = lastCheck;
                    if (now == null || now.manifest() == null || !serverVersion.equals(now.manifest().version())) {
                        syncData();
                    }
                } finally {
                    versionCheckQueued.set(false);
                }
            });
        }
    }

    /** 測試用：縮短自動補傳的等待時間。 */
    public void setRetryDelayMs(long ms) {
        this.retryDelayMs = ms;
    }

    /** 可重試的錯誤：不改連線狀態，約 retryDelayMs 後自動再「備份 + 補傳」一次（同一時間只排一次）。 */
    private void scheduleRetry() {
        if (retryScheduled.compareAndSet(false, true)) {
            try {
                retryTimer.schedule(() -> {
                    retryScheduled.set(false);
                    submitTask(this::catchUp);
                }, retryDelayMs, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.RejectedExecutionException e) {
                retryScheduled.set(false);
            }
        }
    }

    /** 是否有排定中的自動補傳（檢查用）。 */
    public boolean isRetryScheduled() {
        return retryScheduled.get();
    }

    public void setDataSyncListener(DataSyncListener listener) {
        this.dataListener = listener == null ? new DataSyncListener() { } : listener;
    }

    public DataSyncStatus dataStatus() {
        return dataStatus;
    }

    private void setDataStatus(DataSyncStatus s) {
        dataStatus = s;
        dataListener.statusChanged(s);
    }

    /** 正式關卡成績不能上傳的原因；null = 可以上傳（官方資料、或離線未確認時交給 Server 判斷）。 */
    public String localOnlyReason() {
        return switch (dataStatus) {
            case MODIFIED -> MODIFIED_NOTE;
            case CLIENT_OUTDATED -> CLIENT_OUTDATED_NOTE;
            default -> null;
        };
    }

    /** 玩家選擇「同步官方資料」：備份目前 3 個檔案後下載覆蓋（背景執行）。 */
    public void chooseSyncOfficial() {
        submitTask(() -> {
            DataSync.Check c = lastCheck;
            if (c != null && c.status() == DataSyncStatus.MODIFIED) {
                applyData(c, true);
            }
        });
    }

    /** 玩家選擇「保留本機資料」：本次執行期間不再詢問，成績記為 LOCAL_ONLY。 */
    public void chooseKeepLocal() {
        keepLocal = true;
    }

    public boolean isKeepingLocalData() {
        return keepLocal;
    }

    /** 立即檢查一次（背景執行；測試或「重新檢查」用）。 */
    public void checkDataAsync() {
        submitTask(this::syncData);
    }

    private void syncData() {
        DataSync sync = dataSync;
        if (sync == null) {
            return;
        }
        DataSync.Check c = sync.check();
        lastCheck = c;
        setDataStatus(c.status());
        switch (c.status()) {
            case OUTDATED -> applyData(c, false);                  // 沒被改過、只是舊：靜默自動更新
            case MODIFIED -> {
                if (!keepLocal) {
                    dataListener.modifiedDetected(c);
                }
            }
            default -> {
            }
        }
    }

    private void applyData(DataSync.Check c, boolean backup) {
        try {
            DataSync.Applied applied = dataSync.apply(c, latestSave, backup);
            data = applied.data();
            keepLocal = false;
            lastCheck = new DataSync.Check(DataSyncStatus.OFFICIAL, c.manifest(), List.of(), "");
            setDataStatus(DataSyncStatus.OFFICIAL);
            dataListener.dataUpdated(applied);
        } catch (IOException | RuntimeException e) {
            System.err.println("[資料同步] 失敗，維持本機資料：" + e.getMessage());
            dataListener.syncFailed(e.getMessage());
        }
    }

    /** 確認可以連線之後：資料同步（還沒確認過時）-> 雲端備份 -> 補傳成績。 */
    private void catchUp() {
        if (dataSync != null && dataStatus == DataSyncStatus.UNVERIFIED) {
            syncData();
        }
        if (!backedUp) {
            doBackup();
        }
        flushHistory();
    }

    public CloudStatus status() {
        return status;
    }

    public void setStatusListener(Consumer<CloudStatus> listener) {
        this.statusListener = listener == null ? s -> { } : listener;
    }

    private void setStatus(CloudStatus s) {
        status = s;
        statusListener.accept(s);
    }

    // ------------------------------------------------------------------
    // 雲端存檔
    // ------------------------------------------------------------------
    /** 背景備份最新存檔（每次存檔變更後呼叫）。 */
    public void backupSave(PlayerSave save) {
        latestSave = save;
        backedUp = false;
        setStatus(CloudStatus.PENDING);
        submitTask(this::doBackup);
    }

    /** 啟動時或確認 Server 可連線時呼叫：補備份最新存檔、補傳還沒上傳的成績。 */
    public void syncPending(PlayerSave save) {
        latestSave = save;
        submitTask(this::catchUp);
    }

    private void doBackup() {
        PlayerSave save = latestSave;
        if (save == null) {
            return;
        }
        try {
            cloud.backup(save);
            if (latestSave == save) {
                backedUp = true;
                setStatus(CloudStatus.SYNCED);
            }
        } catch (ServerRejectedException e) {
            if (Protocol.RETRYABLE.contains(e.code())) {
                setStatus(CloudStatus.PENDING);              // 連得上，只是暫時不收：不是離線
                scheduleRetry();
                return;
            }
            System.err.println("[網路] 雲端備份被 Server 拒絕：" + e.getMessage());
            setStatus(CloudStatus.OFFLINE);
        } catch (IOException e) {
            setStatus(CloudStatus.OFFLINE);
        }
    }

    /** 以繼承碼向 Server 取回最新存檔（同步，會阻塞；GUI 請在背景執行緒呼叫）。 */
    public PlayerSave restoreSave(String code) throws IOException {
        PlayerSave save = cloud.restore(code, data);
        latestSave = save;
        backedUp = true;
        setStatus(CloudStatus.SYNCED);
        return save;
    }

    // ------------------------------------------------------------------
    // 成績
    // ------------------------------------------------------------------
    /** 上傳一筆（已寫入個人紀錄的）成績。 */
    public void submitScore(PlayerSave save, PersonalHistory.Record record, Consumer<UploadOutcome> callback) {
        latestSave = save;                                  // 自動補傳（flushHistory）以這份存檔的繼承碼找待上傳紀錄
        submitTask(() -> {
            UploadOutcome outcome = record.uploadState() == PersonalHistory.UploadState.LOCAL_ONLY
                    ? new UploadOutcome(UploadStatus.LOCAL_ONLY, record.uploadNote())
                    : doSubmit(save, record);
            if (outcome.status() == UploadStatus.RETRY_LATER) {
                scheduleRetry();
            } else if (outcome.status() != UploadStatus.OFFLINE) {
                catchUp();
            }
            if (callback != null) {
                callback.accept(outcome);
            }
        });
    }

    private UploadOutcome doSubmit(PlayerSave save, PersonalHistory.Record r) {
        LeaderboardEntry entry = new LeaderboardEntry(save.playerName(), save.playerTag(), r.levelId(), r.turns(),
                r.timestamp(), r.party());
        try {
            SubmitResult result = leaderboard.submit(save.transferCode(), entry, r.replay());
            history.markSynced(r.id());
            return new UploadOutcome(UploadStatus.valueOf(result.name()), "");
        } catch (ServerRejectedException e) {
            if (Protocol.RETRYABLE.contains(e.code())) {
                // 限流 / 忙碌 / 伺服器錯誤不是「被拒絕」也不是「離線」：保留 PENDING，約 30 秒後自動補傳
                return new UploadOutcome(UploadStatus.RETRY_LATER, e.getMessage());
            }
            if ("client_outdated".equals(e.code())) {
                history.markLocalOnly(r.id(), OUTDATED_NOTE);
                return new UploadOutcome(UploadStatus.LOCAL_ONLY, OUTDATED_NOTE + "，請更新程式");
            }
            history.markRejected(r.id(), e.getMessage());          // 被明確拒絕的成績不再重送
            return new UploadOutcome(UploadStatus.REJECTED, e.getMessage());
        } catch (IOException e) {
            return new UploadOutcome(UploadStatus.OFFLINE, e.getMessage());
        }
    }

    private void flushHistory() {
        PlayerSave save = latestSave;
        if (save == null) {
            return;
        }
        for (PersonalHistory.Record r : history.unsynced(save.transferCode())) {
            UploadStatus s = doSubmit(save, r).status();
            if (s == UploadStatus.RETRY_LATER) {
                scheduleRetry();
                return;
            }
            if (s == UploadStatus.OFFLINE) {
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // 排行榜查詢
    // ------------------------------------------------------------------
    /** 同步查詢（會阻塞）。連不上 Server 時改讀快取並標示 offline；沒有快取就回空榜單。 */
    public BoardResult fetchBoard(String levelId, PlayerSave me, int limit) {
        try {
            Board board = leaderboard.query(levelId, limit, me.transferCode());
            cache.put(levelId, board, me.transferCode());
            return new BoardResult(board, false);
        } catch (ServerRejectedException e) {
            // 連得上但暫時不回答（例如查詢被限流）：顯示快取並標示「暫時無法更新」，不當成離線
            Board cached = cache.get(levelId, me.transferCode());
            return new BoardResult(cached != null ? cached : new Board(List.of(), 0, null), false, true);
        } catch (IOException e) {
            Board cached = cache.get(levelId, me.transferCode());
            return new BoardResult(cached != null ? cached : new Board(List.of(), 0, null), true);
        }
    }

    /** 背景查詢；查到線上資料時順便補傳待上傳的成績與備份。 */
    public void fetchBoardAsync(String levelId, PlayerSave me, int limit, Consumer<BoardResult> callback) {
        submitTask(() -> {
            latestSave = me;
            BoardResult result = fetchBoard(levelId, me, limit);
            if (!result.offline() && !result.stale()) {
                catchUp();
            }
            callback.accept(result);
        });
    }

    // ------------------------------------------------------------------
    private void submitTask(Runnable task) {
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    System.err.println("[網路] 背景工作發生例外：" + e);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // 已關閉
        }
    }

    /** 等背景佇列處理完（測試用）。 */
    public boolean awaitIdle(long timeoutMs) {
        try {
            return worker.submit(() -> { }).get(timeoutMs, TimeUnit.MILLISECONDS) == null;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 手動完整性驗證（主畫面「檢查遊戲資料」）
    // ------------------------------------------------------------------
    /** 修復的結果：成功時 applied 不是 null；失敗時 error 是原因（本機檔案維持原樣）。 */
    public record RepairResult(DataSync.Applied applied, String error) {
    }

    /** 在背景檢查 dataDir 的三個檔案（沒有啟用資料同步或連不上時只做離線的檢查）；callback 在背景執行緒被呼叫。 */
    public void checkIntegrity(java.nio.file.Path dataDir, Consumer<DataIntegrity.Report> callback) {
        submitTask(() -> callback.accept(DataIntegrity.check(dataDir, dataSync)));
    }

    /**
     * 在背景修復：只下載有問題的檔案，覆蓋前先備份。成功後 OnlineService 換成新資料、狀態變成 OFFICIAL；
     * 熱重載交給呼叫端（callback 在背景執行緒被呼叫）。
     */
    public void repairData(DataIntegrity.Report report, Consumer<RepairResult> callback) {
        submitTask(() -> {
            DataSync sync = dataSync;
            if (sync == null) {
                callback.accept(new RepairResult(null, "沒有啟用資料同步"));
                return;
            }
            try {
                DataSync.Applied applied = sync.repair(report, latestSave);
                data = applied.data();
                keepLocal = false;
                lastCheck = new DataSync.Check(DataSyncStatus.OFFICIAL, report.manifest(), List.of(), "");
                setDataStatus(DataSyncStatus.OFFICIAL);
                callback.accept(new RepairResult(applied, null));
            } catch (IOException | RuntimeException e) {
                callback.accept(new RepairResult(null, e.getMessage()));
            }
        });
    }

    /** 在背景執行緒執行一件事（例如「檢查遊戲資料」），與其他網路工作排在同一條佇列。 */
    public void runInBackground(Runnable task) {
        submitTask(task);
    }

    @Override
    public void close() {
        worker.shutdownNow();
        retryTimer.shutdownNow();
    }
}
