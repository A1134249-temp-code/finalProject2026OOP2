package gui.view;

import javax.swing.JButton;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/** 角落用的小按鈕：沒有外框，文字以中括號呈現（例如「[撤退]」），滑過加底線，停用時灰字。不搶鍵盤焦點。 */
public class CornerButton extends JButton {

    public CornerButton(String text) {
        super(text);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setFocusable(false);
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(Theme.font(java.awt.Font.PLAIN, 14f));
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(fm.stringWidth(getText()) + 12, fm.getHeight() + 8);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        boolean on = isEnabled();
        boolean hot = on && getModel().isRollover();
        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        int x = (getWidth() - fm.stringWidth(getText())) / 2;
        int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
        g2.setColor(!on ? Theme.GRAY_MID : hot ? Theme.GRAY_DARK : Theme.INK);
        g2.drawString(getText(), x, y);
        if (hot) {
            g2.drawLine(x, y + 2, x + fm.stringWidth(getText()), y + 2);
        }
        g2.dispose();
    }
}
