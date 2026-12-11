package gui.scene;

/** 頂層場景：每次切換到這個場景時會呼叫 {@link #onShow()}，讓它依最新的存檔 / 資料重新整理畫面。 */
public interface Scene {
    void onShow();
}
