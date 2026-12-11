package server;

import data.CharacterDef;
import data.DataException;
import data.DataFingerprint;
import data.DataLoader;
import data.GameData;
import data.Json;
import data.LevelDef;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Server 管理介面「遊戲資料 → 編輯」的模型層（不依賴 Swing，ServerAdminCheck 直接測試）。
 * 用「文字編輯器 + 驗證後才套用」的方式：不替每種資料做表單，新增欄位時畫面不必跟著改。
 *
 * <pre>
 * 驗證 validate()   不寫任何檔案：DataLoader.loadTexts（與正式載入同一套規則）-> 錯誤 / 警告 / 差異摘要
 * 套用 apply()      1. 三個檔案（被編輯的那個換成新內容）寫到 gamedata/.staging/
 *                   2. DataLoader.load(.staging) 完整驗證 -> 失敗就停在這裡（刪掉 .staging，線上版本不受影響）
 *                   3. 目前的 gamedata/ 本來就已保存在 gamedata_versions/，那份就是備份
 *                   4. 逐檔替換 gamedata/ -> reloadData() -> 送出 DATA_RELOAD 事件
 *                   替換途中失敗：用目前線上版本的全文把已替換的檔案寫回，不留下寫了一半的資料
 * 還原 restore()    讀出保留中的歷史版本，走同一個套用流程（會變成一個新的線上版本，Client 照常同步）
 * 引用 references() 列出引用某個 id 的所有地方（刪除前先清掉引用）
 * </pre>
 * 只能編輯三個白名單檔案；同一時間只允許一個套用（其餘直接拒絕）。這個功能只存在於管理介面，網路協定沒有對應的指令。
 *
 * 防止蓋掉別人的修改：管理者也可能直接改 gamedata/ 的檔案再按「重新載入資料」。套用前檢查兩件事，任何一項不同就拒絕：
 *  1. 磁碟上三個檔案 = 目前線上版本（沒有尚未上線的手動修改；否則那些修改會被覆蓋）。
 *     例外：已用「在編輯器開啟磁碟版本」接手的檔案，只要磁碟內容仍和接手時一模一樣就放行（編輯區已包含那些修改）。
 *  2. 目前線上版本 = 打開編輯器時的版本 baseVersion（中途有人重新載入過，編輯區的內容就是舊的）
 * 整個套用（檢查 -> 寫入 -> 替換 -> 重新載入）在 GameDataRepository.exclusive 裡執行，與 reload() 共用同一把鎖。
 * 管理介面用 {@link EditSession} 同時保留三個檔案的編輯內容，驗證與套用都以三個檔案一起處理（跨檔案的修改才能通過）。
 */
public final class DataEditor {

    public static final String STAGING_DIR = ".staging";

    /** 驗證結果。errors 為空 = 可以套用；diff 是差異摘要（每行一類）；data 是驗證通過時的新資料。 */
    public record Validation(List<String> errors, List<String> warnings, List<String> diff, GameData data) {
        public boolean ok() {
            return errors.isEmpty();
        }
    }

    /**
     * 套用結果。ok = 已成為新的線上版本；version = 套用後的線上版本；
     * conflict = 因為資料在開始編輯後已被修改而拒絕（請重新載入編輯區）。
     */
    public record ApplyResult(boolean ok, String message, String version, Validation validation, boolean conflict) {
        public ApplyResult(boolean ok, String message, String version, Validation validation) {
            this(ok, message, version, validation, false);
        }
    }

    /** 所有「資料在開始編輯後被別人改過」的拒絕訊息都以這句開頭。 */
    public static final String CONFLICT_MESSAGE = "無法套用：資料在你開始編輯後已被修改";

    /** 磁碟上和線上版本不同的檔案。state：已修改 / 格式錯誤 / 缺少 / 無法讀取。rawText 是磁碟上的原文（缺少或讀不到為 null）。 */
    public record DiskDiff(String file, String state, String rawText) {
    }

    /** acceptedDisk 中代表「接手時磁碟上沒有這個檔案」的值。 */
    public static final String MISSING_ON_DISK = "\u0000missing";

