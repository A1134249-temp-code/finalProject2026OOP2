package data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LeaderboardEntry ↔ JSON 物件。party 只有 characterId 與 deckCardIds。ownerId、dataVersion 只在 Server 自己的檔案裡出現；
 * verified 一律寫出（Client 可忽略）。讀取時缺少 verified / dataVersion 就給預設值 false / ""（舊檔與範例榜單相容）。
 */
public final class LeaderboardCodec {

    private LeaderboardCodec() {
    }

    public static Map<String, Object> toJson(LeaderboardEntry e, boolean includeOwner) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (includeOwner) {
            m.put("ownerId", e.ownerId());
        }
        m.put("playerName", e.playerName());
        m.put("playerTag", e.playerTag());
        m.put("levelId", e.levelId());
        m.put("turns", (long) e.turns());
        m.put("timestamp", e.timestamp());
        m.put("party", partyToJson(e.party()));
        m.put("verified", e.verified());
        if (includeOwner) {
            m.put("dataVersion", e.dataVersion());
        }
        return m;
    }

    public static List<Object> partyToJson(List<PartyMember> party) {
        List<Object> list = new ArrayList<>();
        for (PartyMember p : party) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("characterId", p.characterId());
            pm.put("deckCardIds", new ArrayList<Object>(p.deckCardIds()));
            list.add(pm);
        }
        return list;
    }

    public static List<PartyMember> partyFromJson(Fields owner, String key) {
        List<PartyMember> party = new ArrayList<>();
        for (Fields m : owner.objects(key)) {
            party.add(new PartyMember(m.str("characterId"), m.strings("deckCardIds")));
        }
        return party;
    }

    /** path 只用於錯誤訊息。 */
    public static LeaderboardEntry fromJson(Object json, String path) {
        Fields f = new Fields(json, path);
        String tag = f.str("playerTag");
        if (!PlayerSave.isValidTag(tag)) {
            throw new DataException(path + ".playerTag 必須是 4 位數字");
        }
        String name = f.str("playerName");
        if (PlayerSave.nameError(name) != null) {
            throw new DataException(path + ".playerName 不合法：" + PlayerSave.nameError(name));
        }
        return new LeaderboardEntry(name, tag, f.str("levelId"), f.integer("turns"),
                (long) f.number("timestamp", 0), partyFromJson(f, "party"), f.str("ownerId", ""),
                f.bool("verified", false), f.str("dataVersion", ""));
    }

    public static List<LeaderboardEntry> listFromJson(Object json, String path) {
        List<LeaderboardEntry> out = new ArrayList<>();
        if (!(json instanceof List<?> list)) {
            throw new DataException(path + " 必須是 JSON 陣列 [ ... ]");
        }
        for (int i = 0; i < list.size(); i++) {
            out.add(fromJson(list.get(i), path + "[" + i + "]"));
        }
        return out;
    }

    public static List<Object> listToJson(List<LeaderboardEntry> entries, boolean includeOwner) {
        List<Object> out = new ArrayList<>();
        for (LeaderboardEntry e : entries) {
            out.add(toJson(e, includeOwner));
        }
        return out;
    }

    public static Map<String, Object> boardToJson(LeaderboardService.Board b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("top", listToJson(b.top(), false));
        m.put("myRank", (long) b.myRank());
        if (b.mine() != null) {
            m.put("mine", toJson(b.mine(), false));
        }
        return m;
    }

    public static LeaderboardService.Board boardFromJson(Object json, String path) {
        Fields f = new Fields(json, path);
        List<Object> top = f.list("top");
        LeaderboardEntry mine = f.has("mine") ? fromJson(f.raw("mine"), path + ".mine") : null;
        return new LeaderboardService.Board(listFromJson(top, path + ".top"), f.integer("myRank", 0), mine);
    }
}
