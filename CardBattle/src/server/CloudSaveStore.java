package server;

import data.DataException;
import data.JsonFiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 雲端存檔（server_data/cloud_saves.json）：key = 固定繼承碼，value = 該玩家最新的 PlayerSave（JSON）。
 * 另有 meta 區段記錄每份存檔的最後備份時間（savedAt，毫秒）；沒有 meta 區段的檔案當作時間未知。
 */
public class CloudSaveStore {

    public static final String FILE_NAME = "cloud_saves.json";

    /** 管理介面的一列：繼承碼（完整 / 遮罩）、玩家名稱、通關數、最後備份時間（未知為 null）。 */
    public record Summary(String code, String maskedCode, String displayName, int clearedCount, Long savedAt) {
    }

    private final Path file;
    private final Map<String, Object> saves = new LinkedHashMap<>();
    private final Map<String, Long> savedAt = new LinkedHashMap<>();

    public CloudSaveStore(Path file) {
        this.file = file;
        if (file != null) {
            try {
                Object root = JsonFiles.read(file);
                if (root != null) {
                    Object s = ((Map<?, ?>) root).get("saves");
                    if (!(s instanceof Map<?, ?> m)) {
                        throw new DataException("saves 必須是 JSON 物件");
                    }
                    m.forEach((k, v) -> saves.put(String.valueOf(k), v));
                    if (((Map<?, ?>) root).get("meta") instanceof Map<?, ?> meta) {
                        meta.forEach((k, v) -> {
                            if (v instanceof Map<?, ?> info && info.get("savedAt") instanceof Number n) {
                                savedAt.put(String.valueOf(k), n.longValue());
                            }
                        });
                    }
                }
            } catch (DataException | ClassCastException e) {
                saves.clear();
                savedAt.clear();
                System.err.println("[Server] 雲端存檔檔案無法讀取，已當作空的：" + e.getMessage());
                try {
                    Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
                } catch (java.io.IOException ignored) {
                    // 備份失敗不影響 Server
                }
            }
        }
    }

    public synchronized void put(String code, Object saveJson) {
        saves.put(code, saveJson);
        savedAt.put(code, System.currentTimeMillis());
        if (file != null) {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("saves", new LinkedHashMap<>(saves));
            Map<String, Object> meta = new LinkedHashMap<>();
            savedAt.forEach((k, v) -> {
                Map<String, Object> info = new LinkedHashMap<>();
                info.put("savedAt", v);
                meta.put(k, info);
            });
            root.put("meta", meta);
            JsonFiles.write(file, root);
        }
    }

    /** 管理介面：每份雲端存檔的摘要（依繼承碼排序）。 */
    public synchronized List<Summary> summaries() {
        List<Summary> out = new ArrayList<>();
        for (Map.Entry<String, Object> e : saves.entrySet()) {
            String name = "?";
            int cleared = 0;
            if (e.getValue() instanceof Map<?, ?> m) {
                name = m.get("playerName") + "#" + m.get("playerTag");
                if (m.get("clearedLevels") instanceof List<?> l) {
                    cleared = l.size();
                }
            }
            out.add(new Summary(e.getKey(), mask(e.getKey()), name, cleared, savedAt.get(e.getKey())));
        }
        out.sort(Comparator.comparing(Summary::code));
        return out;
    }

    /** 遮罩繼承碼：CB-ABCD-EFGH -> CB-AB**-****（日誌與管理介面預設只顯示這個）。 */
    public static String mask(String code) {
        if (code == null || code.length() < 5) {
            return "****";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            sb.append(i < 5 || c == '-' ? c : '*');
        }
        return sb.toString();
    }

    /** 沒有這組繼承碼回傳 null。 */
    public synchronized Object get(String code) {
        return saves.get(code);
    }

    public synchronized int size() {
        return saves.size();
    }
}