    private final GameServer server;
    private final AtomicBoolean applying = new AtomicBoolean();

    /** 測試用掛勾：每個檔案替換之前呼叫（丟 IOException = 模擬替換到一半失敗）。 */
    public interface ReplaceHook {
        void beforeReplace(String file) throws IOException;
    }

    private final ReplaceHook hook;

    public DataEditor(GameServer server) {
        this(server, f -> { });
    }

    public DataEditor(GameServer server, ReplaceHook hook) {
        this.server = server;
        this.hook = hook;
    }

    private GameDataRepository repo() {
        return server.repository();
    }

    /** 目前的線上版本。 */
    public String currentVersion() {
        return repo().current().version();
    }

    /** 目前的線上版本（前 16 碼）。 */
    public String currentShortVersion() {
        return repo().describe(repo().current().version());
    }

    /** 目前線上版本的全文。 */
    public String currentText(String file) {
        requireFile(file);
        return repo().current().fileTexts().get(file);
    }

    public boolean isApplying() {
        return applying.get();
    }

    // ------------------------------------------------------------------ 驗證
    public Validation validate(String file, String newText) {
        requireFile(file);
        return validateAll(replaced(file, newText));
    }

    public Validation validateAll(Map<String, String> texts) {
        List<String> errors = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            String t = texts.get(f);
            if (t == null) {
                errors.add("缺少 " + f);
            } else if (t.getBytes(StandardCharsets.UTF_8).length > GameDataRepository.MAX_FILE_BYTES) {
                errors.add(f + " 超過 " + GameDataRepository.MAX_FILE_BYTES / 1024 + " KB 上限");
            }
        }
        if (!errors.isEmpty()) {
            return new Validation(errors, List.of(), List.of(), null);
        }
        GameData data;
        try {
            data = DataLoader.loadTexts(texts);
        } catch (DataException e) {
            return new Validation(List.of(e.getMessage()), List.of(), diffSafely(texts), null);
        }
        return new Validation(List.of(), data.loadWarnings(), diffSafely(texts), data);
    }

    private Map<String, String> replaced(String file, String newText) {
        Map<String, String> texts = new LinkedHashMap<>();
        for (String f : DataFingerprint.FILES) {
            texts.put(f, f.equals(file) ? newText : repo().current().fileTexts().get(f));
        }
        return texts;
    }

    // ------------------------------------------------------------------ 套用
    /** 以目前的線上版本為基準套用（程式呼叫用；管理介面請傳打開編輯器時的版本）。 */
    public ApplyResult apply(String file, String newText) {
        return apply(file, newText, repo().current().version());
    }

    /** baseVersion = 打開編輯器（載入編輯區）時的線上版本。 */
    public ApplyResult apply(String file, String newText, String baseVersion) {
        requireFile(file);
        return repo().exclusive(() -> applyAll(replaced(file, newText), "編輯 " + file, baseVersion));
    }

    public ApplyResult restore(String versionName) {
        return restore(versionName, repo().current().version());
    }

    /** 以保留中的歷史版本取代目前的線上版本（還原也會產生一個新的線上版本）。baseVersion = 畫面上顯示的線上版本。 */
    public ApplyResult restore(String versionName, String baseVersion) {
        Map<String, String> texts;
        try {
            texts = repo().versionTexts(versionName);
        } catch (DataException e) {
            return new ApplyResult(false, e.getMessage(), repo().current().version(), null);
        }
        int seq = repo().versions().stream().filter(v -> v.name().equals(versionName)).mapToInt(VersionInfo::seq).findFirst().orElse(0);
        String label = seq > 0 ? "v" + seq : versionName;
        return repo().exclusive(() -> applyLocked(texts, "還原 " + label, baseVersion, Map.of(),
                new Origin(VersionSource.RESTORE, "", seq)));
    }

    /** 這次套用在版本資訊中的來源與備註。 */
    private record Origin(VersionSource source, String note, int restoredFrom) {
    }

    public ApplyResult applyAll(Map<String, String> texts, String reason) {
        return applyAll(texts, reason, repo().current().version());
    }

    /** 若線上版本不是 baseVersion、或磁碟上有尚未上線的修改，拒絕套用（conflict = true）。 */
    public ApplyResult applyAll(Map<String, String> texts, String reason, String baseVersion) {
        return applyAll(texts, reason, baseVersion, Map.of());
    }

    /**
     * acceptedDisk：已用「在編輯器開啟磁碟版本」接手的檔案 -> 接手時磁碟上的原文（或 {@link #MISSING_ON_DISK}）。
     * 這些檔案只要磁碟內容沒有再變，就不算衝突（編輯區的內容已經包含磁碟上的修改，套用會覆蓋它）。
     */
    public ApplyResult applyAll(Map<String, String> texts, String reason, String baseVersion, Map<String, String> acceptedDisk) {
        return applyAll(texts, reason, baseVersion, acceptedDisk, "");
    }

    /** note：套用時管理者輸入的備註（可為空），寫進新版本的 meta.json。 */
    public ApplyResult applyAll(Map<String, String> texts, String reason, String baseVersion, Map<String, String> acceptedDisk,
                                String note) {
        return repo().exclusive(() -> applyLocked(texts, reason, baseVersion, acceptedDisk,
                new Origin(VersionSource.EDITOR, note, 0)));
    }

    /** 已取得資料倉儲的鎖。 */
    private ApplyResult applyLocked(Map<String, String> texts, String reason, String baseVersion, Map<String, String> acceptedDisk,
                                    Origin origin) {
        GameDataRepository.Snapshot now = repo().current();
        if (baseVersion != null && !baseVersion.equals(now.version())) {
            return new ApplyResult(false, CONFLICT_MESSAGE + "。線上版本已從 " + repo().labelOf(baseVersion)
                    + " 更新為 " + repo().labelOf(now.version()) + "（有人重新載入或套用過）。編輯區的內容是以舊版本為基礎，"
                    + "請先複製保存需要的部分，按「放棄修改」載入新版本後再改。", now.version(), null, true);
        }
        List<String> changedOnDisk = new ArrayList<>();
        for (DiskDiff d : diskDifferences()) {
            String accepted = acceptedDisk.get(d.file());
            String actual = d.rawText() == null ? MISSING_ON_DISK : d.rawText();
            if (accepted == null || !accepted.equals(actual)) {
                changedOnDisk.add(d.file() + "（" + d.state() + "）");
            }
        }
        for (Map.Entry<String, String> e : acceptedDisk.entrySet()) {          // 接手之後磁碟又被改回線上版本或改成別的內容
            String raw = readRaw(e.getKey());
            String actual = raw == null ? MISSING_ON_DISK : raw;
            if (!e.getValue().equals(actual) && changedOnDisk.stream().noneMatch(c -> c.startsWith(e.getKey()))) {
                changedOnDisk.add(e.getKey() + "（開啟磁碟版本之後又被修改）");
            }
        }
        if (!changedOnDisk.isEmpty()) {
            return new ApplyResult(false, CONFLICT_MESSAGE + "。磁碟上的 " + String.join("、", changedOnDisk)
                    + " 和線上版本不同（有人直接改了檔案，還沒上線），套用會蓋掉這些修改。\n"
                    + "請先按「重新載入資料」讓磁碟上的修改上線；若重新載入失敗，可以選「在編輯器開啟磁碟版本」"
                    + "把它併進編輯區一起套用，或選「以線上版本覆寫磁碟」放棄磁碟上的修改。", now.version(), null, true);
        }
        if (!applying.compareAndSet(false, true)) {
            return new ApplyResult(false, "正在套用其他修改，請稍候", repo().current().version(), null);
        }
        try {
            Validation v = validateAll(texts);
            if (!v.ok()) {
                return new ApplyResult(false, "驗證失敗，未套用：" + v.errors().get(0), repo().current().version(), v);
            }
            GameDataRepository.Snapshot before = repo().current();
            Path gamedata = repo().dataDir();
            Map<String, String> diskBefore = new LinkedHashMap<>();             // 替換失敗時還原成磁碟上原本的內容
            for (String f : DataFingerprint.FILES) {
                diskBefore.put(f, readRaw(f));
            }
            Path staging = gamedata.resolve(STAGING_DIR);
            try {
                // 1. 寫到 .staging
                deleteTree(staging);
                Files.createDirectories(staging);
                for (String f : DataFingerprint.FILES) {
                    Files.writeString(staging.resolve(f), texts.get(f), StandardCharsets.UTF_8);
                }
                // 2. 從磁碟再完整載入一次（確認寫出去的檔案本身沒問題）
                try {
                    DataLoader.load(staging);
                } catch (DataException e) {
                    return new ApplyResult(false, "驗證失敗，未套用：" + e.getMessage(), before.version(), v);
                }
                // 3. 目前的版本已在 gamedata_versions/（每次成功載入都會保存），不需另外備份
                // 4. 逐檔替換；途中失敗就把已替換的檔案寫回舊內容
                List<String> replacedFiles = new ArrayList<>();
                try {
                    for (String f : DataFingerprint.FILES) {
                        hook.beforeReplace(f);
                        move(staging.resolve(f), gamedata.resolve(f));
                        replacedFiles.add(f);
                    }
                } catch (IOException e) {
                    rollback(gamedata, diskBefore, replacedFiles);
                    return new ApplyResult(false, "替換檔案失敗，已還原：" + e.getMessage(), before.version(), v);
                }
            } catch (IOException e) {
                return new ApplyResult(false, "寫入暫存檔失敗，未套用：" + e.getMessage(), before.version(), v);
            } finally {
                deleteQuietly(staging);
            }
            GameDataRepository.ReloadResult r = server.reloadData(origin.source(), origin.note(), origin.restoredFrom());
            if (!r.ok()) {
                // 理論上不會發生（剛剛才驗證過）；保險起見寫回舊內容並重新載入
                rollback(gamedata, diskBefore, DataFingerprint.FILES);
                server.reloadData();
                return new ApplyResult(false, "重新載入失敗，已還原：" + r.message(), repo().current().version(), v);
            }
            return new ApplyResult(true, reason + "：" + (r.changed() ? "已成為線上版本 " + repo().describe(repo().current().version())
                    : "內容和線上版本相同，沒有變更"), repo().current().version(), v);
        } finally {
            applying.set(false);
        }
    }

    private static void rollback(Path gamedata, Map<String, String> diskBefore, List<String> files) {
        for (String f : files) {
            try {
                if (diskBefore.get(f) == null) {
                    Files.deleteIfExists(gamedata.resolve(f));
                } else {
                    Files.writeString(gamedata.resolve(f), diskBefore.get(f), StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                System.err.println("[Server] 還原 " + f + " 失敗：" + e.getMessage());
            }
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static void deleteQuietly(Path dir) {
        try {
            deleteTree(dir);
        } catch (IOException e) {
            System.err.println("[Server] 無法刪除暫存資料夾 " + dir + "：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 磁碟與線上版本不同時
    /** 磁碟上 gamedata/ 的原文（缺少或讀不到為 null）。 */
    public String readRaw(String file) {
        requireFile(file);
        try {
            return Files.readString(repo().dataDir().resolve(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** 列出磁碟上和目前線上版本不同的檔案（重新載入失敗時顯示給管理者）。 */
    public List<DiskDiff> diskDifferences() {
        GameDataRepository.Snapshot now = repo().current();
        List<DiskDiff> out = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            Path p = repo().dataDir().resolve(f);
            if (!Files.exists(p)) {
                out.add(new DiskDiff(f, "缺少", null));
                continue;
            }
            String raw = readRaw(f);
            if (raw == null) {
                out.add(new DiskDiff(f, "無法讀取", null));
                continue;
            }
            String hash;
            try {
                hash = DataFingerprint.ofText(raw);
            } catch (DataException e) {
                out.add(new DiskDiff(f, "格式錯誤", raw));
                continue;
            }
            if (!hash.equals(now.fileHashes().get(f))) {
                out.add(new DiskDiff(f, "已修改", raw));
            }
        }
        return out;
    }

    /**
     * 以線上版本覆寫磁碟（放棄磁碟上尚未上線的修改）：只寫和線上版本不同的檔案，先寫暫存檔再取代。
     * 和套用 / 重新載入共用同一把鎖。回傳被覆寫的檔名。
     */
    public ApplyResult overwriteDiskWithOnline() {
        return repo().exclusive(() -> {
            GameDataRepository.Snapshot now = repo().current();
            List<String> written = new ArrayList<>();
            for (DiskDiff d : diskDifferences()) {
                Path target = repo().dataDir().resolve(d.file());
                Path tmp = repo().dataDir().resolve(d.file() + ".tmp");
                try {
                    Files.writeString(tmp, now.fileTexts().get(d.file()), StandardCharsets.UTF_8);
                    move(tmp, target);
                    written.add(d.file());
                } catch (IOException e) {
                    try {
                        Files.deleteIfExists(tmp);
                    } catch (IOException ignored) {
                        // 暫存檔刪不掉不影響結果
                    }
                    return new ApplyResult(false, "覆寫 " + d.file() + " 失敗：" + e.getMessage()
                            + (written.isEmpty() ? "" : "（已覆寫：" + String.join("、", written) + "）"), now.version(), null);
                }
            }
            String msg = written.isEmpty() ? "磁碟上的檔案已和線上版本相同，不需要覆寫"
                    : "已以線上版本 " + repo().describe(now.version()) + " 覆寫磁碟上的 " + String.join("、", written) + "（磁碟上的修改已放棄）";
            if (!written.isEmpty()) {
                server.emit(ServerEvent.Kind.DATA_RELOAD, "-", msg);
            }
            return new ApplyResult(true, msg, now.version(), null);
        });
    }

    // ------------------------------------------------------------------ 檢查引用
    /** 列出目前線上版本中引用 id 的所有地方（卡牌、角色、關卡的 id 都可以查）。 */
    public List<String> references(String id) {
        GameData d = repo().current().data();
        List<String> out = new ArrayList<>();
        if (id == null || id.isBlank()) {
            return out;
        }
        String key = id.trim();
        for (CharacterDef c : d.enemyCharacters()) {
            long n = c.deckCardIds().stream().filter(key::equals).count();
            if (n > 0) {
                out.add("characters.json：敵方角色 " + c.id() + "（" + c.name() + "）的牌組 ×" + n);
            }
        }
        long inDefault = d.defaultDeck().stream().filter(key::equals).count();
        if (inDefault > 0) {
            out.add("characters.json：defaultDeck ×" + inDefault);
        }
        if (d.starterCardIds().contains(key)) {
            out.add("characters.json：starterCards");
        }
        for (LevelDef l : d.levels()) {
            String at = "levels.json：關卡 " + l.id() + "（" + l.name() + "）";
            if (l.rewardCardIds().contains(key)) {
                out.add(at + "的 rewardCardIds");
            }
            if (l.rewardCharacterIds().contains(key)) {
                out.add(at + "的 rewardCharacterIds");
            }
            for (int w = 0; w < l.waves().size(); w++) {
                for (LevelDef.EnemyEntry e : l.waves().get(w)) {
                    if (e.characterId().equals(key)) {
                        out.add(at + "的第 " + (w + 1) + " 波敵人「" + e.name() + "」");
                    }
                }
            }
            for (List<String> group : l.prerequisiteGroups()) {
                if (group.contains(key)) {
                    out.add(at + "的前置條件");
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 範本
    /** 在游標位置插入的空白範本（一筆卡牌 / 我方角色 / 關卡）。 */
    public static String template(String file) {
        return switch (requireFile(file)) {
            case "cards.json" -> """
                    {
                      "id": "new_card",
                      "name": "新卡牌",
                      "cost": 1,
                      "iconPath": "cards/new_card.png",
                      "effects": [],
                      "dice": [
                        { "type": "SLASH", "min": 2, "max": 5 }
                      ]
                    },
                    """;
            case "characters.json" -> """
                    {
                      "id": "new_character",
                      "name": "新角色",
                      "iconPath": "characters/new_character.png",
                      "hp": 30, "speedMin": 2, "speedMax": 6, "diceCount": 2,
                      "slashRes": 1.0, "pierceRes": 1.0, "bluntRes": 1.0,
                      "maxCost": 5, "startCost": 3, "costRegen": 2
                    },
                    """;
            default -> """
                    {
                      "id": "new_level",
                      "name": "新關卡",
                      "prerequisites": [],
                      "enemies": [
                        { "characterId": "puppet", "name": "木偶A" }
                      ],
                      "rewardCardIds": [],
                      "rewardCharacterIds": []
                    },
                    """;
        };
    }

    // ------------------------------------------------------------------ 差異摘要
    private List<String> diffSafely(Map<String, String> texts) {
        try {
            return diff(repo().current().fileTexts(), texts);
        } catch (RuntimeException e) {
            return List.of("（新內容不是合法 JSON，無法比較差異）");
        }
    }

    /** 新增 / 刪除 / 修改了哪些 id（以正規化 JSON 比較每一筆）。 */
    static List<String> diff(Map<String, String> before, Map<String, String> after) {
        List<String> out = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            if (DataFingerprint.ofText(before.get(f)).equals(DataFingerprint.ofText(after.get(f)))) {
                continue;
            }
            Object a = Json.parse(before.get(f));
            Object b = Json.parse(after.get(f));
            switch (f) {
                case "cards.json" -> diffArray(out, a, b, "cards", "卡牌", "張");
                case "characters.json" -> {
                    diffArray(out, a, b, "players", "我方角色", "名");
                    diffArray(out, a, b, "enemies", "敵方角色", "名");
                    diffField(out, a, b, "defaultDeck");
                    diffField(out, a, b, "starterCards");
                }
                default -> diffArray(out, a, b, "levels", "關卡", "個");
            }
        }
        if (out.isEmpty()) {
            out.add("沒有任何變更（只差在格式、換行或空白）");
        }
        return out;
    }

    private static void diffArray(List<String> out, Object a, Object b, String key, String label, String unit) {
        Map<String, String> before = byId(a, key);
        Map<String, String> after = byId(b, key);
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        after.forEach((id, h) -> {
            if (!before.containsKey(id)) {
                added.add(id);
            } else if (!before.get(id).equals(h)) {
                changed.add(id);
            }
        });
        before.keySet().forEach(id -> {
            if (!after.containsKey(id)) {
                removed.add(id);
            }
        });
        if (!added.isEmpty()) {
            out.add("新增" + label + " " + added.size() + " " + unit + "：" + String.join("、", added));
        }
        if (!removed.isEmpty()) {
            out.add("刪除" + label + " " + removed.size() + " " + unit + "：" + String.join("、", removed));
        }
        if (!changed.isEmpty()) {
            out.add("修改" + label + " " + changed.size() + " " + unit + "：" + String.join("、", changed));
        }
    }

    private static void diffField(List<String> out, Object a, Object b, String key) {
        Object x = a instanceof Map<?, ?> m ? m.get(key) : null;
        Object y = b instanceof Map<?, ?> m ? m.get(key) : null;
        String hx = x == null ? "" : DataFingerprint.ofParsed(x);
        String hy = y == null ? "" : DataFingerprint.ofParsed(y);
        if (!hx.equals(hy)) {
            out.add("修改 " + key);
        }
    }

    /** id -> 該筆的正規化指紋（保留檔案中的順序）。 */
    private static Map<String, String> byId(Object root, String key) {
        Map<String, String> out = new LinkedHashMap<>();
        if (root instanceof Map<?, ?> m && m.get(key) instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> item && item.get("id") instanceof String id) {
                    out.put(id, DataFingerprint.ofParsed(item));
                }
            }
        }
        return out;
    }

    private static String requireFile(String file) {
        if (!DataFingerprint.FILES.contains(file)) {
            throw new IllegalArgumentException("只能編輯 " + String.join(" / ", DataFingerprint.FILES) + "：" + file);
        }
        return file;
    }
}
