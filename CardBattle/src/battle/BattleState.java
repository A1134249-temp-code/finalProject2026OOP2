package battle;

/** 狀態模式的 State 介面：每個狀態自己負責做事，並決定下一個狀態是誰。 */
public interface BattleState {

    String getName();

    /** 執行本階段邏輯，結束前呼叫 context.setState(...)，或由 EndTurnState 呼叫 context.finish(...)。 */
    void handle(BattleContext context);
}
