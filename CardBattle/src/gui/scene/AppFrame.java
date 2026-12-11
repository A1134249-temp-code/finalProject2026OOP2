package gui.scene;

import javax.swing.JFrame;
import java.awt.Dimension;

/** 主視窗：只是 AppRoot 的外殼。 */
public class AppFrame extends JFrame {

    private final AppRoot root;

    public AppFrame(AppRoot root) {
        super("骰子交鋒");
        this.root = root;
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setContentPane(root);
        setMinimumSize(new Dimension(1040, 780));
        setSize(1180, 880);
        setLocationRelativeTo(null);
    }

    public AppRoot getRoot() {
        return root;
    }
}
