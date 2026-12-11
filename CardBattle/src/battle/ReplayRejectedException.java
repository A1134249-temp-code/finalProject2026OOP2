package battle;

/**
 * 嚴格模式（重播驗證）中遇到不合法的情況：code 直接對應通訊協定的錯誤碼
 * （replay_illegal：指令或手牌不合法；replay_mismatch：回合數 / 結果對不上）。
 */
public class ReplayRejectedException extends RuntimeException {

    private final String code;

    public ReplayRejectedException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
