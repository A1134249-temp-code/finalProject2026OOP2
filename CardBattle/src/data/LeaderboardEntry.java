package data;

import java.util.List;

/**
 * 排行榜上的一筆成績：誰、哪一關、花了幾回合、用哪些角色與牌組通關。
 * ownerId 是繼承碼的雜湊，只存在 Server 端（用來辨識同一位玩家，改名也不會變）；傳給 Client 的紀錄一律是空字串。
 * verified = 經過重播驗證（範例榜單、舊資料為 false）；dataVersion = 驗證時使用的資料版本（舊資料為空字串）。
 */
public record LeaderboardEntry(String playerName, String playerTag, String levelId, int turns, long timestamp,
                               List<PartyMember> party, String ownerId, boolean verified, String dataVersion) {

    public LeaderboardEntry {
        party = List.copyOf(party);
        ownerId = ownerId == null ? "" : ownerId;
        dataVersion = dataVersion == null ? "" : dataVersion;
    }

    /** 未驗證的紀錄（不含 verified / dataVersion 欄位）。 */
    public LeaderboardEntry(String playerName, String playerTag, String levelId, int turns, long timestamp,
                            List<PartyMember> party, String ownerId) {
        this(playerName, playerTag, levelId, turns, timestamp, party, ownerId, false, "");
    }

    public LeaderboardEntry(String playerName, String playerTag, String levelId, int turns, long timestamp,
                            List<PartyMember> party) {
        this(playerName, playerTag, levelId, turns, timestamp, party, "");
    }

    /** 「Name#Tag」。 */
    public String displayName() {
        return playerName + "#" + playerTag;
    }

    public LeaderboardEntry withOwner(String owner, long newTimestamp) {
        return new LeaderboardEntry(playerName, playerTag, levelId, turns, newTimestamp, party, owner, verified, dataVersion);
    }

    public LeaderboardEntry withoutOwner() {
        return new LeaderboardEntry(playerName, playerTag, levelId, turns, timestamp, party, "", verified, dataVersion);
    }

    /** 換成新的顯示名稱（改名同步），其他欄位不變。 */
    public LeaderboardEntry withName(String name, String tag) {
        return new LeaderboardEntry(name, tag, levelId, turns, timestamp, party, ownerId, verified, dataVersion);
    }

    /** Server 驗證後蓋上的結果。 */
    public LeaderboardEntry withVerdict(boolean isVerified, String version) {
        return new LeaderboardEntry(playerName, playerTag, levelId, turns, timestamp, party, ownerId, isVerified, version);
    }
}
