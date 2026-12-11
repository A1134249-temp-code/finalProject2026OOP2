package net;

import data.DataException;
import data.DataFingerprint;
import data.DataLoader;
import data.GameData;
import data.GameVersion;
import data.JsonFiles;
import data.PlayerSave;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Client 端的遊戲資料同步。只同步 3 個核心 JSON（DataFingerprint.FILES），不碰存檔、紀錄與圖片。
 * <pre>
 * check()  manifest -> 比對本機指紋、sync_state.json -> OFFICIAL / OUTDATED / MODIFIED / UNVERIFIED / CLIENT_OUTDATED
 * apply()  1. 找出不一致的檔案 -> 逐一 fetch_file
 *          2. 每個檔案：名稱在白名單內、大小 ≤ 512 KB、正規化指紋 == manifest 指紋（不符重試 1 次，仍不符就放棄）
 *          3. 全部放進 dataDir/.staging/（沒變的檔案從本機複製）
 *          4. DataLoader.load(.staging) 驗證三個檔案彼此一致；用新資料重新整理存檔，收集警告
 *          5. （需要時）先把目前 3 個檔案備份到 dataDir/backup/yyyyMMdd-HHmmss/
 *          6. 逐檔 Files.move(REPLACE_EXISTING, ATOMIC_MOVE)；不支援 ATOMIC_MOVE 時退回 REPLACE_EXISTING
 *          7. 寫入 sync_state.json
 * </pre>
 * 任何一步失敗都丟 DataException，本機檔案維持原樣（遊戲照常用舊資料）。所有方法都會阻塞，請在背景執行緒呼叫。
 */
public class DataSync {

    public static final String SYNC_STATE_FILE = "sync_state.json";
    public static final String STAGING_DIR = ".staging";
    public static final String BACKUP_DIR = "backup";
    public static final int MAX_FILE_BYTES = 512 * 1024;
    /** backup/ 底下只保留最近幾份（資料夾名稱就是時間，依名稱排序即為新舊順序）。 */
    public static final int KEEP_BACKUPS = 10;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** manifest 的內容：規則版本、整體版本、各檔指紋與大小。 */
    public record Manifest(int rulesVersion, String version, Map<String, String> hashes, Map<String, Long> sizes) {
    }

    /** check() 的結果。manifest 在 UNVERIFIED 時為 null；differing = 與 Server 不同的檔名。 */
    public record Check(DataSyncStatus status, Manifest manifest, List<String> differing, String message) {
    }

    /** apply() 成功的結果：新資料、整理後的存檔、警告（例如已解鎖的卡被刪除）、備份資料夾（沒有備份為 null）。 */
    public record Applied(GameData data, PlayerSave save, List<String> warnings, Path backupDir, List<String> updatedFiles) {
    }

    private final SocketClient client;
    private final Path dataDir;
    private final int clientRules;

    public DataSync(SocketClient client, Path dataDir) {
        this(client, dataDir, GameVersion.RULES_VERSION);
    }

    /** clientRules：本機程式的規則版本（測試可以傳別的值，模擬規則版本不同的程式）。 */
    public DataSync(SocketClient client, Path dataDir, int clientRules) {
        this.client = client;
        this.dataDir = dataDir;
        this.clientRules = clientRules;
    }

    public Path dataDir() {
        return dataDir;
    }

    public SocketClient client() {
        return client;
    }

    /** 本機程式的規則版本。 */
    public int clientRules() {
        return clientRules;
    }

