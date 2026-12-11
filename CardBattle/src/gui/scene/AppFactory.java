package gui.scene;

import data.GameData;
import data.PlayerSave;

import net.OnlineService;

import java.nio.file.Path;

/**
 * 組裝整個 GUI：建立 AppRoot、六個場景（戰鬥場景在開戰時才建立）與 AppController。GuiMain 與檢查程式共用。
 * 熱更新時由 AppController.applyNewData 呼叫 {@link #installScenes} 用新資料重建所有場景（視窗不關閉）；
 * 重建後 App 記錄裡的場景參照就過期了，請改用 root.scene(名稱)。
 */
public final class AppFactory {

    private AppFactory() {
    }

    public record App(AppRoot root, AppController controller, MainMenuScene main, DeckBuildScene deck,
                      SandboxSetupScene sandbox, LevelSelectScene levels, PartySetupScene party) {
    }

    public static App create(GameData data, Path dataDir, PlayerSave save, OnlineService online) {
        AppRoot root = new AppRoot();
        AppController controller = new AppController(root, data, dataDir, save, online);
        online.setDataSyncListener(controller.dataSyncListener());
        App app = installScenes(root, controller, online);
        return app;
    }

    /** 建立（或重建）五個場景並登記到 root。 */
    static App installScenes(AppRoot root, AppController controller, OnlineService online) {
        MainMenuScene main = new MainMenuScene(controller);
        DeckBuildScene deck = new DeckBuildScene(controller);
        SandboxSetupScene sandbox = new SandboxSetupScene(controller);
        LevelSelectScene levels = new LevelSelectScene(controller);
        PartySetupScene party = new PartySetupScene(controller);
        root.addScene(AppRoot.MAIN, main, main);
        root.addScene(AppRoot.DECK, deck, deck);
        root.addScene(AppRoot.SANDBOX, sandbox, sandbox);
        root.addScene(AppRoot.LEVELS, levels, levels);
        root.addScene(AppRoot.PARTY, party, party);
        online.setStatusListener(main::updateCloud);
        return new App(root, controller, main, deck, sandbox, levels, party);
    }
}
