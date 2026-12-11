package server;

import net.ServerRejectedException;

/**
 * 只檢查格式（關卡存在、1~4 人、牌組合法、回合數範圍）的驗證器：**只給測試用**。
 * 不會出現在命令列參數中；正式伺服器一律使用 {@link StandardVerifier}。
 */
public final class FormatOnlyVerifier implements ScoreVerifier {

    @Override
    public Verdict verify(Submission s) throws ServerRejectedException {
        String problem = s.snapshot().validator().check(s.entry());
        if (problem != null) {
            throw new ServerRejectedException("invalid_score", problem);
        }
        return new Verdict(false, "");
    }
}