    // ------------------------------------------------------------------
    // 檢查
    // ------------------------------------------------------------------
    public Check check() {
        Manifest m;
        try {
            m = manifest();
        } catch (IOException e) {
            return new Check(DataSyncStatus.UNVERIFIED, null, List.of(), e.getMessage());
        }
        if (m.rulesVersion() != clientRules) {
            return new Check(DataSyncStatus.CLIENT_OUTDATED, m, List.of(),
                    "伺服器的規則版本是 " + m.rulesVersion() + "，本機程式是 " + clientRules + "，請更新遊戲程式");
        }
        Map<String, String> local = localHashes();
        List<String> differing = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            if (!m.hashes().get(f).equals(local.get(f))) {
                differing.add(f);
            }
        }
        if (differing.isEmpty()) {
            writeSyncState(m);                      // 第一次確認是官方版本，也記下來（之後才分得出「舊」與「被改過」）
            return new Check(DataSyncStatus.OFFICIAL, m, differing, "");
        }
        Map<String, String> state = readSyncState();
        boolean untouched = state != null && DataFingerprint.FILES.stream().allMatch(f -> local.get(f) != null
                && local.get(f).equals(state.get(f)));
        return new Check(untouched ? DataSyncStatus.OUTDATED : DataSyncStatus.MODIFIED, m, differing, "");
    }

    public Manifest manifest() throws IOException {
        Map<String, Object> req = Protocol.request(Protocol.OP_MANIFEST);
        req.put("pv", (long) Protocol.PROTOCOL_VERSION);
        Map<String, Object> res = client.request(req);
        try {
            int rules = ((Number) res.get("rulesVersion")).intValue();
            String version = (String) res.get("version");
            Map<String, String> hashes = new LinkedHashMap<>();
            Map<String, Long> sizes = new LinkedHashMap<>();
            for (Object o : (List<?>) res.get("files")) {
                Map<?, ?> f = (Map<?, ?>) o;
                String name = (String) f.get("name");
                if (DataFingerprint.FILES.contains(name)) {
                    hashes.put(name, (String) f.get("hash"));
                    sizes.put(name, ((Number) f.get("size")).longValue());
                }
            }
            if (rules == clientRules && (hashes.size() != DataFingerprint.FILES.size() || version == null)) {
                throw new IOException("manifest 缺少檔案");
            }
            return new Manifest(rules, version, hashes, sizes);
        } catch (ClassCastException | NullPointerException e) {
            throw new IOException("manifest 格式錯誤");
        }
    }

    /** 本機 3 個檔案目前的正規化指紋（讀不到或不是合法 JSON 的檔案為 null）。 */
    public Map<String, String> localHashes() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : DataFingerprint.FILES) {
            try {
                out.put(f, DataFingerprint.ofText(Files.readString(dataDir.resolve(f), StandardCharsets.UTF_8)));
            } catch (IOException | DataException e) {
                out.put(f, null);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 下載與套用
    // ------------------------------------------------------------------
    /**
     * 下載不一致的檔案、驗證、（backup = true 時先備份）、取代本機檔案並寫入 sync_state.json。
     * currentSave：目前的存檔，用新資料重新整理（不寫檔，交給呼叫端決定）。
     */
    public Applied apply(Check check, PlayerSave currentSave, boolean backup) throws IOException {
        Manifest m = check.manifest();
        if (m == null || check.status() == DataSyncStatus.CLIENT_OUTDATED) {
            throw new DataException("目前的狀態不能同步資料：" + check.status());
        }
        Path staging = dataDir.resolve(STAGING_DIR);
        deleteTree(staging);
        Files.createDirectories(staging);
        try {
            List<String> updated = new ArrayList<>();
            for (String f : DataFingerprint.FILES) {
                Path target = safeTarget(staging, f);
                if (check.differing().contains(f)) {
                    Files.writeString(target, download(f, m.hashes().get(f)), StandardCharsets.UTF_8);
                    updated.add(f);
                } else {
                    Files.copy(dataDir.resolve(f), target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            GameData fresh = DataLoader.load(staging);                // 三個檔案彼此一致才採用
            if (!fresh.fingerprint().equals(m.version())) {
                throw new DataException("下載後的整體指紋與伺服器不同，放棄這次同步");
            }
            List<String> warnings = new ArrayList<>(fresh.loadWarnings());
            PlayerSave save = null;
            if (currentSave != null) {
                DataLoader.LoadedSave fixed = DataLoader.revalidate(fresh, currentSave);
                save = fixed.save();
                warnings.addAll(fixed.warnings());
            }
            Path backupDir = backup ? backupCurrent() : null;
            for (String f : updated) {
                move(staging.resolve(f), safeTarget(dataDir, f));
            }
            writeSyncState(m);
            return new Applied(fresh, save, warnings, backupDir, updated);
        } finally {
            deleteTree(staging);
        }
    }

    /** fetch_file 並驗證指紋；不符重試 1 次，仍不符丟 DataException。 */
    String download(String name, String expectedHash) throws IOException {
        if (!DataFingerprint.FILES.contains(name)) {
            throw new DataException("不在白名單內的檔案：" + name);
        }
        for (int attempt = 1; attempt <= 2; attempt++) {
            Map<String, Object> req = Protocol.request(Protocol.OP_FETCH_FILE);
            req.put("name", name);
            Map<String, Object> res = client.request(req);
            if (!(res.get("content") instanceof String content)) {
                throw new IOException("fetch_file 回應缺少 content");
            }
            if (content.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_BYTES) {
                throw new DataException(name + " 超過 " + MAX_FILE_BYTES / 1024 + " KB 上限");
            }
            String hash;
            try {
                hash = DataFingerprint.ofText(content);
            } catch (DataException e) {
                hash = "";
            }
            if (hash.equals(expectedHash)) {
                return content;
            }
        }
        throw new DataException(name + " 下載內容的指紋與伺服器公布的不符（已重試），放棄這次同步");
    }

    /** dir.resolve(name)，並確認正規化之後仍在 dir 底下（防止路徑穿越）。 */
    static Path safeTarget(Path dir, String name) {
        if (!DataFingerprint.FILES.contains(name)) {
            throw new DataException("不在白名單內的檔案：" + name);
        }
        Path base = dir.toAbsolutePath().normalize();
        Path target = base.resolve(name).normalize();
        if (!target.getParent().equals(base)) {
            throw new DataException("檔案路徑超出資料夾：" + name);
        }
        return target;
    }

    private Path backupCurrent() throws IOException {
        Path dir = dataDir.resolve(BACKUP_DIR).resolve(LocalDateTime.now().format(STAMP));
        int n = 1;
        while (Files.exists(dir)) {
            dir = dataDir.resolve(BACKUP_DIR).resolve(LocalDateTime.now().format(STAMP) + "-" + n++);
        }
        Files.createDirectories(dir);
        for (String f : DataFingerprint.FILES) {
            Path src = dataDir.resolve(f);
            if (Files.isRegularFile(src)) {
                Files.copy(src, dir.resolve(f));
            }
        }
        pruneBackups(dataDir.resolve(BACKUP_DIR), KEEP_BACKUPS);
        return dir;
    }

    /** 只保留最近 keep 份備份（名稱 yyyyMMdd-HHmmss[-n] 依時間與序號排序）；刪不掉的就留著，不影響同步。 */
    static void pruneBackups(Path backupRoot, int keep) {
        List<Path> dirs;
        try (Stream<Path> s = Files.list(backupRoot)) {
            dirs = s.filter(Files::isDirectory)
                    .sorted(java.util.Comparator.comparing((Path p) -> p.getFileName().toString(), DataSync::compareBackupNames).reversed())
                    .toList();
        } catch (IOException e) {
            return;
        }
        for (Path old : dirs.subList(Math.min(keep, dirs.size()), dirs.size())) {
            try {
                deleteTree(old);
            } catch (IOException e) {
                System.err.println("[資料同步] 無法刪除舊備份 " + old + "：" + e.getMessage());
            }
        }
    }

    /** 20261201-201255 < 20261201-201255-1 < 20261201-201255-2 < 20261201-201256。 */
    private static int compareBackupNames(String a, String b) {
        String[] x = a.split("-");
        String[] y = b.split("-");
        int c = (x[0] + "-" + (x.length > 1 ? x[1] : "")).compareTo(y[0] + "-" + (y.length > 1 ? y[1] : ""));
        if (c != 0) {
            return c;
        }
        int nx = x.length > 2 ? parse(x[2]) : 0;
        int ny = y.length > 2 ? parse(y[2]) : 0;
        return Integer.compare(nx, ny);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ------------------------------------------------------------------
    // sync_state.json
    // ------------------------------------------------------------------
    /** 上次從 Server 取得的官方版本的各檔指紋；沒有檔案或讀不到為 null。 */
    public Map<String, String> readSyncState() {
        return readSyncState(dataDir);
    }

    /** 不需要連線的版本（完整性檢查在離線時也要用）。 */
    public static Map<String, String> readSyncState(Path dataDir) {
        try {
            Object root = JsonFiles.read(dataDir.resolve(SYNC_STATE_FILE));
            if (!(root instanceof Map<?, ?> m) || !(m.get("files") instanceof Map<?, ?> files)) {
                return null;
            }
            Map<String, String> out = new LinkedHashMap<>();
            for (String f : DataFingerprint.FILES) {
                if (files.get(f) instanceof String h) {
                    out.put(f, h);
                }
            }
            return out;
        } catch (DataException e) {
            return null;
        }
    }

    /**
     * 「檢查遊戲資料」的修復：只下載有問題（不是「一致」）的檔案；覆蓋前一律先備份到 backup/時間/，
     * 之後沿用 apply 的流程（逐檔驗證指紋、整組驗證後才替換、寫入 sync_state）。
     */
    public Applied repair(DataIntegrity.Report report, PlayerSave currentSave) throws IOException {
        if (!report.repairable() || report.manifest() == null) {
            throw new DataException("目前無法修復：" + report.conclusion());
        }
        Check c = new Check(DataSyncStatus.MODIFIED, report.manifest(), report.problemFiles(), "");
        return apply(c, currentSave, true);
    }

    private void writeSyncState(Manifest m) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", m.version());
        root.put("files", new LinkedHashMap<String, Object>(m.hashes()));
        try {
            JsonFiles.write(dataDir.resolve(SYNC_STATE_FILE), root);
        } catch (DataException e) {
            System.err.println("[資料同步] 無法寫入 " + SYNC_STATE_FILE + "：" + e.getMessage());
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
