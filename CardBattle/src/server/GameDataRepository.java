package server;

import data.DataException;
import data.DataFingerprint;
import data.DataLoader;
import data.FileUtil;
import data.GameData;
import data.GameVersion;
import data.JsonFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 伺服器的權威遊戲資料：server_data/gamedata/ 的 cards / characters / levels。
 *  - 每個請求開始時取一次 {@link #current()}，同一個請求內不會遇到資料切換一半的狀態。
 *  - {@link #reload()}：重新讀 gamedata/ -> DataLoader.load 驗證 -> 成功才替換；失敗維持舊版。
 *  - 每個成功載入的版本都在 gamedata_versions/r&lt;規則版本&gt;_&lt;指紋前 16 碼&gt;/ 留一份快照，保留最近 20 版
 *    （一版只有三個小檔案，約 10 KB；管理介面的編輯器每次套用都會產生新版本，保留太少會讓離線玩家的待補傳紀錄很快失效）；
 *    補傳的舊紀錄依它的 dataVersion 找回當時的資料來重播（{@link #forVersion}，LRU 快取 2 份）。
 *  - 不會讀 Client 的 resources/：資料夾不存在就直接失敗。
 *  - 每個版本資料夾有一份 meta.json（流水號 seq、建立時間、來源、差異摘要、備註、每次上線的紀錄），管理介面以 v12 這種名稱
 *    顯示（{@link VersionInfo}）。資料夾的命名方式不變，所以重播依 dataVersion 找版本的邏輯不受影響。
 *    淘汰依「最後一次上線」排序：剛還原過的舊版本不會馬上被刪掉；目前的線上版本一定保留（所以重啟後流水號會延續）。
 *    沒有 meta.json 的舊版本：依資料夾的修改時間補上流水號，來源標成「未知」。
 */
public final class GameDataRepository {

    public static final int KEEP_VERSIONS = 20;
    private static final int CACHE_SIZE = 2;
    /** 單一檔案上限（防止過大的檔案被載入與下載）。 */
    public static final int MAX_FILE_BYTES = 512 * 1024;

    /** 一個已載入的資料版本。fileTexts = 檔案全文（fetch_file 直接回傳記憶體中的內容，不在請求當下讀磁碟）。 */
    public record Snapshot(GameData data, String version, Map<String, String> fileHashes,
                           Map<String, String> fileTexts, ScoreValidator validator, Instant loadedAt) {
        public String shortVersion() {
            return DataFingerprint.shortOf(version);
        }
    }

    public static final String META_FILE = "meta.json";

    /** 重新載入的結果。changed = 版本是否改變；失敗時 message 是原因（DataException 的訊息）。 */
    public record ReloadResult(boolean ok, boolean changed, String version, String message) {
    }

    private final Path dataDir;
    private final Path versionsDir;
    private volatile Snapshot current;
    private final Map<String, GameData> cache = new LinkedHashMap<>(4, 0.75f, true);
    private volatile VersionCache versionCache;

    /** 建立時就載入一次；失敗直接丟 DataException（伺服器啟動失敗並提示路徑）。 */
    public GameDataRepository(Path dataDir, Path versionsDir) {
        this.dataDir = dataDir;
        this.versionsDir = versionsDir;
        if (!Files.isDirectory(dataDir)) {
            throw new DataException("找不到伺服器的遊戲資料夾：" + dataDir.toAbsolutePath()
                    + "（請放入 cards.json、characters.json、levels.json；伺服器不會改讀 Client 的 resources/）");
        }
        migrateLegacy();
        Snapshot first = load();
        this.current = first;
        // 重啟時線上版本就是上次最後上線的那一版：不算「再次上線」，不加紀錄
        List<VersionInfo> known = versions();
        boolean stillOnline = !known.isEmpty() && known.get(0).version().equals(first.version());
        if (!stillOnline) {
            Map<String, String> previous = null;
            if (!known.isEmpty()) {
                try {
                    previous = versionTexts(known.get(0).name());
                } catch (DataException e) {
                    previous = null;
                }
            }
            activate(first, VersionSource.STARTUP, "", 0, previous);
        }
    }

    /** 標準配置：storeDir/gamedata 與 storeDir/gamedata_versions。 */
    public static GameDataRepository inStore(Path storeDir) {
        return new GameDataRepository(storeDir.resolve("gamedata"), storeDir.resolve("gamedata_versions"));
    }

    public Snapshot current() {
        return current;
    }

    public Path dataDir() {
        return dataDir;
    }

    /**
     * 以「資料倉儲的鎖」執行一段工作（與 {@link #reload()} 同一把鎖）。管理介面的編輯器在套用時使用：
     * 從檢查磁碟、寫入、逐檔替換到重新載入，整段期間不會有另一個 reload 讀到「一部分新、一部分舊」的檔案。
     */
    public synchronized <T> T exclusive(java.util.function.Supplier<T> work) {
        return work.get();
    }

    /** 磁碟上 gamedata/ 三個檔案目前的正規化指紋（讀不到或不是合法 JSON 的檔案為 null）。 */
    public Map<String, String> diskHashes() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : DataFingerprint.FILES) {
            try {
                out.put(name, DataFingerprint.ofText(Files.readString(dataDir.resolve(name), StandardCharsets.UTF_8)));
            } catch (IOException | DataException e) {
                out.put(name, null);
            }
        }
        return out;
    }

    /** 重新讀取 gamedata/（來源：重新載入（磁碟））。 */
    public synchronized ReloadResult reload() {
        return reload(VersionSource.RELOAD, "", 0);
    }

    /**
     * 重新讀取 gamedata/：成功且內容改變時成為新的線上版本，並在版本資訊中記錄來源與備註；失敗維持舊版。
     * @param restoredFrom source = RESTORE 時，還原的是哪個流水號
     */
    public synchronized ReloadResult reload(VersionSource source, String note, int restoredFrom) {
        Snapshot fresh;
        try {
            fresh = load();
        } catch (DataException e) {
            return new ReloadResult(false, false, current.version(), e.getMessage());
        }
        Snapshot before = current;
        boolean changed = !fresh.version().equals(before.version());
        current = fresh;
        if (changed) {
            activate(fresh, source, note, restoredFrom, before.fileTexts());
        }
        return new ReloadResult(true, changed, fresh.version(), changed ? "已載入新版本 " + describe(fresh.version()) : "資料沒有變更");
    }

    // ------------------------------------------------------------------ 版本資訊
    /**
     * 保留中的版本（依最後一次上線新到舊）。manifest 請求與管理介面每秒都會用到，所以快取起來：
     * 這個類別自己寫入版本資料夾後會清掉快取；外部新增 / 刪除資料夾會改變 versionsDir 的修改時間，也會重讀。
     */
    public List<VersionInfo> versions() {
        long stamp = mtime(versionsDir);
        VersionCache c = versionCache;
        if (c != null && c.stamp() == stamp) {
            return c.list();
        }
        List<VersionInfo> list = List.copyOf(scanVersions());
        versionCache = new VersionCache(stamp, list);
        return list;
    }

    private record VersionCache(long stamp, List<VersionInfo> list) {
    }

    private List<VersionInfo> scanVersions() {
        List<VersionInfo> out = new ArrayList<>();
        if (!Files.isDirectory(versionsDir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(versionsDir)) {
            for (Path dir : s.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().endsWith(".tmp")).toList()) {
                VersionInfo v = readMeta(dir);
                if (v != null) {
                    out.add(v);
                }
            }
        } catch (IOException e) {
            return out;
        }
        out.sort(Comparator.comparingLong(VersionInfo::order).thenComparingInt(VersionInfo::seq).reversed());
        return out;
    }

    /** 某個完整指紋的版本資訊。 */
    public Optional<VersionInfo> info(String version) {
        if (version == null) {
            return Optional.empty();
        }
        return versions().stream().filter(v -> v.version().equals(version)).findFirst();
    }

    /** 事件日誌、對話框用的名稱：v12（不在保留範圍內時退回指紋前 8 碼）。 */
    public String labelOf(String version) {
        return info(version).map(VersionInfo::label).orElse(version == null ? "?" : DataFingerprint.shortOf(version).substring(0, 8));
    }

    /** v12（a1b2c3d4）。 */
    public String describe(String version) {
        return info(version).map(v -> v.label() + "（" + v.fp8() + "）")
                .orElse(version == null ? "?" : DataFingerprint.shortOf(version).substring(0, 8));
    }

    /** 目前線上版本的完整一行（總覽用）。 */
    public String currentLine() {
        return info(current.version()).map(VersionInfo::line).orElse(current.shortVersion());
    }

    /** 現行版本或保留中的歷史版本（只找相同規則版本的快照）；找不到回傳 empty。 */
    public Optional<GameData> forVersion(String version) {
        if (version == null || version.isEmpty()) {
            return Optional.empty();
        }
        Snapshot now = current;
        if (now.version().equals(version)) {
            return Optional.of(now.data());
        }
        Path dir = versionDir(version);
        if (!Files.isDirectory(dir)) {
            synchronized (cache) {
                cache.remove(version);                  // 已超出保留範圍（快照被刪除）：快取也不再使用
            }
            return Optional.empty();
        }
        synchronized (cache) {
            GameData hit = cache.get(version);
            if (hit != null) {
                return Optional.of(hit);
            }
        }
        try {
            GameData old = DataLoader.load(dir);
            if (!old.fingerprint().equals(version)) {
                return Optional.empty();                // 前 16 碼相同但不是同一版（理論上幾乎不會發生）
            }
            synchronized (cache) {
                cache.put(version, old);
                while (cache.size() > CACHE_SIZE) {
                    cache.remove(cache.keySet().iterator().next());
                }
            }
            return Optional.of(old);
        } catch (DataException e) {
            return Optional.empty();
        }
    }

    /** 保留中的歷史版本資料夾名稱（依最後一次上線新到舊）。 */
    public List<String> retainedVersions() {
        return versions().stream().map(VersionInfo::name).toList();
    }

    /**
     * 管理介面「還原此版本」：讀出某個保留中版本的三個檔案全文。name 必須是 {@link #retainedVersions()} 列出的名稱
     * （不接受任何路徑字元），找不到或讀不到丟 DataException。
     */
    public Map<String, String> versionTexts(String name) {
        if (name == null || !retainedVersions().contains(name) || !name.matches("r\\d+_[0-9a-f]{16}")) {
            throw new DataException("沒有這個保留中的版本：" + name);
        }
        Map<String, String> texts = new LinkedHashMap<>();
        for (String f : DataFingerprint.FILES) {
            try {
                texts.put(f, Files.readString(versionsDir.resolve(name).resolve(f), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new DataException("讀取歷史版本失敗：" + name + "/" + f + "（" + e.getMessage() + "）", e);
            }
        }
        return texts;
    }

    private Snapshot load() {
        Map<String, String> texts = new LinkedHashMap<>();
        for (String name : DataFingerprint.FILES) {
            Path f = dataDir.resolve(name);
            try {
                if (Files.size(f) > MAX_FILE_BYTES) {
                    throw new DataException(name + " 超過 " + (MAX_FILE_BYTES / 1024) + " KB 上限");
                }
                texts.put(name, Files.readString(f, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new DataException("讀取失敗：" + f.toAbsolutePath() + "（" + e.getMessage() + "）", e);
            }
        }
        GameData data = DataLoader.load(dataDir);
        for (String name : DataFingerprint.FILES) {               // 讀全文與載入之間檔案被改了：這次不採用，避免 fetch_file 與驗證用的資料不同
            if (!DataFingerprint.ofText(texts.get(name)).equals(data.fileFingerprints().get(name))) {
                throw new DataException(name + " 在載入過程中被修改，請再重新載入一次");
            }
        }
        return new Snapshot(data, data.fingerprint(), data.fileFingerprints(), Map.copyOf(texts),
                new ScoreValidator(data), Instant.now());
    }

    private Path versionDir(String version) {
        return versionsDir.resolve("r" + GameVersion.RULES_VERSION + "_" + DataFingerprint.shortOf(version));
    }

    /**
     * 讓 s 成為線上版本：資料夾不存在就建立快照與 meta.json（新的流水號、和上一版的差異摘要）；
     * 已存在（還原、或磁碟改回某個舊版本）就在它的 activations 加一筆。之後依最後一次上線淘汰，只保留 KEEP_VERSIONS 版。
     * 寫入失敗不影響伺服器運作。previousTexts = 上一個線上版本的全文（沒有就為 null）。
     */
    private void activate(Snapshot s, VersionSource source, String note, int restoredFrom, Map<String, String> previousTexts) {
        try {
            Files.createDirectories(versionsDir);
            List<VersionInfo> all = versions();
            long n = all.stream().flatMap(v -> v.activations().stream()).mapToLong(VersionInfo.Activation::n).max().orElse(0) + 1;
            String now = LocalDateTime.now().format(VersionInfo.STORED);
            VersionInfo.Activation act = new VersionInfo.Activation(now, source, restoredFrom, n);
            Path dir = versionDir(s.version());
            VersionInfo existing = Files.isDirectory(dir) ? readMeta(dir) : null;
            if (existing != null) {
                List<VersionInfo.Activation> acts = new ArrayList<>(existing.activations());
                acts.add(act);
                writeMeta(dir, new VersionInfo(existing.name(), existing.version(), existing.seq(), existing.createdAt(),
                        existing.source(), existing.restoredFrom(), existing.summary(), existing.note(), acts));
            } else {
                Path tmp = versionsDir.resolve(dir.getFileName() + ".tmp");
                if (Files.exists(tmp)) {
                    FileUtil.deleteTree(tmp);
                }
                Files.createDirectories(tmp);
                for (String name : DataFingerprint.FILES) {
                    Files.writeString(tmp.resolve(name), s.fileTexts().get(name), StandardCharsets.UTF_8);
                }
                int seq = all.stream().mapToInt(VersionInfo::seq).max().orElse(0) + 1;
                List<String> summary;
                try {
                    summary = previousTexts == null ? List.of("初始版本") : DataEditor.diff(previousTexts, s.fileTexts());
                } catch (RuntimeException e) {
                    summary = List.of();
                }
                writeMeta(tmp, new VersionInfo(dir.getFileName().toString(), s.version(), seq, now, source, restoredFrom,
                        summary, note == null ? "" : note.trim(), List.of(act)));
                if (Files.exists(dir)) {
                    FileUtil.deleteTree(dir);                        // 沒有 meta.json 又讀不出來的殘留資料夾
                }
                Files.move(tmp, dir);
            }
            versionCache = null;                           // 改寫 meta.json 不一定會改變 versionsDir 的修改時間
            List<VersionInfo> sorted = versions();
            String keep = dir.getFileName().toString();
            int kept = 0;
            for (VersionInfo v : sorted) {
                if (v.name().equals(keep) || kept < KEEP_VERSIONS) {
                    kept++;
                    continue;
                }
                FileUtil.deleteTree(versionsDir.resolve(v.name()));
            }
        } catch (IOException | DataException e) {
            System.err.println("[Server] 無法建立資料版本快照：" + e.getMessage());
        } finally {
            versionCache = null;
        }
    }

    private static void writeMeta(Path dir, VersionInfo v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", (long) v.seq());
        m.put("version", v.version());
        m.put("createdAt", v.createdAt());
        m.put("source", v.source().name());
        if (v.restoredFrom() > 0) {
            m.put("restoredFrom", (long) v.restoredFrom());
        }
        m.put("summary", new ArrayList<Object>(v.summary()));
        m.put("note", v.note());
        List<Object> acts = new ArrayList<>();
        for (VersionInfo.Activation a : v.activations()) {
            Map<String, Object> am = new LinkedHashMap<>();
            am.put("at", a.at());
            am.put("source", a.source().name());
            if (a.restoredFrom() > 0) {
                am.put("restoredFrom", (long) a.restoredFrom());
            }
            am.put("n", a.n());
            acts.add(am);
        }
        m.put("activations", acts);
        JsonFiles.write(dir.resolve(META_FILE), m);
    }

    /** 讀 meta.json；沒有或壞掉回傳 null（舊資料在建構時由 migrateLegacy 補上）。 */
    private static VersionInfo readMeta(Path dir) {
        try {
            if (!(JsonFiles.read(dir.resolve(META_FILE)) instanceof Map<?, ?> m)) {
                return null;
            }
            List<String> summary = new ArrayList<>();
            if (m.get("summary") instanceof List<?> l) {
                l.forEach(o -> summary.add(String.valueOf(o)));
            }
            List<VersionInfo.Activation> acts = new ArrayList<>();
            if (m.get("activations") instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> a) {
                        acts.add(new VersionInfo.Activation(String.valueOf(a.get("at")), VersionSource.parse(String.valueOf(a.get("source"))),
                                num(a.get("restoredFrom")), num(a.get("n"))));
                    }
                }
            }
            return new VersionInfo(dir.getFileName().toString(), String.valueOf(m.get("version")), num(m.get("seq")),
                    String.valueOf(m.get("createdAt")), VersionSource.parse(String.valueOf(m.get("source"))), num(m.get("restoredFrom")),
                    summary, m.get("note") instanceof String n ? n : "", acts);
        } catch (DataException | ClassCastException e) {
            return null;
        }
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    /** 沒有 meta.json 的舊版本：依資料夾修改時間（舊到新）補上流水號，來源「未知」。 */
    private void migrateLegacy() {
        if (!Files.isDirectory(versionsDir)) {
            return;
        }
        try {
            List<Path> legacy;
            try (Stream<Path> st = Files.list(versionsDir)) {
                legacy = new ArrayList<>(st.filter(Files::isDirectory)
                        .filter(p -> !p.getFileName().toString().endsWith(".tmp"))
                        .filter(p -> !Files.exists(p.resolve(META_FILE))).toList());
            }
            legacy.sort(Comparator.comparingLong(GameDataRepository::mtime));
            List<VersionInfo> known = versions();
            int seq = known.stream().mapToInt(VersionInfo::seq).max().orElse(0);
            long n = known.stream().flatMap(v -> v.activations().stream()).mapToLong(VersionInfo.Activation::n).max().orElse(0);
            for (Path dir : legacy) {
                Map<String, String> hashes = new LinkedHashMap<>();
                try {
                    for (String f : DataFingerprint.FILES) {
                        hashes.put(f, DataFingerprint.ofText(Files.readString(dir.resolve(f), StandardCharsets.UTF_8)));
                    }
                } catch (IOException | DataException e) {
                    continue;                                      // 讀不出來的殘留資料夾：略過
                }
                String at = LocalDateTime.ofInstant(Instant.ofEpochMilli(mtime(dir)), ZoneId.systemDefault()).format(VersionInfo.STORED);
                writeMeta(dir, new VersionInfo(dir.getFileName().toString(), DataFingerprint.overall(hashes), ++seq, at,
                        VersionSource.UNKNOWN, 0, List.of(), "", List.of(new VersionInfo.Activation(at, VersionSource.UNKNOWN, 0, ++n))));
            }
        } catch (IOException | DataException e) {
            System.err.println("[Server] 舊版本資料夾補上版本資訊失敗：" + e.getMessage());
        } finally {
            versionCache = null;
        }
    }

    private static long mtime(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

}
