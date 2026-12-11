package gui.controller;

import battle.BattleContext;
import battle.CommandSource;

import javax.swing.SwingUtilities;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

/**
 * Model 與 GUI 之間的橋樑。
 *
 * Model 的 SelectionState 是「阻塞式指令迴圈」：它會不斷呼叫 nextCommand() 等待玩家輸入。
 * 所以戰鬥跑在背景執行緒，這個類別在 nextCommand() 裡做兩件事：
 *   1. 通知 GUI（在 EDT 上）：「輪到玩家了，請依目前 Model 重畫畫面」
 *   2. 阻塞等待 GUI 用 post() 送來的指令字串（與 Console 版完全相同的指令格式）
 * Model 在等待期間不會被改動，所以 EDT 此時讀取 Model 是安全的。
 */
public class GuiCommandSource implements CommandSource {

    /** 視窗關閉 / 戰鬥被中斷時，用來讓戰鬥執行緒安靜結束。 */
    public static class BattleAbortedException extends RuntimeException {
        public BattleAbortedException() {
            super("戰鬥執行緒被中斷");
        }
    }

    private final BlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private final Consumer<BattleContext> onAwaitingInput;
    private volatile boolean closed;

    public GuiCommandSource(Consumer<BattleContext> onAwaitingInput) {
        this.onAwaitingInput = onAwaitingInput;
    }

    /** 由 GUI（EDT）呼叫，送出一行指令，例如 "confirm" 或 "set 勇者.P2 1 木偶A.E1"。 */
    public void post(String command) {
        if (!closed) {
            commands.add(command);
        }
    }

    /** 關閉：丟掉尚未處理的指令，之後 nextCommand 一律中止戰鬥執行緒；之後 post 也會被忽略。 */
    public void close() {
        closed = true;
        commands.clear();
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public Optional<String> nextCommand(BattleContext context) {
        if (closed) {
            throw new BattleAbortedException();
        }
        SwingUtilities.invokeLater(() -> onAwaitingInput.accept(context));
        try {
            String next = commands.take();
            if (closed) {
                throw new BattleAbortedException();
            }
            return Optional.of(next);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BattleAbortedException();
        }
    }
}
