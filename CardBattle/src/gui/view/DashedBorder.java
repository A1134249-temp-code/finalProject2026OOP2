package gui.view;

import javax.swing.border.Border;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;

/** 灰色虛線外框（用於「預留空間」之類的線框區塊）。 */
class DashedBorder implements Border {

    private final Color color;
    private final int padding;

    DashedBorder(Color color, int padding) {
        this.color = color;
        this.padding = padding;
    }

    @Override
    public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setColor(color);
        g2.setStroke(Theme.dashed(1.2f));
        g2.drawRect(x, y, width - 1, height - 1);
        g2.dispose();
    }

    @Override
    public Insets getBorderInsets(Component c) {
        return new Insets(padding, padding, padding, padding);
    }

    @Override
    public boolean isBorderOpaque() {
        return false;
    }
}
