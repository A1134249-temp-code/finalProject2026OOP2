package gui.scene;

import javax.swing.JPanel;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 一排互斥選項（例如抗性 0.5 / 1.0 / 1.5）。 */
public class Segments extends JPanel {

    private final double[] values;
    private final List<WireButton> buttons = new ArrayList<>();
    private double value;
    private Consumer<Double> onChange = v -> { };

    public Segments(double[] values, double initial) {
        super(new FlowLayout(FlowLayout.LEFT, 4, 0));
        this.values = values;
        setOpaque(false);
        for (double v : values) {
            WireButton b = new WireButton(String.format("%.1f", v));
            b.addActionListener(e -> set(v, true));
            buttons.add(b);
            add(b);
        }
        set(initial, false);
    }

    public void onChange(Consumer<Double> c) {
        this.onChange = c;
    }

    public double value() {
        return value;
    }

    public void set(double v, boolean notify) {
        value = v;
        for (int i = 0; i < values.length; i++) {
            buttons.get(i).setSelectedLook(values[i] == v);
        }
        if (notify) {
            onChange.accept(v);
        }
    }

    public WireButton button(int i) { return buttons.get(i); }
}
