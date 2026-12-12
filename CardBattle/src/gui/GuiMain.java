package gui;

import data.DataException;
import data.DataLoader;
import data.GameData;
import data.LeaderboardCache;
import data.PersonalHistory;
import gui.scene.AppFactory;
import gui.scene.AppFrame;
import gui.scene.AppRoot;

import net.DataSync;
import net.OnlineService;
import net.ServerEndpoint;
import net.SocketClient;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.nio.file.Path;

/**
 * Swing 版的啟動入口：載入 JSON 資料與存檔後，顯示主畫面（開始遊戲 / 隊伍整備 / 木偶訓練場 / 繼承碼）。
 *
 * 執行（在專案根目錄）：java -cp out gui.GuiMain（先在另一個終端機啟動 java -cp out server.GameServer；沒開 Server 也能玩，只是離線）
 */
public class GuiMain {

    public static void main(String[] args) {
        final Path dataDir = DataLoader.defaultClientDataDir();
        SocketClient socket = new SocketClient(ServerEndpoint.fromSystem());
        DataSync sync = new DataSync(socket, dataDir);
        // 本機檔案損毀時在顯示主畫面之前先接住（能連線就提供修復，連不上就說明原因並正常結束）
        StartupRecovery.Result start = StartupRecovery.load(dataDir, sync, new StartupRecovery.Ui() {
            @Override
            public boolean offerRepair(String problem) {
                System.err.println("[資料錯誤] " + problem);
                Object[] options = {"下載官方資料並修復", "結束"};
                return JOptionPane.showOptionDialog(null, problem, "遊戲資料損毀", JOptionPane.YES_NO_OPTION,
                        JOptionPane.ERROR_MESSAGE, null, options, options[0]) == 0;
            }

            @Override
            public void showFatal(String problem) {
                System.err.println("[資料錯誤] " + problem);
                JOptionPane.showMessageDialog(null, problem, "資料載入失敗", JOptionPane.ERROR_MESSAGE);
            }
        });
        if (start.data() == null) {
            System.exit(1);
            return;
        }
        final GameData data = start.data();
        final DataLoader.LoadedSave loaded;
        try {
            loaded = DataLoader.loadOrCreateSave(data, dataDir);
        } catch (DataException e) {
            System.err.println("[資料錯誤] " + e.getMessage());
            JOptionPane.showMessageDialog(null, e.getMessage(), "存檔載入失敗", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
            return;
        }
        data.loadWarnings().forEach(w -> System.err.println("[資料警告] " + w));
        loaded.warnings().forEach(w -> System.err.println("[存檔警告] " + w));
        OnlineService online = new OnlineService(data, socket,
                new LeaderboardCache(dataDir.resolve(LeaderboardCache.FILE_NAME)),
                new PersonalHistory(dataDir.resolve(PersonalHistory.FILE_NAME)));
        online.enableDataSync(sync);     // 啟動時與 Server 比對遊戲資料，沒被修改的舊資料自動更新

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // 使用預設外觀
            }
            AppFactory.App app = AppFactory.create(data, dataDir, loaded.save(), online);
            AppFrame frame = new AppFrame(app.root());
            frame.setVisible(true);
            app.controller().showMainMenu();
            online.syncPending(loaded.save());          // 啟動時：資料同步 -> 補備份存檔 -> 補傳之前離線時的成績（背景執行）
        });
    }
}
