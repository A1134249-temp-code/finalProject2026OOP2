package gui.view;

import javax.swing.JComponent;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * HP 血條（線框風）：白底黑框，只有填充部分依剩餘比例上色。
 * 顯示值（displayHp）可以是小數，交鋒動畫時由 Timer 逐格調整，就能「平滑扣血」。
 */
class HpBar extends JComponent {

    private int max = 1;
    private double displayHp;

    HpBar() {
        setOpaque(false);
    }

    /** 直接設定實際值（顯示值同步跳到該值）。 */
    void setValues(int hp, int max) {
        this.max = Math.max(1, max);
        this.displayHp = hp;
        repaint();
    }

    double getDisplayHp() {
        return displayHp;
    }

    /** 動畫用：只改變顯示值。 */
    void setDisplayHp(double value) {
        this.displayHp = Math.max(0, Math.min(max, value));
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(200, 20);
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, 20);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();

        g2.setColor(Theme.BG);
        g2.fillRect(0, 0, w, h);

        double ratio = Math.max(0, Math.min(1, displayHp / max));
        int fillWidth = (int) Math.round((w - 2) * ratio);
        if (fillWidth > 0) {
            g2.setColor(ratio > 0.5 ? Theme.HP_GOOD : ratio > 0.25 ? Theme.HP_MID : Theme.HP_LOW);
            g2.fillRect(1, 1, fillWidth, h - 2);
        }

        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(0, 0, w - 1, h - 1);

        g2.setFont(Theme.font(java.awt.Font.BOLD, 12f));
        FontMetrics fm = g2.getFontMetrics();
        String text = "HP  " + Math.round(displayHp) + " / " + max;
        g2.setColor(Theme.INK);
        g2.drawString(text, (w - fm.stringWidth(text)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
        g2.dispose();
    }
}
