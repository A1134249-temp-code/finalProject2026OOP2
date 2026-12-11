package battle;

/** 戰鬥訊息輸出的抽象。實作可以輸出到 Console，或轉送到 GUI 的戰鬥紀錄。 */
@FunctionalInterface
public interface BattleLogger {
    void log(String message);

    BattleLogger CONSOLE = System.out::println;
}
