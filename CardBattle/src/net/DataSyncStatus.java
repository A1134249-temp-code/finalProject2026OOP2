package net;

/**
 * Client 本機遊戲資料（cards / characters / levels）與 Server 官方資料的關係。
 */
public enum DataSyncStatus {
    /** 本機各檔指紋 = Server 指紋。 */
    OFFICIAL("資料：官方版本"),
    /** 本機 ≠ Server，但本機 = sync_state.json（沒被改過，只是舊）：靜默自動更新。 */
    OUTDATED("資料：更新中…"),
    /** 本機 ≠ Server，且本機 ≠ sync_state.json（或沒有 sync_state.json）：讓玩家選擇；保留時成績不上傳。 */
    MODIFIED("資料：本機修改（不上榜）"),
    /** 連不上 Server：照常用本機資料遊玩。 */
    UNVERIFIED("資料：離線（未確認）"),
    /** Server 的規則版本與本機程式不同：不下載任何資料，成績記為 LOCAL_ONLY。 */
    CLIENT_OUTDATED("資料：遊戲程式需要更新");

    private final String label;

    DataSyncStatus(String label) {
        this.label = label;
    }

    /** 主畫面顯示的文字。 */
    public String label() {
        return label;
    }
}
