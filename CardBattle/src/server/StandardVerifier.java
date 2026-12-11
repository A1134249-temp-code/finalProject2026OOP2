package server;

import battle.Replay;
import battle.ReplayStep;
import data.GameData;
import data.GameVersion;
import data.TransferCodes;
import net.ServerRejectedException;

import java.util.List;
import java.util.Optional;

/**
 * 正式的成績驗證：由便宜到昂貴依序檢查，任一關不過就丟 ServerRejectedException。
 * <pre>
 * 1. 有沒有重播（pv ≥ 2 且夾帶 replay）                     → replay_required
 * 2. 重播結構：v、回合數 ≤ 200、每回合 ≤ 32 筆、回合數相符   → replay_invalid / replay_too_long / replay_mismatch
 * 3. 規則版本 == RULES_VERSION                              → client_outdated
 * 4. 依 dataVersion 取得對應版本的資料（現行或保留中）       → data_version_unknown
 * 5. 格式（ScoreValidator，用同一個資料版本）               → invalid_score
 * 6. 進度（ProgressionVerifier）                            → progress_locked
 * 7. 重播（ReplayVerifier）                                 → replay_illegal / replay_mismatch / replay_timeout / server_busy
 * </pre>
 * 格式檢查放在取得資料版本之後：補傳舊版本的紀錄時，卡牌或關卡可能已經在新版改掉，要用錄製當時的資料判斷才公平。
 */
public final class StandardVerifier implements ScoreVerifier {

    public static final int MAX_REPLAY_TURNS = ScoreValidator.MAX_TURNS;
    public static final int MAX_STEPS_PER_TURN = 32;

    private final GameDataRepository repository;
    private final LeaderboardStore leaderboard;
    private final ReplayVerifier replays;

    public StandardVerifier(GameDataRepository repository, LeaderboardStore leaderboard) {
        this(repository, leaderboard, new ReplayVerifier());
    }

    public StandardVerifier(GameDataRepository repository, LeaderboardStore leaderboard, ReplayVerifier replays) {
        this.repository = repository;
        this.leaderboard = leaderboard;
        this.replays = replays;
    }

    @Override
    public Verdict verify(Submission s) throws ServerRejectedException {
        Replay replay = s.replay();
        if (s.pv() < 2 || replay == null) {
            throw new ServerRejectedException("replay_required", "成績需要附上重播資料，請更新遊戲程式");
        }
        checkStructure(replay, s.entry().turns());
        if (replay.rules() != GameVersion.RULES_VERSION) {
            throw new ServerRejectedException("client_outdated", "遊戲版本已更新（規則版本 " + replay.rules() + " ≠ 伺服器 "
                    + GameVersion.RULES_VERSION + "），舊版本的成績無法驗證，請更新程式");
        }
        Optional<GameData> versioned = repository.forVersion(replay.dataVersion());
        if (versioned.isEmpty()) {
            throw new ServerRejectedException("data_version_unknown", "資料版本已過期或本機資料非官方，無法驗證這筆成績");
        }
        GameData data = versioned.get();
        String problem = (data == s.snapshot().data() ? s.snapshot().validator() : new ScoreValidator(data)).check(s.entry());
        if (problem != null) {
            throw new ServerRejectedException("invalid_score", problem);
        }
        ProgressionVerifier.check(data, leaderboard.clearedLevels(TransferCodes.ownerId(s.transferCode())), s.entry());
        replays.verify(data, s.entry(), replay);
        return new Verdict(true, replay.dataVersion());
    }

    static void checkStructure(Replay replay, int declaredTurns) throws ServerRejectedException {
        if (replay.v() != Replay.FORMAT_VERSION) {
            throw new ServerRejectedException("replay_invalid", "不支援的重播格式版本：" + replay.v());
        }
        if (replay.turnCount() > MAX_REPLAY_TURNS || declaredTurns > MAX_REPLAY_TURNS) {
            throw new ServerRejectedException("replay_too_long", "回合數超過上限 " + MAX_REPLAY_TURNS);
        }
        List<List<ReplayStep>> turns = replay.turns();
        for (int i = 0; i < turns.size(); i++) {
            if (turns.get(i).size() > MAX_STEPS_PER_TURN) {
                throw new ServerRejectedException("replay_invalid",
                        "第 " + (i + 1) + " 回合的配置超過 " + MAX_STEPS_PER_TURN + " 筆");
            }
        }
        if (replay.turnCount() != declaredTurns) {
            throw new ServerRejectedException("replay_mismatch",
                    "重播有 " + replay.turnCount() + " 回合，但上傳的成績是 " + declaredTurns + " 回合");
        }
    }

    @Override
    public void close() {
        replays.close();
    }
}
