package gui.scene;

import gui.view.GameScreen;
import gui.view.RootLayeredPane;
import gui.view.Theme;

import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.SwingUtilities;
import javax.swing.JPanel;
import java.awt.CardLayout;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * 頂層場景切換器：底層是 CardLayout（主畫面 / 隊伍整備 / 木偶訓練場 / 選關 / 戰前編隊 / 戰鬥），上層是覆蓋面板堆疊。
 * 不依賴 JFrame，所以檢查程式可以在無螢幕環境下直接建立並操作。
 */
public class AppRoot extends RootLayeredPane {

    public static final String MAIN = "main", DECK = "deck", SANDBOX = "sandbox", LEVELS = "levels", PARTY = "party", BATTLE = "battle";

    private final CardLayout cards = new CardLayout();
    private final JPanel host = new JPanel(cards);
    private final Map<String, Scene> scenes = new HashMap<>();
    private final Map<String, JComponent> views = new HashMap<>();
    private final Deque<JComponent> overlays = new ArrayDeque<>();
    private String current = MAIN;
    private GameScreen battleScreen;

    public AppRoot() {
        host.setBackground(Theme.BG);
        add(host, JLayeredPane.DEFAULT_LAYER);
    }

    /** 加入場景；同名的場景已存在時先移除舊的（熱更新後重建場景用，視窗不關閉）。 */
    public void addScene(String name, JComponent view, Scene scene) {
        JComponent old = views.remove(name);
        if (old != null) {
            host.remove(old);
        }
        host.add(view, name);
        views.put(name, view);
        scenes.put(name, scene);
        host.revalidate();
    }

    /** 目前登記的場景（熱更新重建後，AppFactory.App 裡的舊參照會過期，請用這個取得最新的）。 */
    public Scene scene(String name) {
        return scenes.get(name);
    }

    /** 切換場景（同時關閉所有覆蓋面板），並通知場景刷新。 */
    public void show(String name) {
        closeAllOverlays();
        current = name;
        cards.show(host, name);
        Scene s = scenes.get(name);
        if (s != null) {
            s.onShow();
        }
    }

    public String currentScene() {
        return current;
    }

    // ------------------------------------------------------------------
    // 戰鬥場景：每場戰鬥都是全新的 GameScreen，舊的直接丟棄
    // ------------------------------------------------------------------
    public GameScreen installBattleScreen(GameScreen screen) {
        removeBattleScreen();
        battleScreen = screen;
        host.add(screen, BATTLE);
        return screen;
    }

    public void removeBattleScreen() {
        if (battleScreen != null) {
            host.remove(battleScreen);
            battleScreen = null;
            host.revalidate();
        }
    }

    public GameScreen battleScreen() {
        return battleScreen;
    }

    public void showBattle() {
        closeAllOverlays();
        current = BATTLE;
        cards.show(host, BATTLE);
        if (battleScreen != null) {
            final GameScreen screen = battleScreen;
            SwingUtilities.invokeLater(screen::restoreFocus);      // 焦點不要殘留在上一個場景的按鈕 / AppFrame 上
        }
    }

    // ------------------------------------------------------------------
    // 覆蓋面板（可疊多層，後開的在上面）
    // ------------------------------------------------------------------
    public void pushOverlay(JComponent overlay) {
        overlays.push(overlay);
        add(overlay, Integer.valueOf(JLayeredPane.MODAL_LAYER + overlays.size()));
        revalidate();
        repaint();
        if (BATTLE.equals(current)) {
            GameScreen.disableInputMethods(overlay);
        }
        overlay.requestFocusInWindow();
    }

    /** 關閉最上層的覆蓋面板。 */
    public void popOverlay() {
        JComponent top = overlays.poll();
        if (top != null) {
            remove(top);
            revalidate();
            repaint();
            if (overlays.isEmpty() && BATTLE.equals(current) && battleScreen != null) {
                battleScreen.restoreFocus();                        // 關閉撤退確認 / 狀態 C / 結算後把焦點還給戰鬥畫面
            }
        }
    }

    public void closeAllOverlays() {
        while (!overlays.isEmpty()) {
            popOverlay();
        }
    }

    public int overlayCount() {
        return overlays.size();
    }

    public JComponent topOverlay() {
        return overlays.peek();
    }
}
