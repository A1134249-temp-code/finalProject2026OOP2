package data;

/** 規則版本。熱更新只同步資料、不同步程式碼，規則不同時 Client 與 Server 互相拒絕，並提示更新程式。 */
public final class GameVersion {

    /** 戰鬥規則或資料格式只要有任何不相容的變更就 +1。 */
    public static final int RULES_VERSION = 1;

    private GameVersion() {
    }
}
