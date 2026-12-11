package gui.scene;

import gui.view.Theme;

import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;

/**
 * 線框風格的選擇覆蓋面板：標題 + 說明 + 一排按鈕。右鍵點任何地方、或左鍵點內容框外的遮罩 = 取消（執行 onCancel）。
 * 用於「確定撤退」、「儲存並繼續 / 捨棄變更 / 取消」這類確認。
 */
public class ChoiceOverlay extends Overlay {

    public record Choice(String label, Runnable action) {
    }

    private final List<WireButton> buttons;

    public ChoiceOverlay(String title, String message, List<Choice> choices, Runnable onCancel) {
        this(title, message, choices, onCancel, new java.util.ArrayList<>());
    }

    private ChoiceOverlay(String title, String message, List<Choice> choices, Runnable onCancel, List<WireButton> out) {
        super(build(title, message, choices, out));
        this.buttons = out;
        setDismiss(onCancel);
    }

    private static Component build(String title, String message, List<Choice> choices, List<WireButton> out) {
        Box box = new Box(2.5f, false, 24);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel t = Box.label(title, Font.BOLD, 20f);
        t.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(t);
        box.add(javax.swing.Box.createVerticalStrut(12));
        JLabel m = new JLabel("<html><div style='width:380px'>" + MessageOverlay.escape(message) + "</div></html>");
        m.setFont(Theme.font(Font.PLAIN, 14f));
        m.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(m);
        box.add(javax.swing.Box.createVerticalStrut(18));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        row.setOpaque(false);
        for (Choice c : choices) {
            WireButton b = new WireButton(c.label());
            b.addActionListener(e -> c.action().run());
            row.add(b);
            out.add(b);
        }
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(row);
        box.setPreferredSize(new Dimension(Math.max(460, row.getPreferredSize().width + 56), box.getPreferredSize().height));
        return box;
    }

    /** 檢查用：依標籤找按鈕。 */
    public WireButton button(String label) {
        return buttons.stream().filter(b -> b.getText().equals(label)).findFirst().orElse(null);
    }
}
