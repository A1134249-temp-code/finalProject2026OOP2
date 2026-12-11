package gui.view;

import javax.swing.JFrame;
import java.awt.Dimension;

/** 主視窗：內容就是一個 {@link GameScreen}（所有畫面狀態都在裡面切換）。 */
public class GameFrame extends JFrame {

    private final GameScreen screen = new GameScreen();

    public GameFrame() {
        super("卡牌對戰");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setContentPane(screen);
        setMinimumSize(new Dimension(1000, 780));
        setSize(1180, 880);
        setLocationRelativeTo(null);
    }

    public GameScreen getScreen() {
        return screen;
    }
}
