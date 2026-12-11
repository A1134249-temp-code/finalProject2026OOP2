package gui.scene;

import gui.view.Theme;

import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.function.IntConsumer;

/** 「- 數值 +」步進器（減號用 ASCII，避免 Windows 字型缺字）。 */
public class Stepper extends JPanel {

    private final int min, max, step;
    private int value;
    private final JLabel label = Box.label("", Font.BOLD, 16f);
    private final WireButton minus = new WireButton("-");
    private final WireButton plus = new WireButton("+");
    private IntConsumer onChange = v -> { };

    public Stepper(int min, int max, int step, int value) {
        super(new FlowLayout(FlowLayout.LEFT, 6, 0));
        this.min = min;
        this.max = max;
        this.step = step;
        setOpaque(false);
        for (WireButton b : new WireButton[]{minus, plus}) {
            b.setPreferredSize(new Dimension(34, 30));
            b.setFont(Theme.font(Font.BOLD, 18f));
        }
        label.setPreferredSize(new Dimension(52, 30));
        label.setHorizontalAlignment(JLabel.CENTER);
        add(minus);
        add(label);
        add(plus);
        minus.addActionListener(e -> set(this.value - this.step, true));
        plus.addActionListener(e -> set(this.value + this.step, true));
        set(value, false);
    }

    public void onChange(IntConsumer c) {
        this.onChange = c;
    }

    public int value() {
        return value;
    }

    public void set(int v, boolean notify) {
        value = Math.max(min, Math.min(max, v));
        label.setText(String.valueOf(value));
        minus.setEnabled(value > min);
        plus.setEnabled(value < max);
        if (notify) {
            onChange.accept(value);
        }
    }

    public WireButton minusButton() { return minus; }
    public WireButton plusButton() { return plus; }
}
