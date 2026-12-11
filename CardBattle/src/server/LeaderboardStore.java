package server;

import data.DataException;
import data.JsonFiles;
import data.LeaderboardCodec;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.TransferCodes;
import net.ServerRejectedException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Server 端「真正的」全球排行榜（server_data/leaderboard.json）：每位玩家（以繼承碼雜湊 ownerId 辨識）每關只留最佳一筆。
 * 時間戳一律由 Server 蓋（Client 傳來的不採用），並保證嚴格遞增，讓「同回合先達成者在前」不會平手。
 * 檔案壞掉時另存 .broken 並當作空榜單，Server 不會因此起不來。
 */
public class LeaderboardStore implements LeaderboardService {

    public static final String FILE_NAME = "leaderboard.json";

    private final Path file;
    private final List<LeaderboardEntry> entries = new ArrayList<>();
    private long lastTime;

    public LeaderboardStore(Path file) {
        this.file = file;
        if (file != null) {
            try {
                Object root = JsonFiles.read(file);
                if (root != null) {
                    entries.addAll(LeaderboardCodec.listFromJson(
                            ((Map<?, ?>) root).get("entries"), FILE_NAME + ".entries"));
                }
            } catch (DataException | ClassCastException e) {
                entries.clear();
                System.err.println("[Server] 排行榜檔案無法讀取，已當作空榜單：" + e.getMessage());
                try {
                    Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
                } catch (java.io.IOException ignored) {
                    // 備份失敗不影響 Server
                }
            }
        }
        for (LeaderboardEntry e : entries) {
            lastTime = Math.max(lastTime, e.timestamp());
        }
    }

    @Override
    public synchronized SubmitResult submit(String transferCode, LeaderboardEntry entry) throws ServerRejectedException {
        String owner = TransferCodes.ownerId(transferCode);
        for (LeaderboardEntry other : entries) {
            if (!other.ownerId().equals(owner) && other.displayName().equals(entry.displayName())) {
                throw new ServerRejectedException("name_taken",
                        "「" + entry.displayName() + "」已被其他玩家使用，請先修改名稱再挑戰");
            }
        }
        long now = Math.max(System.currentTimeMillis(), lastTime + 1);
        lastTime = now;
        LeaderboardEntry fresh = entry.withOwner(owner, now);

        // 這位玩家改過名字：把他其他關卡的紀錄也換成最新的顯示名稱
        for (int i = 0; i < entries.size(); i++) {
            LeaderboardEntry e = entries.get(i);
            if (e.ownerId().equals(owner) && !e.displayName().equals(fresh.displayName())) {
                entries.set(i, e.withName(fresh.playerName(), fresh.playerTag()));
            }
        }
        SubmitResult result = SubmitResult.ADDED;
        boolean replaced = false;
        for (int i = 0; i < entries.size(); i++) {
            LeaderboardEntry old = entries.get(i);
            if (old.ownerId().equals(owner) && old.levelId().equals(fresh.levelId())) {
                if (fresh.turns() < old.turns()) {
                    entries.set(i, fresh);
                    result = SubmitResult.IMPROVED;
                } else {
                    result = SubmitResult.NOT_IMPROVED;
                }
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            entries.add(fresh);
        }
        save();
        return result;
    }

    /**
     * 玩家改名（由 Server 在驗證通過的 backup 後呼叫）：把這位玩家（繼承碼雜湊 ownerId）在所有關卡的紀錄換成新名稱 / Tag。
     * 名稱已被其他玩家使用時不更新（避免榜上出現兩個同名玩家），回傳 false。
     * @return 是否有任何紀錄被更新（並已原子寫回檔案）
     */
    public synchronized boolean renamePlayer(String transferCode, String playerName, String playerTag) {
        String owner = TransferCodes.ownerId(transferCode);
        String newDisplay = playerName + "#" + playerTag;
        for (LeaderboardEntry other : entries) {
            if (!other.ownerId().equals(owner) && other.displayName().equals(newDisplay)) {
                return false;
            }
        }
        boolean changed = false;
        for (int i = 0; i < entries.size(); i++) {
            LeaderboardEntry e = entries.get(i);
            if (e.ownerId().equals(owner) && !e.displayName().equals(newDisplay)) {
                entries.set(i, e.withName(playerName, playerTag));
                changed = true;
            }
        }
        if (changed) {
            save();
        }
        return changed;
    }

    /**
     * 這位玩家（ownerId）有紀錄的關卡 = 他通關過的關卡（伺服器進度驗證的依據）。
     * 未經重播驗證的紀錄（verified = false）也算數；範例榜單沒有 ownerId，不屬於任何玩家。
     */
    public synchronized Set<String> clearedLevels(String ownerId) {
        Set<String> out = new TreeSet<>();
        if (ownerId == null || ownerId.isEmpty()) {
            return out;
        }
        for (LeaderboardEntry e : entries) {
            if (e.ownerId().equals(ownerId)) {
                out.add(e.levelId());
            }
        }
        return out;
    }

    /** 管理介面：有紀錄的關卡 id（排序）。 */
    public synchronized List<String> levels() {
        return entries.stream().map(LeaderboardEntry::levelId).distinct().sorted().toList();
    }

    /** 管理介面：某關的全部紀錄（含 ownerId、verified、dataVersion），依名次排序。 */
    public synchronized List<LeaderboardEntry> entries(String levelId) {
        return entries.stream()
                .filter(e -> e.levelId().equals(levelId))
                .sorted(Comparator.comparingInt(LeaderboardEntry::turns).thenComparingLong(LeaderboardEntry::timestamp))
                .toList();
    }

    /** 全部紀錄筆數。 */
    public synchronized int size() {
        return entries.size();
    }

    /**
     * 管理介面：刪除某位玩家在某關的紀錄，立即寫檔。等於移除他這一關的通關證明。
     * @return 是否真的刪除了一筆
     */
    public synchronized boolean remove(String levelId, String ownerId) {
        boolean removed = entries.removeIf(e -> e.levelId().equals(levelId) && e.ownerId().equals(ownerId));
        if (removed) {
            save();
        }
        return removed;
    }

    @Override
    public synchronized Board query(String levelId, int limit, String transferCode) {
        List<LeaderboardEntry> sorted = entries.stream()
                .filter(e -> e.levelId().equals(levelId))
                .sorted(Comparator.comparingInt(LeaderboardEntry::turns).thenComparingLong(LeaderboardEntry::timestamp))
                .toList();
        int rank = 0;
        LeaderboardEntry mine = null;
        if (TransferCodes.isValid(transferCode)) {
            String owner = TransferCodes.ownerId(transferCode);
            for (int i = 0; i < sorted.size(); i++) {
                if (sorted.get(i).ownerId().equals(owner)) {
                    rank = i + 1;
                    mine = sorted.get(i).withoutOwner();
                    break;
                }
            }
        }
        List<LeaderboardEntry> top = sorted.stream().limit(Math.max(0, limit)).map(LeaderboardEntry::withoutOwner).toList();
        return new Board(top, rank, mine);
    }

    private void save() {
        if (file == null) {
            return;
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("entries", LeaderboardCodec.listToJson(entries, true));
        try {
            JsonFiles.write(file, root);
        } catch (DataException e) {
            System.err.println("[Server] " + e.getMessage());
        }
    }
}
