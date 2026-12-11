package gui.view;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 「右鍵點擊任何地方」的支援。
 * Swing 的滑鼠事件只會送給「最深層、且有監聽器」的元件（例如按鈕會吃掉事件），
 * 所以必須對整棵元件樹（包含之後動態加入的子元件）都掛上監聽器，才能做到「任意位置右鍵」。
 */
public final class RightClickSupport {

    private RightClickSupport() {
    }

    /** 對 root 與其所有後代安裝右鍵監聽；之後動態新增的子元件會自動補裝。每個 root 只需呼叫一次。 */
    public static void install(Component root, Runnable onRightClick) {
        root.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    onRightClick.run();
                }
            }
        });
        if (root instanceof Container container) {
            container.addContainerListener(new ContainerAdapter() {
                @Override
                public void componentAdded(ContainerEvent e) {
                    install(e.getChild(), onRightClick);
                }
            });
            for (Component child : container.getComponents()) {
                install(child, onRightClick);
            }
        }
    }
}
