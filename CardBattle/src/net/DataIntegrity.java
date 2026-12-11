package net;

import data.DataException;
import data.DataFingerprint;
import data.DataLoader;
import data.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client 手動完整性驗證（主畫面「檢查遊戲資料」，以及啟動時遊戲資料載入失敗的診斷）。依序：
 * <pre>
 * 1. 三個檔案能不能讀、是不是合法 JSON                      （離線也做）
 * 2. DataLoader 載入，確認三個檔案之間的引用一致              （離線也做）
 * 3. 和 sync_state.json 比對：上次同步之後有沒有被改過         （離線也做）
 * 4. 和伺服器的 manifest 比對                                （只有連線時）
 * </pre>
 * 每個檔案一個狀態（一致 / 已修改 / 版本較舊 / 內容不正確 / 損毀 / 缺少 / 未確認），再加一句整體結論。不修改任何檔案。
 *
 * 檔案之間的引用錯誤不一定是「報錯的那個檔案」的問題：在 cards.json 刪掉一張卡，報錯的是引用它的 characters.json。
 * 所以每個檔案的狀態先以指紋判斷（和官方版本 / 上次同步的版本相同就是「一致」），引用錯誤寫在下方的結論裡；
 * 只有報錯的檔案本身也被改過（或無從比對）時，才把它標成「內容不正確」。「損毀」只用在讀不了、不是合法 JSON 的檔案。
 */
public final class DataIntegrity {

    private DataIntegrity() {
    }

    public enum FileState {
        CONSISTENT("一致"),
        MODIFIED("已修改"),
        OUTDATED("版本較舊"),
        /** 是合法 JSON，但 DataLoader 指出這個檔案的內容有錯，而且它和官方 / 上次同步的版本不同。 */
        INVALID("內容不正確"),
        /** 讀不了，或不是合法 JSON。 */
        CORRUPT("損毀"),
        MISSING("缺少"),
        /** 離線、又沒有 sync_state.json：檔案本身沒問題，但無法判斷是不是官方版本。 */
        UNCONFIRMED("未確認");

        private final String label;

