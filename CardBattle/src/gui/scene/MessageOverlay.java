package gui.scene;

import gui.view.Theme;

import javax.swing.BoxLayout;
import javax.swing.JLabel;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;

/** 簡單的訊息覆蓋面板（取代 JOptionPane）。 */
public class MessageOverlay extends Overlay {

    public MessageOverlay(String title, String message, Runnable onClose) {
        super(build(title, message, onClose));
    }

    private static Component build(String title, String message, Runnable onClose) {
        Box box = new Box(2.5f, false, 24);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel t = Box.label(title, Font.BOLD, 20f);
        t.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(t);
        box.add(javax.swing.Box.createVerticalStrut(12));
        JLabel m = new JLabel("<html><div style='width:360px'>" + escape(message) + "</div></html>");
        m.setFont(Theme.font(Font.PLAIN, 14f));
        m.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(m);
        box.add(javax.swing.Box.createVerticalStrut(18));
        WireButton ok = new WireButton("確定");
        ok.setAlignmentX(Component.CENTER_ALIGNMENT);
        ok.addActionListener(e -> onClose.run());
        box.add(ok);
        box.setPreferredSize(new Dimension(440, box.getPreferredSize().height));
        return box;
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
    }
}
