package gui.view;

import javax.swing.JPanel;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.event.MouseAdapter;

/**
 * 【狀態 C：角色詳情模式】鋪滿整個視窗的覆蓋層：半透明白色遮罩 + 正中央的白底黑框資訊框。
 * 遮罩會吃掉所有滑鼠事件（底下的畫面不會被誤點）；右鍵點擊任何位置、或左鍵點擊資訊框以外的遮罩空白處即關閉。
 */
public class DetailOverlay extends JPanel {

    public DetailOverlay(CharacterDetailData data, Runnable onClose) {
        setOpaque(false);
        setLayout(new GridBagLayout());
        add(new CharacterDetailPanel(data));

        addMouseListener(new MouseAdapter() {
            // 吃掉滑鼠事件，讓這一層成為終點；左鍵點擊資訊框以外的遮罩 = 關閉（與其他覆蓋面板的 setDismiss 一致）
            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(e) && !contentBounds().contains(e.getPoint())) {
                    onClose.run();
                }
            }
        });
        RightClickSupport.install(this, onClose);
    }

    private java.awt.Rectangle contentBounds() {
        return getComponentCount() > 0 ? getComponent(0).getBounds() : new java.awt.Rectangle();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setColor(Theme.withAlpha(Theme.BG, 175));
        g2.fillRect(0, 0, getWidth(), getHeight());
        g2.dispose();
    }
}
