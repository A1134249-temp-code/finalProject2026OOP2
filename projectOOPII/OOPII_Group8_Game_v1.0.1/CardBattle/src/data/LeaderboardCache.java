package data;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全球排行榜的本機快取（leaderboard_cache.json）：每次成功向 Server 查詢就覆寫該關的快取，
 * 連不上 Server 時改讀這份資料，並在畫面上標示「離線快取」。me 以繼承碼為 key 記下自己的名次。
 * 它只是「上次看到的樣子」，不是榜單本身；檔案壞掉就當作沒有快取。path 為 null 時只存在記憶體。
 */
public class LeaderboardCache {

    public static final String FILE_NAME = "leaderboard_cache.json";

    private final Path file;
    /** levelId → { "top": [...], "me": { code → {rank, entry} } } */
    private final Map<String, Object> levels = new LinkedHashMap<>();

    public LeaderboardCache(Path file) {
        this.file = file;
        if (file != null) {
            try {
                Object root = JsonFiles.read(file);
                if (root != null) {
                    Fields f = new Fields(root, FILE_NAME);
                    for (var e : ((Map<?, ?>) f.raw("levels")).entrySet()) {
                        levels.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
            } catch (DataException | ClassCastException e) {
                levels.clear();
                System.err.println("[排行榜快取] 檔案無法讀取，已當作沒有快取：" + e.getMessage());
            }
        }
    }

    @SuppressWarnings("unchecked")
    public synchronized void put(String levelId, LeaderboardService.Board board, String transferCode) {
        Map<String, Object> level = (Map<String, Object>) levels.get(levelId);
        Map<String, Object> me = new LinkedHashMap<>();
        if (level != null && level.get("me") instanceof Map<?, ?> old) {
            ((Map<String, Object>) old).forEach(me::put);
        }
        Map<String, Object> mine = new LinkedHashMap<>();
        mine.put("rank", (long) board.myRank());
        if (board.mine() != null) {
            mine.put("entry", LeaderboardCodec.toJson(board.mine(), false));
        }
        me.put(transferCode, mine);
        Map<String, Object> fresh = new LinkedHashMap<>();
        fresh.put("top", LeaderboardCodec.listToJson(board.top(), false));
        fresh.put("me", me);
        levels.put(levelId, fresh);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("levels", new LinkedHashMap<>(levels));
        if (file != null) {
            try {
                JsonFiles.write(file, root);
            } catch (DataException e) {
                System.err.println("[排行榜快取] " + e.getMessage());
            }
        }
    }

    /** 沒有這一關的快取回傳 null。 */
    @SuppressWarnings("unchecked")
    public synchronized LeaderboardService.Board get(String levelId, String transferCode) {
        Object raw = levels.get(levelId);
        if (raw == null) {
            return null;
        }
        try {
            Fields level = new Fields(raw, FILE_NAME + ".levels." + levelId);
            var top = LeaderboardCodec.listFromJson(level.raw("top"), "top");
            int rank = 0;
            LeaderboardEntry mine = null;
            if (level.has("me") && ((Map<String, Object>) level.raw("me")).get(transferCode) != null) {
                Fields m = new Fields(((Map<String, Object>) level.raw("me")).get(transferCode), "me");
                rank = m.integer("rank", 0);
                if (m.has("entry")) {
                    mine = LeaderboardCodec.fromJson(m.raw("entry"), "me.entry");
                }
            }
            return new LeaderboardService.Board(top, rank, mine);
        } catch (DataException | ClassCastException e) {
            return null;
        }
    }
}
