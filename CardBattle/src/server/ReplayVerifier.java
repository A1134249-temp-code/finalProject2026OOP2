package server;

import battle.BattleContext;
import battle.BattleLogger;
import battle.BattleResult;
import battle.Replay;
import battle.ReplayCommandSource;
import battle.ReplayRejectedException;
import data.BattleSetup;
import data.GameData;
import data.LeaderboardEntry;
import net.ServerRejectedException;

import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 重播驗證：用 Client 同一條路徑（GameData.createBattle）建立戰鬥，以重播的 seed 與每回合的最終配置
 * 重新跑一次（嚴格模式），結果必須是我方勝、回合數與上傳的相同、指令剛好用完。
 *
 * 資源保護：
 *  - 同時驗證數上限（Semaphore，預設 2）；等 500 ms 還拿不到 → server_busy（可重試）。
 *  - 在專用的執行緒池（固定 2 條 daemon 執行緒）中執行，單場上限 3 秒，逾時 cancel 並回 replay_timeout。
 *    ReplayCommandSource 在回合數超過宣告值時就丟例外，所以就算沒有計時器也保證會停止；計時器只是第二道防線。
 *  - 名額在重播真正結束時才歸還（逾時的那一場還在跑時，不會再多開一場）。
 */
public final class ReplayVerifier implements AutoCloseable {

    public static final int DEFAULT_CONCURRENCY = 2;
    public static final long DEFAULT_ACQUIRE_MS = 500;
    public static final long DEFAULT_RUN_MS = 3000;

    private final Semaphore slots;
    private final long acquireMs;
    private final long runMs;
    private final Runnable beforeRun;
    private final ExecutorService replayPool;

    public ReplayVerifier() {
        this(DEFAULT_CONCURRENCY, DEFAULT_ACQUIRE_MS, DEFAULT_RUN_MS, null);
    }

    /**
     * @param beforeRun 測試用掛勾：在重播執行緒中、開始重算之前執行（例如故意睡一下，製造 server_busy / replay_timeout）；正式為 null
     */
    public ReplayVerifier(int concurrency, long acquireMs, long runMs, Runnable beforeRun) {
        this.slots = new Semaphore(concurrency);
        this.acquireMs = acquireMs;
        this.runMs = runMs;
        this.beforeRun = beforeRun;
        this.replayPool = Executors.newFixedThreadPool(concurrency, r -> {
            Thread t = new Thread(r, "server-replay");
            t.setDaemon(true);
            return t;
        });
    }

    /** 重算一場；通過時正常返回，否則丟 ServerRejectedException（replay_illegal / replay_mismatch / replay_timeout / server_busy）。 */
    public void verify(GameData data, LeaderboardEntry entry, Replay replay) throws ServerRejectedException {
        try {
            if (!slots.tryAcquire(acquireMs, TimeUnit.MILLISECONDS)) {
                throw new ServerRejectedException("server_busy", "伺服器正在驗證其他成績，請稍後再試");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServerRejectedException("server_busy", "伺服器忙碌中，請稍後再試");
        }
        Future<String> future;
        try {
            future = replayPool.submit(() -> {
                try {
                    if (beforeRun != null) {
                        beforeRun.run();
                    }
                    return run(data, entry, replay);
                } finally {
                    slots.release();
                }
            });
        } catch (RejectedExecutionException e) {
            slots.release();
            throw new ServerRejectedException("server_busy", "伺服器正在關閉");
        }
        String problem;
        try {
            problem = future.get(runMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new ServerRejectedException("replay_timeout", "重播驗證超過 " + runMs / 1000.0 + " 秒");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new ServerRejectedException("server_busy", "伺服器忙碌中，請稍後再試");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ReplayRejectedException r) {
                throw new ServerRejectedException(r.code(), r.getMessage());
            }
            throw new ServerRejectedException("replay_illegal", "重播無法執行：" + cause);
        }
        if (problem != null) {
            throw new ServerRejectedException("replay_mismatch", problem);
        }
    }

    /** 在重播執行緒中執行：回傳 null = 一致；否則回傳不一致的原因。不合法的指令以 ReplayRejectedException 丟出。 */
    private static String run(GameData data, LeaderboardEntry entry, Replay replay) {
        BattleSetup setup = data.createBattle(data.level(entry.levelId()), entry.party());    // 與 Client 同一條路徑
        ReplayCommandSource source = new ReplayCommandSource(replay);
        BattleContext ctx = new BattleContext(setup.allies(), setup.enemies(), setup.laterWaves(), BattleLogger.NONE,
                new Random(replay.seed()), source);
        ctx.setStrictCommands(true);
        BattleResult result = ctx.run();
        if (result != BattleResult.PLAYER_WIN) {
            return "重算結果不是我方勝利（" + result + "，第 " + ctx.getTurn() + " 回合）";
        }
        if (ctx.getTurn() != entry.turns()) {
            return "重算的回合數 " + ctx.getTurn() + " 與上傳的 " + entry.turns() + " 不同";
        }
        if (!source.isExhausted()) {
            return "戰鬥在第 " + ctx.getTurn() + " 回合結束，但重播還有 " + (replay.turnCount() - source.turnsConsumed()) + " 回合的指令沒有用到";
        }
        return null;
    }

    @Override
    public void close() {
        replayPool.shutdownNow();
    }
}
