package gui.scene;

import gui.view.FlatScrollBarUI;
import gui.view.Theme;

import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Rectangle;

/** 會依寬度自動換行的格狀捲動區（只有垂直卷軸，扁平樣式）。 */
public class ScrollGrid extends JScrollPane {

    private final Content content = new Content();

    public ScrollGrid(int gap) {
        super(VERTICAL_SCROLLBAR_AS_NEEDED, HORIZONTAL_SCROLLBAR_NEVER);
        content.setLayout(new FlowLayout(FlowLayout.LEFT, gap, gap));
        content.setBackground(Theme.BG);
        setViewportView(content);
        setBorder(javax.swing.BorderFactory.createEmptyBorder());
        getViewport().setBackground(Theme.BG);
        FlatScrollBarUI.apply(this);
    }

    public void clear() {
        content.removeAll();
    }

    public void addItem(Component c) {
        content.add(c);
    }

    public void done() {
        content.revalidate();
        content.repaint();
    }

    public int itemCount() {
        return content.getComponentCount();
    }

    /** 寬度跟著 viewport、高度依內容自動計算（FlowLayout 換行後的真實高度）。 */
    private static class Content extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredSize() {
            int width = getParent() != null ? getParent().getWidth() : 400;
            if (width <= 0) {
                width = 400;
            }
            FlowLayout fl = (FlowLayout) getLayout();
            int x = fl.getHgap();
            int rowH = 0;
            int y = fl.getVgap();
            for (Component c : getComponents()) {
                Dimension d = c.getPreferredSize();
                if (x + d.width + fl.getHgap() > width && x > fl.getHgap()) {
                    x = fl.getHgap();
                    y += rowH + fl.getVgap();
                    rowH = 0;
                }
                x += d.width + fl.getHgap();
                rowH = Math.max(rowH, d.height);
            }
            return new Dimension(width, y + rowH + fl.getVgap());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) {
            return Math.max(24, r.height - 40);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
