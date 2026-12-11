package gui.view;

import javax.swing.JComponent;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * Cost 光芒（直式，放在角色圖示旁邊）。
 * 黑色實心 = 可用、灰色實心 = 已預約（配置卡牌後尚未支付）、灰色空心 = 空。
 */
class CostBar extends JComponent {

    private static final int GAP = 4;
    private static final int LABEL_HEIGHT = 16;

    private int current;
    private int max;
    private int reserved;

    CostBar() {
        setOpaque(false);
        // 不設 Tooltip：有 Tooltip 的元件會註冊滑鼠監聽，吃掉點擊，角色卡就收不到「點擊 Cost 區開啟狀態 C」
    }

    void setValues(int current, int max, int reserved) {
        this.current = current;
        this.max = max;
        this.reserved = Math.min(reserved, current);
        repaint();
    }

    /** 角色卡會依版面（一般 / 窄版）設定欄寬，必須照用；沒設定時才用預設大小。 */
    @Override
    public Dimension getPreferredSize() {
        return isPreferredSizeSet() ? super.getPreferredSize() : new Dimension(62, 88);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int areaHeight = getHeight() - LABEL_HEIGHT - 2;
        int count = Math.max(1, max);
        int size = Math.max(4, Math.min(14, (areaHeight - (count - 1) * GAP) / count));
        int x = (w - size) / 2;
        int available = current - reserved;

        for (int i = 0; i < max; i++) {
            int y = areaHeight - (i + 1) * size - i * GAP;
            if (i < available) {
                g2.setColor(Theme.INK);
                g2.fillOval(x, y, size, size);
            } else if (i < current) {
                g2.setColor(Theme.GRAY_MID);
                g2.fillOval(x, y, size, size);
                g2.setColor(Theme.INK);
                g2.setStroke(Theme.solid(1.2f));
                g2.drawOval(x, y, size, size);
            } else {
                g2.setColor(Theme.GRAY_MID);
                g2.setStroke(Theme.solid(1.2f));
                g2.drawOval(x, y, size, size);
            }
        }

        g2.setFont(Theme.font(java.awt.Font.BOLD, 11f));
        FontMetrics fm = g2.getFontMetrics();
        String text = current + "/" + max + (reserved > 0 ? " -" + reserved : "");
        g2.setColor(Theme.INK);
        g2.drawString(text, (w - fm.stringWidth(text)) / 2, getHeight() - 3);
        g2.dispose();
    }
}
