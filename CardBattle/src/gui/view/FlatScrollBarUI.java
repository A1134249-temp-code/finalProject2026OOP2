package gui.view;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Rectangle;

/**
 * 扁平化卷軸：隱藏上下箭頭；軌道 = 淺灰純色、滑塊 = 深灰純色，皆無邊框、無漸層、無圓角。
 */
public class FlatScrollBarUI extends BasicScrollBarUI {

    static final int THICKNESS = 10;

    /** 把一個 JScrollPane 的兩條卷軸都換成扁平樣式。 */
    public static void apply(JScrollPane scrollPane) {
        JScrollBar vertical = scrollPane.getVerticalScrollBar();
        JScrollBar horizontal = scrollPane.getHorizontalScrollBar();
        vertical.setUI(new FlatScrollBarUI());
        horizontal.setUI(new FlatScrollBarUI());
        vertical.setPreferredSize(new Dimension(THICKNESS, 0));
        horizontal.setPreferredSize(new Dimension(0, THICKNESS));
        vertical.setUnitIncrement(16);
        horizontal.setUnitIncrement(16);
    }

    @Override
    protected JButton createDecreaseButton(int orientation) {
        return invisibleButton();
    }

    @Override
    protected JButton createIncreaseButton(int orientation) {
        return invisibleButton();
    }

    /** 大小為 0 的按鈕：BasicScrollBarUI 一定要有箭頭按鈕，所以用「看不見的」取代。 */
    private JButton invisibleButton() {
        JButton button = new JButton();
        Dimension zero = new Dimension(0, 0);
        button.setPreferredSize(zero);
        button.setMinimumSize(zero);
        button.setMaximumSize(zero);
        button.setFocusable(false);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        return button;
    }

    @Override
    public Dimension getPreferredSize(JComponent c) {
        return scrollbar.getOrientation() == JScrollBar.VERTICAL
                ? new Dimension(THICKNESS, 48)
                : new Dimension(48, THICKNESS);
    }

    @Override
    protected Dimension getMinimumThumbSize() {
        return new Dimension(THICKNESS, 24);
    }

    @Override
    protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
        g.setColor(Theme.GRAY_LIGHT);
        g.fillRect(trackBounds.x, trackBounds.y, trackBounds.width, trackBounds.height);
    }

    @Override
    protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
        if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
            return;
        }
        g.setColor(Theme.GRAY_DARK);
        g.fillRect(thumbBounds.x, thumbBounds.y, thumbBounds.width, thumbBounds.height);
    }
}