        FileState(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record FileResult(String name, FileState state, String detail) {
    }

    /**
     * @param online      有沒有成功拿到伺服器的 manifest
     * @param manifest    伺服器的 manifest（離線為 null）
     * @param crossError  步驟 2 的錯誤（沒有歸到單一檔案時才放這裡；沒有錯誤為 null）
     * @param conclusion  整體結論（畫面最下方）
     * @param canUpload   以這份資料打的成績會不會被上傳
     * @param repairable  「修復」按鈕能不能按：連線中、規則版本相同、而且有不一致的檔案
     */
    public record Report(List<FileResult> files, boolean online, DataSync.Manifest manifest, String crossError,
                         String conclusion, boolean canUpload, boolean repairable) {

        /** 不是「一致」的檔名（修復時要下載的檔案）。 */
        public List<String> problemFiles() {
            return files.stream().filter(f -> f.state() != FileState.CONSISTENT).map(FileResult::name).toList();
        }

        public FileResult file(String name) {
            return files.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
        }

        public boolean allConsistent() {
            return crossError == null && files.stream().allMatch(f -> f.state() == FileState.CONSISTENT);
        }
    }

    /** sync 為 null 或連不上 = 只做離線的 1~3 步。會阻塞（連線時有一次網路請求），請在背景執行緒呼叫。 */
    public static Report check(Path dataDir, DataSync sync) {
        Map<String, String> hashes = new LinkedHashMap<>();
        Map<String, FileResult> results = new LinkedHashMap<>();
        // 1. 讀檔 + JSON 格式
        for (String f : DataFingerprint.FILES) {
            Path p = dataDir.resolve(f);
            if (!Files.isRegularFile(p)) {
                results.put(f, new FileResult(f, FileState.MISSING, "檔案不存在"));
                continue;
            }
            try {
                String text = Files.readString(p, StandardCharsets.UTF_8);
                hashes.put(f, DataFingerprint.ofParsed(Json.parse(text)));
            } catch (IOException e) {
                results.put(f, new FileResult(f, FileState.CORRUPT, "無法讀取：" + e.getMessage()));
            } catch (DataException | IllegalArgumentException e) {
                results.put(f, new FileResult(f, FileState.CORRUPT, "JSON 格式錯誤：" + e.getMessage()));
            }
        }
        // 2. 三個檔案之間的引用（只有三個都讀得到時才有意義）。先記下來，等比對完指紋再決定要不要算在某個檔案頭上
        String crossError = null;
        String blamed = null;
        if (hashes.size() == DataFingerprint.FILES.size()) {
            try {
                DataLoader.load(dataDir);
            } catch (DataException e) {
                crossError = e.getMessage() == null ? "資料載入失敗" : e.getMessage();
                String msg = crossError;
                blamed = DataFingerprint.FILES.stream().filter(msg::startsWith).findFirst().orElse(null);
            }
        }
        // 3. sync_state.json
        Map<String, String> state = DataSync.readSyncState(dataDir);
        // 4. manifest
        DataSync.Manifest manifest = null;
        boolean rulesMatch = false;
        if (sync != null) {
            try {
                manifest = sync.manifest();
                rulesMatch = manifest.rulesVersion() == sync.clientRules();
            } catch (IOException e) {
                manifest = null;
            }
        }
        boolean online = manifest != null;
        for (String f : DataFingerprint.FILES) {
            if (results.containsKey(f)) {
                continue;
            }
            String h = hashes.get(f);
            String synced = state == null ? null : state.get(f);
            FileResult r;
            if (online && rulesMatch) {
                if (h.equals(manifest.hashes().get(f))) {
                    r = new FileResult(f, FileState.CONSISTENT, "和官方版本相同");
                } else if (h.equals(synced)) {
                    r = new FileResult(f, FileState.OUTDATED, "沒被改過，但伺服器有新版");
                } else {
                    r = new FileResult(f, FileState.MODIFIED, synced == null ? "和官方版本不同（沒有同步紀錄）" : "和上次同步的版本不同");
                }
            } else if (synced == null) {
                r = new FileResult(f, FileState.UNCONFIRMED, "沒有同步紀錄，無法確認是不是官方版本");
            } else if (h.equals(synced)) {
                r = new FileResult(f, FileState.CONSISTENT, "和上次同步的官方版本相同");
            } else {
                r = new FileResult(f, FileState.MODIFIED, "和上次同步的版本不同");
            }
            // 報錯的檔案：自己和比對對象一致 -> 維持「一致」（問題出在別的檔案）；被改過或無從比對 -> 「內容不正確」
            if (f.equals(blamed) && r.state() != FileState.CONSISTENT && r.state() != FileState.OUTDATED) {
                r = new FileResult(f, FileState.INVALID, crossError);
            }
            results.put(f, r);
        }
        List<FileResult> files = new ArrayList<>(results.values());
        files.sort((a, b) -> DataFingerprint.FILES.indexOf(a.name()) - DataFingerprint.FILES.indexOf(b.name()));
        return summarize(files, online, rulesMatch, manifest, crossError);
    }

    private static Report summarize(List<FileResult> files, boolean online, boolean rulesMatch, DataSync.Manifest manifest,
                                    String crossError) {
        boolean broken = files.stream().anyMatch(f -> f.state() == FileState.CORRUPT || f.state() == FileState.MISSING);
        boolean modified = files.stream().anyMatch(f -> f.state() == FileState.MODIFIED || f.state() == FileState.INVALID)
                || crossError != null;
        boolean outdated = files.stream().anyMatch(f -> f.state() == FileState.OUTDATED);
        boolean unconfirmed = files.stream().anyMatch(f -> f.state() == FileState.UNCONFIRMED);
        boolean anyProblem = broken || modified || outdated || unconfirmed;
        boolean repairable = online && rulesMatch && anyProblem;
        String conclusion;
        boolean canUpload;
        if (online && !rulesMatch) {
            conclusion = "伺服器的規則版本和本機程式不同，請更新遊戲程式；成績不會上傳";
            canUpload = false;
        } else if (broken) {
            conclusion = "本機資料損毀或缺少檔案，" + (online ? "請按「修復」下載官方資料" : "連上伺服器後可以修復");
            canUpload = false;
        } else if (modified) {
            conclusion = (crossError != null ? "資料無法載入：" + crossError + "。" : "")
                    + "本機資料非官方版本，成績不會上傳" + (online ? "；按「修復」可改回官方版本" : "");
            canUpload = false;
        } else if (outdated) {
            conclusion = "本機資料沒被修改，但伺服器有新版本；按「修復」可立即更新（成績仍可上傳）";
            canUpload = true;
        } else if (unconfirmed) {
            conclusion = "離線且沒有同步紀錄，無法確認是不是官方版本；連上伺服器後再檢查一次";
            canUpload = true;
        } else if (online) {
            conclusion = "全部一致，可上傳成績";
            canUpload = true;
        } else {
            conclusion = "和上次同步的官方版本一致（離線中，尚未和伺服器確認）";
            canUpload = true;
        }
        return new Report(List.copyOf(files), online, manifest, crossError, conclusion, canUpload, repairable);
    }
}
