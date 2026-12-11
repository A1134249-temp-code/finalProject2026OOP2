package server;

import data.DataFingerprint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理介面編輯器的一次編輯工作（不依賴 Swing，ServerAdminCheck 直接測試）：同時保留三個檔案的編輯內容。
 * 切換檔案不會丟掉其他檔案的修改；驗證與套用一律以三個檔案一起處理，所以「在 cards.json 刪一張卡，
 * 同時在 levels.json 拿掉引用它的獎勵」這種跨檔案的修改可以一次通過。
 *
 * <ul>
 *   <li>baseVersion：載入時的線上版本（套用時用來偵測中途被別人改過）。</li>
 *   <li>originals：載入時的線上全文；drafts：目前的編輯內容。兩者不同的檔案就是「有修改」。</li>
 *   <li>validated：最近一次驗證通過時的三份內容；只有 drafts 和它完全相同時才能套用。</li>
 *   <li>acceptedDisk：用「在編輯器開啟磁碟版本」接手的檔案與當時的磁碟原文（見 {@link DataEditor#applyAll}）。</li>
 * </ul>
 * 不是執行緒安全的：管理介面只在 EDT 上操作，驗證 / 套用時先用 {@link #drafts()} 取得副本交給背景執行緒。
 */
public final class EditSession {

    private final DataEditor editor;
    private String baseVersion;
    private final Map<String, String> originals = new LinkedHashMap<>();
    private final Map<String, String> drafts = new LinkedHashMap<>();
    private final Map<String, String> acceptedDisk = new LinkedHashMap<>();
    private Map<String, String> validated;

    public EditSession(DataEditor editor) {
        this.editor = editor;
        reset();
    }

    /** 放棄所有修改，三個檔案都重新載入目前的線上版本。 */
    public void reset() {
        baseVersion = editor.currentVersion();
        originals.clear();
        drafts.clear();
        for (String f : DataFingerprint.FILES) {
            String t = editor.currentText(f);
            originals.put(f, t);
            drafts.put(f, t);
        }
        acceptedDisk.clear();
        validated = null;
    }

    public String baseVersion() {
        return baseVersion;
    }

    public String text(String file) {
        return drafts.get(require(file));
    }

    public void setText(String file, String text) {
        drafts.put(require(file), text);
    }

    /** 三份目前的編輯內容（副本）。 */
    public Map<String, String> drafts() {
        return new LinkedHashMap<>(drafts);
    }

    /** 和載入時（線上版本）不同的檔案，依固定順序。 */
    public List<String> dirtyFiles() {
        List<String> out = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            if (!drafts.get(f).equals(originals.get(f))) {
                out.add(f);
            }
        }
        return out;
    }

    public boolean isDirty() {
        return !dirtyFiles().isEmpty();
    }

    public boolean isDirty(String file) {
        return !drafts.get(require(file)).equals(originals.get(file));
    }

    /** 用「在編輯器開啟磁碟版本」接手的檔案。 */
    public List<String> diskFiles() {
        return new ArrayList<>(acceptedDisk.keySet());
    }

    // ------------------------------------------------------------------ 驗證 / 套用
    /** 以三份編輯內容一起驗證；通過時記下這份內容，之後沒有再修改才能套用。 */
    public DataEditor.Validation validate() {
        return recordValidation(drafts(), editor.validateAll(drafts()));
    }

    /** 背景執行緒驗證完之後，在 EDT 上記錄結果（texts = 送去驗證的那份副本）。 */
    public DataEditor.Validation recordValidation(Map<String, String> texts, DataEditor.Validation v) {
        validated = v.ok() ? new LinkedHashMap<>(texts) : null;
        return v;
    }

    /** 最近一次驗證通過，而且之後沒有再修改任何一個檔案。 */
    public boolean canApply() {
        return validated != null && validated.equals(drafts);
    }

    /** 套用驗證過的三份內容；成功後整個工作重設為新的線上版本。 */
    public DataEditor.ApplyResult apply() {
        return apply("");
    }

    /** note：寫進新版本 meta.json 的備註（可為空）。 */
    public DataEditor.ApplyResult apply(String note) {
        if (!canApply()) {
            return new DataEditor.ApplyResult(false, "請先按「驗證」，而且驗證之後沒有再修改", editor.currentVersion(), null);
        }
        DataEditor.ApplyResult r = editor.applyAll(drafts(), reason(), baseVersion, acceptedDiskCopy(), note);
        afterApply(r);
        return r;
    }

    /** 套用的說明文字，例如「編輯 cards.json、levels.json」。 */
    public String reason() {
        List<String> dirty = dirtyFiles();
        return "編輯 " + (dirty.isEmpty() ? "（沒有修改）" : String.join("、", dirty));
    }

    public Map<String, String> acceptedDiskCopy() {
        return new LinkedHashMap<>(acceptedDisk);
    }

    /** 套用完成（在 EDT 上呼叫）：成功就重設為新的線上版本。 */
    public void afterApply(DataEditor.ApplyResult r) {
        if (r.ok()) {
            reset();
        }
    }

    // ------------------------------------------------------------------ 重新載入成功之後
    /** {@link #rebase()} 的結果：kept = 仍保留修改（而且和新的線上版本不同）的檔案；updated = 換成新線上內容的檔案。 */
    public record Rebase(List<String> kept, List<String> updated, boolean baseUpdated) {
    }

    /**
     * 線上版本換了（重新載入成功）之後逐檔整理編輯內容：
     * <ul>
     *   <li>沒有修改 -> 換成新的線上內容（「在編輯器開啟磁碟版本」放進來、之後沒有再動過的內容也算沒有修改：
     *       它只是當時磁碟的鏡像；磁碟修好並重新載入後，就該換成新的線上內容）</li>
     *   <li>有修改，但和新的線上版本相同（正規化指紋）-> 視為已經上線，換成新的線上內容，不再算作修改</li>
     *   <li>有修改，而且和新的線上版本不同 -> 保留（以舊版本為基礎，套用會被拒絕）</li>
     * </ul>
     * 三個檔案都處理完後沒有任何修改，就把基準版本更新為新版本。
     */
    public Rebase rebase() {
        String newVersion = editor.currentVersion();
        List<String> kept = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            String online = editor.currentText(f);
            // 用「在編輯器開啟磁碟版本」放進來、之後沒有再動過的內容只是磁碟的鏡像，不是使用者的修改
            boolean mirrorOfDisk = acceptedDisk.containsKey(f) && drafts.get(f).equals(acceptedDisk.get(f));
            boolean dirty = !drafts.get(f).equals(originals.get(f)) && !mirrorOfDisk;
            if (!dirty || sameContent(drafts.get(f), online)) {
                if (!drafts.get(f).equals(online) || !originals.get(f).equals(online)) {
                    updated.add(f);
                }
                originals.put(f, online);
                drafts.put(f, online);
                acceptedDisk.remove(f);
            } else {
                kept.add(f);
            }
        }
        boolean baseUpdated = kept.isEmpty() && !newVersion.equals(baseVersion);
        if (kept.isEmpty()) {
            baseVersion = newVersion;
            acceptedDisk.clear();
        }
        if (!updated.isEmpty() || baseUpdated) {
            validated = null;                              // 內容或基準換了：要重新驗證
        }
        return new Rebase(kept, updated, baseUpdated);
    }

    private static boolean sameContent(String a, String b) {
        try {
            return DataFingerprint.ofText(a).equals(DataFingerprint.ofText(b));
        } catch (RuntimeException e) {
            return false;                                  // 編輯中的內容不是合法 JSON：一定算不同
        }
    }

    // ------------------------------------------------------------------ 磁碟與線上版本不同時
    /**
     * 「在編輯器開啟磁碟版本」：把磁碟上和線上版本不同的檔案原文放進編輯區（覆蓋這些檔案目前的編輯內容），
     * 並記下接手時的磁碟原文。磁碟上缺少的檔案沒有內容可以開啟，維持線上版本（套用時會重新寫出這個檔案）。
     * @return 開啟的檔案與狀態，例如「cards.json（格式錯誤）」
     */
    public List<String> openDiskVersions() {
        List<String> opened = new ArrayList<>();
        for (DataEditor.DiskDiff d : editor.diskDifferences()) {
            if (d.rawText() != null) {
                drafts.put(d.file(), d.rawText());
                acceptedDisk.put(d.file(), d.rawText());
                opened.add(d.file() + "（" + d.state() + "）");
            } else {
                acceptedDisk.put(d.file(), DataEditor.MISSING_ON_DISK);
                opened.add(d.file() + "（" + d.state() + "，以線上版本重新寫出）");
            }
        }
        validated = null;
        return opened;
    }

    private static String require(String file) {
        if (!DataFingerprint.FILES.contains(file)) {
            throw new IllegalArgumentException("只能編輯 " + String.join(" / ", DataFingerprint.FILES) + "：" + file);
        }
        return file;
    }
}
