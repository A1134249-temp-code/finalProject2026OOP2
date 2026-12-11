package data;

import battle.Replay;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 本機「個人紀錄」（personal_history.json）：這台電腦上每一次正式關卡通關都會記一筆，不去重、不覆蓋。
 * owner 是當時存檔的繼承碼，換了存檔（輸入別人的繼承碼）就只會看到屬於那份存檔的紀錄。
 *
 * 每筆紀錄帶著重播（replay，可為 null）與上傳狀態 uploadState：
 *   PENDING    還沒成功上傳（離線、或可重試的錯誤），之後自動補傳
 *   SYNCED     已上傳（Server 接受，不論有沒有刷新最佳紀錄）
 *   REJECTED   Server 明確拒絕，不再重送；uploadNote = 原因
 *   LOCAL_ONLY 只留在本機、不送出（synced 格式的紀錄沒有重播、本機資料非官方、遊戲版本過舊）；uploadNote = 原因
 * 以 synced 布林值記錄狀態的檔案自動遷移：synced: true → SYNCED；synced: false → LOCAL_ONLY（這種紀錄沒有重播資料，必然被拒，所以不送出），並寫回檔案。
 * path 為 null 時只存在記憶體（測試用）。檔案壞掉就當作空的，不會讓遊戲打不開。
 */
public class PersonalHistory {

    public static final String FILE_NAME = "personal_history.json";

    /** synced 格式的紀錄遷移時寫入的說明。 */
    public static final String LEGACY_NOTE = "舊版紀錄沒有重播資料，無法上傳";

    public enum UploadState { PENDING, SYNCED, REJECTED, LOCAL_ONLY }

    public record Record(String id, String owner, String levelId, int turns, long timestamp, UploadState uploadState,
                         String uploadNote, List<PartyMember> party, Replay replay) {
        public Record {
            party = List.copyOf(party);
            uploadNote = uploadNote == null ? "" : uploadNote;
        }

        /** 已成功上傳。 */
        public boolean synced() {
            return uploadState == UploadState.SYNCED;
        }

        /** 還在等待上傳（之後會自動補傳）。 */
        public boolean pending() {
            return uploadState == UploadState.PENDING;
        }

        public Record withState(UploadState state, String note) {
            return new Record(id, owner, levelId, turns, timestamp, state, note, party, replay);
        }
    }

    private final Path file;
    private final List<Record> records = new ArrayList<>();
    private String loadWarning;

    public PersonalHistory(Path file) {
        this.file = file;
        if (file != null) {
            boolean migrated = false;
            try {
                Object root = JsonFiles.read(file);
                if (root != null) {
                    for (Fields f : new Fields(root, FILE_NAME).objects("entries")) {
                        UploadState state;
                        String note = f.str("uploadNote", "");
                        if (f.has("uploadState")) {
                            state = UploadState.valueOf(f.str("uploadState"));
                        } else {
                            migrated = true;
                            boolean synced = f.has("synced") && Boolean.TRUE.equals(f.raw("synced"));
                            state = synced ? UploadState.SYNCED : UploadState.LOCAL_ONLY;
                            note = synced ? "" : LEGACY_NOTE;
                        }
                        Replay replay = null;
                        if (f.has("replay") && f.raw("replay") != null) {
                            try {
                                replay = ReplayCodec.fromJson(f.raw("replay"), f.path() + ".replay");
                            } catch (DataException e) {
                                if (state == UploadState.PENDING) {
                                    state = UploadState.LOCAL_ONLY;
                                    note = "重播資料損壞，無法上傳";
                                }
                            }
                        }
                        records.add(new Record(f.str("id"), f.str("owner"), f.str("levelId"), f.integer("turns"),
                                (long) f.number("timestamp", 0), state, note, LeaderboardCodec.partyFromJson(f, "party"), replay));
                    }
                }
            } catch (DataException | IllegalArgumentException e) {
                records.clear();
                migrated = false;
                loadWarning = "個人紀錄檔案無法讀取，已當作空的：" + e.getMessage();
                System.err.println("[個人紀錄] " + loadWarning);
            }
            if (migrated) {
                save();
            }
        }
    }

    public String getLoadWarning() {
        return loadWarning;
    }

    /** 新增一筆沒有重播的紀錄（synced = true -> SYNCED，false -> PENDING）。測試與舊流程用。 */
    public synchronized Record add(String owner, String levelId, int turns, long timestamp, List<PartyMember> party,
                                   boolean synced) {
        return add(owner, levelId, turns, timestamp, party, null, synced ? UploadState.SYNCED : UploadState.PENDING, "");
    }

    /** 新增一筆（永遠新增，不覆蓋舊的）。回傳新增的紀錄。 */
    public synchronized Record add(String owner, String levelId, int turns, long timestamp, List<PartyMember> party,
                                   Replay replay, UploadState state, String note) {
        Record r = new Record(UUID.randomUUID().toString(), owner, levelId, turns, timestamp, state, note, party, replay);
        records.add(r);
        save();
        return r;
    }

    /** 某存檔在某關的所有紀錄：回合少者在前，同回合較新的在前。 */
    public synchronized List<Record> forLevel(String owner, String levelId) {
        return records.stream()
                .filter(r -> r.owner().equals(owner) && r.levelId().equals(levelId))
                .sorted(Comparator.comparingInt(Record::turns).thenComparing(Comparator.comparingLong(Record::timestamp).reversed()))
                .toList();
    }

    /** 待上傳（PENDING）的紀錄，依加入順序（= 時間順序，補傳時前面的關卡先上榜，後面關卡的進度驗證才會通過）。 */
    public synchronized List<Record> unsynced(String owner) {
        return records.stream().filter(r -> r.owner().equals(owner) && r.pending()).toList();
    }

    public synchronized Record get(String id) {
        return records.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
    }

    public synchronized void markSynced(String id) {
        mark(id, UploadState.SYNCED, "");
    }

    /** Server 明確拒絕：不再重送，note = 給玩家看的原因。 */
    public synchronized void markRejected(String id, String note) {
        mark(id, UploadState.REJECTED, note);
    }

    /** 只留在本機、不送出。 */
    public synchronized void markLocalOnly(String id, String note) {
        mark(id, UploadState.LOCAL_ONLY, note);
    }

    private void mark(String id, UploadState state, String note) {
        for (int i = 0; i < records.size(); i++) {
            Record r = records.get(i);
            if (r.id().equals(id)) {
                if (r.uploadState() != state || !r.uploadNote().equals(note)) {
                    records.set(i, r.withState(state, note));
                    save();
                }
                return;
            }
        }
    }

    public synchronized int size() {
        return records.size();
    }

    private void save() {
        if (file == null) {
            return;
        }
        List<Object> list = new ArrayList<>();
        for (Record r : records) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("owner", r.owner());
            m.put("levelId", r.levelId());
            m.put("turns", (long) r.turns());
            m.put("timestamp", r.timestamp());
            m.put("uploadState", r.uploadState().name());
            if (!r.uploadNote().isEmpty()) {
                m.put("uploadNote", r.uploadNote());
            }
            m.put("party", LeaderboardCodec.partyToJson(r.party()));
            if (r.replay() != null) {
                m.put("replay", ReplayCodec.toJson(r.replay()));
            }
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("entries", list);
        try {
            JsonFiles.write(file, root);
        } catch (DataException e) {
            System.err.println("[個人紀錄] " + e.getMessage());
        }
    }
}
