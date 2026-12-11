package net;

import battle.Replay;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.ReplayCodec;

import java.io.IOException;
import java.util.Map;

/** 透過 Socket 與 Server 溝通的排行榜。 */
public class RemoteLeaderboard implements LeaderboardService {

    private final SocketClient client;

    public RemoteLeaderboard(SocketClient client) {
        this.client = client;
    }

    @Override
    public SubmitResult submit(String transferCode, LeaderboardEntry entry) throws IOException {
        return submit(transferCode, entry, null);
    }

    /** pv = 2，夾帶重播（replay 為 null 時不帶，Server 會回 replay_required）。 */
    @Override
    public SubmitResult submit(String transferCode, LeaderboardEntry entry, Replay replay) throws IOException {
        Map<String, Object> req = Protocol.request(Protocol.OP_SUBMIT);
        req.put("pv", (long) Protocol.PROTOCOL_VERSION);
        req.put("code", transferCode);
        req.put("entry", LeaderboardCodec.toJson(entry, false));
        if (replay != null) {
            req.put("replay", ReplayCodec.toJson(replay));
        }
        Map<String, Object> res = client.request(req);
        try {
            return SubmitResult.valueOf(String.valueOf(res.get("result")));
        } catch (IllegalArgumentException e) {
            throw new IOException("Server 回應格式錯誤（result）");
        }
    }

    @Override
    public Board query(String levelId, int limit, String transferCode) throws IOException {
        Map<String, Object> req = Protocol.request(Protocol.OP_TOP);
        req.put("levelId", levelId);
        req.put("limit", (long) limit);
        req.put("code", transferCode == null ? "" : transferCode);
        Map<String, Object> res = client.request(req);
        try {
            return LeaderboardCodec.boardFromJson(res, "Server 回應");
        } catch (RuntimeException e) {
            throw new IOException("Server 回應格式錯誤：" + e.getMessage(), e);
        }
    }
}
