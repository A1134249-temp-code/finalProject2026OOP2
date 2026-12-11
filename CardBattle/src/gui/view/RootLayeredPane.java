package gui.view;

import javax.swing.JLayeredPane;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;

/** 讓每一層的元件都鋪滿整個視窗的 JLayeredPane：底層放主畫面（A/B），上層放覆蓋面板（C）。 */
public class RootLayeredPane extends JLayeredPane {

    public RootLayeredPane() {
        setLayout(new LayoutManager() {
            @Override
            public void addLayoutComponent(String name, Component comp) {
            }

            @Override
            public void removeLayoutComponent(Component comp) {
            }

            @Override
            public Dimension preferredLayoutSize(Container parent) {
                Dimension max = new Dimension();
                for (Component c : parent.getComponents()) {
                    Dimension d = c.getPreferredSize();
                    max.width = Math.max(max.width, d.width);
                    max.height = Math.max(max.height, d.height);
                }
                return max;
            }

            @Override
            public Dimension minimumLayoutSize(Container parent) {
                return new Dimension(0, 0);
            }

            @Override
            public void layoutContainer(Container parent) {
                for (Component c : parent.getComponents()) {
                    c.setBounds(0, 0, parent.getWidth(), parent.getHeight());
                }
            }
        });
    }
}
