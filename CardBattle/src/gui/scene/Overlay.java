package gui.scene;

import gui.view.Theme;

import javax.swing.JPanel;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.event.MouseAdapter;

/** 覆蓋面板：半透明白色遮罩 + 正中央的內容；吃掉所有滑鼠事件，底下的畫面不會被誤點。 */
public class Overlay extends JPanel {

    public Overlay(java.awt.Component content) {
        setOpaque(false);
        setLayout(new GridBagLayout());
        add(content);
        addMouseListener(new MouseAdapter() {
        });
        addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
        });
    }

    /**
     * 讓這個覆蓋面板可以被「取消」：右鍵點擊任何地方，或左鍵點擊內容框以外的遮罩，都會執行 onDismiss。
     * 內容框內的左鍵不受影響（按鈕、輸入框照常使用）。
     */
    public void setDismiss(Runnable onDismiss) {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(e) && !contentBounds().contains(e.getPoint())) {
                    onDismiss.run();
                }
            }
        });
        gui.view.RightClickSupport.install(this, onDismiss);
    }

    private java.awt.Rectangle contentBounds() {
        return getComponentCount() > 0 ? getComponent(0).getBounds() : new java.awt.Rectangle();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setColor(Theme.withAlpha(Theme.BG, 205));
        g2.fillRect(0, 0, getWidth(), getHeight());
        g2.dispose();
    }
}
