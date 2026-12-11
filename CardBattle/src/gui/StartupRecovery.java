package gui;

import data.DataException;
import data.DataLoader;
import data.GameData;
import net.DataIntegrity;
import net.DataSync;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 啟動時的遊戲資料載入與救援：本機檔案壞到 DataLoader.load 失敗時，玩家根本進不到主畫面（按不到「檢查遊戲資料」），
 * 所以在顯示主畫面之前就接住錯誤：
 * <ul>
 *   <li>能連上伺服器（規則版本相同）：詢問「下載官方資料並修復」，修復（先備份）後重新載入，照常進入遊戲。</li>
 *   <li>連不上：顯示是哪個檔案出錯、錯誤原因，以及備份資料夾的位置，讓程式正常結束，不會崩潰。</li>
 * </ul>
 * 對話框由 {@link Ui} 決定（GuiMain 用 JOptionPane，檢查程式用假的實作），所以整個流程可以在無螢幕環境下測試。
 */
public final class StartupRecovery {

    private StartupRecovery() {
    }

    /** 啟動時的對話框。 */
    public interface Ui {
        /** 能修復：回傳 true = 玩家選擇「下載官方資料並修復」。 */
        boolean offerRepair(String problem);

        /** 無法修復（連不上、或修復失敗）：顯示原因後程式結束。 */
        void showFatal(String problem);
    }

    /** 載入結果：data 為 null 代表無法進入遊戲（已經用 ui.showFatal 告知玩家）。repaired = 經過修復。 */
    public record Result(GameData data, boolean repaired, String problem) {
    }

    public static Result load(Path dataDir, DataSync sync, Ui ui) {
        DataException first;
        try {
            return new Result(DataLoader.load(dataDir), false, null);
        } catch (DataException e) {
            first = e;
        }
        DataIntegrity.Report report = DataIntegrity.check(dataDir, sync);
        String problem = describe(report, first);
        if (report.repairable()) {
            if (!ui.offerRepair(problem + "\n\n可以從伺服器下載官方資料修復（目前的檔案會先備份到 "
                    + backupDir(dataDir) + "）。")) {
                ui.showFatal(problem + "\n\n" + whereBackups(dataDir));
                return new Result(null, false, problem);
            }
            try {
                sync.repair(report, null);
                return new Result(DataLoader.load(dataDir), true, problem);
            } catch (Exception e) {
                String why = problem + "\n\n修復失敗：" + e.getMessage() + "\n" + whereBackups(dataDir);
                ui.showFatal(why);
                return new Result(null, false, why);
            }
        }
        String why = problem + "\n\n" + (report.online() ? report.conclusion() : "目前連不上伺服器，無法下載官方資料修復。")
                + "\n" + whereBackups(dataDir);
        ui.showFatal(why);
        return new Result(null, false, why);
    }

    /** 哪個檔案、什麼原因。 */
    static String describe(DataIntegrity.Report report, DataException loadError) {
        List<String> lines = new ArrayList<>();
        lines.add("遊戲資料無法載入：");
        for (DataIntegrity.FileResult f : report.files()) {
            if (f.state() == DataIntegrity.FileState.CORRUPT || f.state() == DataIntegrity.FileState.MISSING
                    || f.state() == DataIntegrity.FileState.INVALID) {
                lines.add("- " + f.name() + "（" + f.state().label() + "）：" + f.detail());
            }
        }
        if (lines.size() == 1 || report.crossError() != null && lines.stream().noneMatch(l -> l.contains(report.crossError()))) {
            lines.add("- " + (report.crossError() != null ? report.crossError() : loadError.getMessage()));
        }
        return String.join("\n", lines);
    }

    static Path backupDir(Path dataDir) {
        return dataDir.resolve(DataSync.BACKUP_DIR).toAbsolutePath().normalize();
    }

    private static String whereBackups(Path dataDir) {
        return "之前自動備份的資料在：" + backupDir(dataDir) + "（如果有，可以把裡面的檔案複製回 "
                + dataDir.toAbsolutePath().normalize() + "）";
    }
}
