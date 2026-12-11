package battle;

import java.util.Optional;

/** 指令來源的抽象：Console 版用 Scanner，自動測試版由程式產生，未來 GUI 版可由按鈕事件產生。 */
@FunctionalInterface
public interface CommandSource {
    /** @return 下一行指令；Optional.empty() 代表輸入已結束 */
    Optional<String> nextCommand(BattleContext context);
}
