package server;

/** 資料版本是怎麼成為線上版本的（寫進 gamedata_versions/…/meta.json 的 source）。 */
public enum VersionSource {
    STARTUP("啟動載入", "啟動後再次上線"),
    RELOAD("重新載入（磁碟）", "重新載入後再次上線"),
    EDITOR("編輯器套用", "套用後再次上線"),
    RESTORE("還原", "還原後再次上線"),
    UNKNOWN("未知", "再次上線");

    private final String label;
    private final String again;

    VersionSource(String label, String again) {
        this.label = label;
        this.again = again;
    }

    /** 例如「編輯器套用」「還原自 v8」。 */
    public String label(int restoredFrom) {
        return this == RESTORE && restoredFrom > 0 ? "還原自 v" + restoredFrom : label;
    }

    /** 已存在的版本再次成為線上版本時的說明，例如「還原後再次上線」。 */
    public String again() {
        return again;
    }

    public static VersionSource parse(String s) {
        try {
            return valueOf(s);
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }
}
