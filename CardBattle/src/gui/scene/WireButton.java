package gui.scene;

import gui.view.Theme;

import javax.swing.JButton;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/** 線框風格按鈕：白底黑框，滑過變淺灰，停用時灰框灰字。LINK 樣式無外框，文字以中括號呈現，例如「[複製繼承碼]」。 */
public class WireButton extends JButton {

    public enum Kind { NORMAL, BIG, LINK }

    private final Kind kind;
    private boolean selectedLook;

    public WireButton(String text) {
        this(text, Kind.NORMAL);
    }

    public WireButton(String text, Kind kind) {
        super(text);
        this.kind = kind;
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setFocusable(false);
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(Theme.font(kind == Kind.BIG ? Font.BOLD : Font.PLAIN, kind == Kind.BIG ? 22f : 15f));
    }

    /** 「目前選中」的外觀（粗框 + 淺灰底），用於角色切換等。 */
    public void setSelectedLook(boolean on) {
        this.selectedLook = on;
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) {
            return super.getPreferredSize();
        }
        FontMetrics fm = getFontMetrics(getFont());
        int padX = kind == Kind.BIG ? 60 : kind == Kind.LINK ? 4 : 26;
        int padY = kind == Kind.BIG ? 24 : kind == Kind.LINK ? 6 : 14;
        return new Dimension(fm.stringWidth(getText()) + padX * 2, fm.getHeight() + padY);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();
        boolean on = isEnabled();
        boolean pressed = on && getModel().isPressed();
        boolean hot = on && getModel().isRollover();
        if (kind != Kind.LINK) {
            g2.setColor(pressed ? Theme.GRAY_LIGHT : (hot || selectedLook) ? Theme.GRAY_FAINT : Theme.BG);
            g2.fillRect(0, 0, w, h);
            g2.setColor(on ? Theme.INK : Theme.GRAY_MID);
            g2.setStroke(Theme.solid(selectedLook || kind == Kind.BIG ? 2.5f : 1.5f));
            g2.drawRect(1, 1, w - 3, h - 3);
        }
        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        String text = kind == Kind.LINK ? "[" + getText() + "]" : getText();
        g2.setColor(!on ? Theme.GRAY_MID : kind == Kind.LINK && hot ? Theme.GRAY_DARK : Theme.INK);
        int x = (w - fm.stringWidth(text)) / 2;
        int y = (h - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(text, x, y);
        if (kind == Kind.LINK && hot) {
            g2.drawLine(x, y + 2, x + fm.stringWidth(text), y + 2);
        }
        g2.dispose();
    }
}
