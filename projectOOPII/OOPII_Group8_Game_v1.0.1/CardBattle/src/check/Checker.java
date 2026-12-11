package check;

import javax.swing.AbstractButton;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 所有自動化檢查共用的斷言與輸出工具。
 *
 * <p>預設模式只印出失敗的項目（連同所屬的段落標題）和最後一行總結，全部通過時每個檢查只有一行；
 * 詳細模式（參數 {@code -v} 或 {@code -Dcheck.verbose=true}）印出每一項 PASS，方便排查問題。
 * 失敗行的格式固定為「{@code   FAIL  訊息}」，{@code run_checks.ps1} 依這個格式擷取失敗項目。
 *
 * <p>被測的程式會把戰鬥紀錄等內容印到標準輸出。預設模式下這些輸出會被丟掉（檢查自己的訊息另外寫到原本的標準輸出），
 * 詳細模式則全部保留。標準錯誤不受影響，未預期的例外仍然看得到。
 *
 * <p>{@link #info(String)} 是輔助說明（例如「第一個差異在第 12 行」）：詳細模式直接印出，
 * 預設模式先暫存，只有下一個斷言失敗時才連同失敗訊息一起印出。斷言可以從任何執行緒呼叫。
 */
public final class Checker {

    private final String name;
    private final boolean verbose;
    private final long start = System.nanoTime();
    private int passed;
    private int failed;
    private String pendingSection;
    private final List<String> pendingInfo = new ArrayList<>();
    private final PrintStream out;

    public Checker(String name, String[] args) {
        this.name = name;
        boolean v = Boolean.getBoolean("check.verbose");
        for (String a : args) {
            if ("-v".equals(a) || "--verbose".equals(a)) {
                v = true;
            }
        }
        this.verbose = v;
        this.out = System.out;
        if (!v) {
            System.setOut(new PrintStream(OutputStream.nullOutputStream(), false, StandardCharsets.UTF_8));
        }
    }

    public boolean verbose() {
        return verbose;
    }

    /** 一項斷言。 */
    public synchronized void check(boolean ok, String message) {
        if (ok) {
            passed++;
            if (verbose) {
                out.println("  PASS  " + message);
            }
            pendingInfo.clear();
            return;
        }
        failed++;
        if (pendingSection != null) {
            out.println(pendingSection);
            pendingSection = null;
        }
        for (String line : pendingInfo) {
            out.println(line);
        }
        pendingInfo.clear();
        out.println("  FAIL  " + message);
    }

    /**
     * 段落標題（「[驗證什麼行為]」）。預設模式只在這一段有失敗時才印出；詳細模式一律印出。
     * 也接受「== 標題 ==」與前置換行的寫法，統一成「[標題]」。
     */
    public synchronized void section(String title) {
        String t = title.strip();
        if (t.startsWith("==") && t.endsWith("==")) {
            t = "[" + t.substring(2, t.length() - 2).strip() + "]";
        }
        pendingInfo.clear();
        if (verbose) {
            out.println(t);
            pendingSection = null;
        } else {
            pendingSection = t;
        }
    }

    /** 輔助說明：詳細模式直接印出；預設模式只在下一個斷言失敗時一起印出。 */
    public synchronized void info(String line) {
        if (verbose) {
            out.println(line);
        } else {
            pendingInfo.add(line);
        }
    }

    public synchronized int passed() {
        return passed;
    }

    public synchronized int failed() {
        return failed;
    }

    /**
     * 按下按鈕。一律用 {@code doClick(0)}：{@code doClick()} 預設會按住 68 毫秒，
     * 在迴圈中連按上百次會讓檢查慢上十幾秒，而按住的時間和被測的行為無關。
     */
    public static void click(AbstractButton b) {
        b.doClick(0);
    }

    /** 印出「DataCheck：272/272 通過（2.0 秒）」並回傳結束碼（0 = 全部通過）。 */
    public synchronized int finish() {
        double sec = (System.nanoTime() - start) / 1e9;
        int total = passed + failed;
        if (failed == 0) {
            out.printf("%s：%d/%d 通過（%.1f 秒）%n", name, passed, total, sec);
        } else {
            out.printf("%s：%d/%d 通過，%d 項失敗（%.1f 秒）%n", name, passed, total, failed, sec);
        }
        out.flush();
        return failed == 0 ? 0 : 1;
    }
}
