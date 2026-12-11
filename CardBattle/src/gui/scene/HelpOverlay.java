package gui.scene;

import gui.view.ManualViewer;
import gui.view.Theme;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.nio.file.Path;

/**
 * 主畫面「說明」：以覆蓋層顯示 Client 使用手冊（{@link ManualViewer}）。
 * 右上角「關閉」、Esc、右鍵或點遮罩空白處都會關閉。只在主畫面提供，戰鬥中沒有入口。
 */
public class HelpOverlay extends Overlay {

    /** Esc 對應的動作名稱（測試透過 InputMap / ActionMap 觸發）。 */
    public static final String CLOSE_ACTION = "closeHelp";

    private final ManualViewer viewer;
    private final WireButton closeButton;

    public HelpOverlay(Path manualFile, Runnable onClose) {
        this(ManualViewer.load(manualFile), new WireButton("關閉"), onClose);
    }

    private HelpOverlay(ManualViewer viewer, WireButton close, Runnable onClose) {
        super(build(viewer, close));
        this.viewer = viewer;
        this.closeButton = close;
        close.addActionListener(e -> onClose.run());
        setDismiss(onClose);
        getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), CLOSE_ACTION);
        getActionMap().put(CLOSE_ACTION, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onClose.run();
            }
        });
    }

    private static Box build(ManualViewer viewer, WireButton close) {
        Box box = new Box(2.5f, false, 18);
        box.setLayout(new BorderLayout(0, 10));
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        JLabel title = Box.label("說明", Font.BOLD, 20f);
        head.add(title, BorderLayout.WEST);
        head.add(close, BorderLayout.EAST);
        box.add(head, BorderLayout.NORTH);
        viewer.setBackground(Theme.BG);
        box.add(viewer, BorderLayout.CENTER);
        box.setPreferredSize(new Dimension(900, 620));
        return box;
    }

    public ManualViewer viewer() {
        return viewer;
    }

    public WireButton closeButton() {
        return closeButton;
    }
}
