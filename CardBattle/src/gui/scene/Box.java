package gui.scene;

import gui.view.Theme;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;

/** 白底黑框的面板（2px 黑框）。 */
public class Box extends JPanel {

    private final float stroke;
    private final boolean dashed;

    public Box() {
        this(2f, false, 12);
    }

    public Box(float stroke, boolean dashed, int pad) {
        this.stroke = stroke;
        this.dashed = dashed;
        setOpaque(false);
        setBorder(new EmptyBorder(pad, pad, pad, pad));
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setColor(Theme.BG);
        g2.fillRect(0, 0, getWidth(), getHeight());
        g2.setColor(dashed ? Theme.GRAY_DARK : Theme.INK);
        g2.setStroke(dashed ? Theme.dashed(stroke) : Theme.solid(stroke));
        int o = (int) Math.ceil(stroke / 2);
        g2.drawRect(o, o, getWidth() - 2 * o - 1, getHeight() - 2 * o - 1);
        g2.dispose();
    }

    public static JLabel label(String text, int style, float size) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(style, size));
        l.setForeground(Theme.INK);
        return l;
    }

    public static JLabel label(String text) {
        return label(text, Font.PLAIN, 14f);
    }

    public static JLabel muted(String text) {
        JLabel l = label(text, Font.PLAIN, 13f);
        l.setForeground(Theme.GRAY_DARK);
        return l;
    }
}
