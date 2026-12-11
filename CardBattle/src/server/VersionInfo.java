package server;

import data.DataFingerprint;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 一個保留中的資料版本（gamedata_versions/r&lt;規則&gt;_&lt;指紋16碼&gt;/meta.json）。
 *
 * @param name         資料夾名稱（重播依 dataVersion 找版本的方式不變）
 * @param version      完整指紋
 * @param seq          流水號（v12 的 12）
 * @param createdAt    第一次成為線上版本的時間（yyyy-MM-ddTHH:mm:ss）
 * @param source       怎麼產生的
 * @param restoredFrom source = RESTORE 時，還原自哪個流水號（否則 0）
 * @param summary      和上一版的差異摘要
 * @param note         管理者的備註（可為空字串）
 * @param activations  每次成為線上版本的紀錄（舊到新）
 */
public record VersionInfo(String name, String version, int seq, String createdAt, VersionSource source, int restoredFrom,
                          List<String> summary, String note, List<Activation> activations) {

    /** 一次上線：時間、來源、還原自哪一版、全域遞增的序號 n（淘汰時依最大的 n 排序，同一秒內也分得出先後）。 */
    public record Activation(String at, VersionSource source, int restoredFrom, long n) {
    }

    public static final DateTimeFormatter STORED = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("MM/dd HH:mm");

    public VersionInfo {
        summary = List.copyOf(summary);
        activations = List.copyOf(activations);
        note = note == null ? "" : note;
    }

    /** v12 */
    public String label() {
        return "v" + seq;
    }

    /** 指紋前 8 碼（清單最後面用灰色小字顯示）。 */
    public String fp8() {
        return DataFingerprint.shortOf(version).substring(0, 8);
    }

    public Activation lastActivation() {
        return activations.isEmpty() ? null : activations.get(activations.size() - 1);
    }

    public long order() {
        Activation a = lastActivation();
        return a == null ? 0 : a.n();
    }

    /** 不是第一次上線（還原、重新載入回到這一版）。 */
    public boolean reactivated() {
        return activations.size() > 1;
    }

    /**
     * 清單 / 總覽顯示的一行，例如
     * 「v12　12/02 17:05　編輯器套用　修改卡牌 1 張：crushing_blow　（粉碎打擊上限 9 → 8）」；
     * 再次上線的版本：「v8（12/02 17:20 還原後再次上線）　12/01 10:00　編輯器套用　…」。指紋不在這裡（另外顯示）。
     */
    public String line() {
        StringBuilder sb = new StringBuilder(label());
        if (reactivated()) {
            Activation a = lastActivation();
            sb.append("（").append(shortTime(a.at())).append(" ").append(a.source().again()).append("）");
        }
        sb.append("　").append(shortTime(createdAt)).append("　").append(source.label(restoredFrom));
        if (!summary.isEmpty()) {
            sb.append("　").append(String.join("；", summary));
        }
        if (!note.isBlank()) {
            sb.append("　（").append(note).append("）");
        }
        return sb.toString();
    }

    /** 清單第一行：v8（12/02 17:20 還原後再次上線）　12/01 10:00　編輯器套用。 */
    public String head() {
        StringBuilder sb = new StringBuilder(label());
        if (reactivated()) {
            Activation a = lastActivation();
            sb.append("（").append(shortTime(a.at())).append(" ").append(a.source().again()).append("）");
        }
        return sb.append("　").append(shortTime(createdAt)).append("　").append(source.label(restoredFrom)).toString();
    }

    /** 清單第二行：差異摘要　（備註）。 */
    public String detail() {
        String d = String.join("；", summary);
        if (!note.isBlank()) {
            d += (d.isEmpty() ? "" : "　") + "（" + note + "）";
        }
        return d;
    }

    static String shortTime(String stored) {
        try {
            return LocalDateTime.parse(stored, STORED).format(SHORT);
        } catch (RuntimeException e) {
            return stored;
        }
    }
}
