package battle;

/** 戰鬥訊息輸出的抽象。實作可以輸出到 Console，或轉送到 GUI 的戰鬥紀錄。 */
@FunctionalInterface
public interface BattleLogger {
    void log(String message);

    /** 回傳 false 表示訊息一律丟掉，戰鬥可以跳過組訊息字串（例如整個盤面的文字）。不影響戰鬥結果。 */
    default boolean enabled() {
        return true;
    }

    BattleLogger CONSOLE = System.out::println;

    /** 不需要戰鬥紀錄時使用（例如 Server 重播驗證）：不輸出，也讓戰鬥跳過組訊息字串。 */
    BattleLogger NONE = new BattleLogger() {
        @Override
        public void log(String message) {
        }

        @Override
        public boolean enabled() {
            return false;
        }
    };
}
