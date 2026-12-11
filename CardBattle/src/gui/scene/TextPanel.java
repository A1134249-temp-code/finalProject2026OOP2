package gui.scene;

import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.function.Consumer;

/**
 * 單欄輸入面板（修改名稱 / 輸入繼承碼共用）：標題、輸入框、錯誤訊息、置中的「確定」。
 * 沒有說明文字也沒有取消鈕——右鍵點任何地方，或左鍵點面板外的遮罩，就是取消。
 * 提交可以是非同步的（輸入繼承碼要連線）：送出後「確定」暫時停用、顯示「處理中…」，完成後才關閉或顯示錯誤。
 */
public class TextPanel extends Overlay {

    /** 提交處理：完成時呼叫 done（必須在事件執行緒），null = 成功（面板關閉），否則是顯示在面板上的錯誤訊息。 */
    @FunctionalInterface
    public interface Submitter {
        void submit(String text, Consumer<String> done);
    }

    private final JTextField field;
    private final JTextArea area;
    private final JLabel error = Box.label(" ", Font.PLAIN, 13f);
    private final WireButton ok = new WireButton("確定");
    private boolean pending;

    /** 同步版：onSubmit 回傳 null 代表成功並關閉，否則回傳錯誤訊息。 */
    public static TextPanel sync(String title, String initial, boolean multiline,
                                 java.util.function.Function<String, String> onSubmit, Runnable onClose) {
        return new TextPanel(title, initial, multiline, (text, done) -> done.accept(onSubmit.apply(text)), onClose);
    }

    public TextPanel(String title, String initial, boolean multiline, Submitter submitter, Runnable onClose) {
        super(new Box(2.5f, false, 24));
        Box box = (Box) getComponent(0);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.add(left(Box.label(title, Font.BOLD, 20f)));
        box.add(javax.swing.Box.createVerticalStrut(14));

        JComponent input;
        if (multiline) {
            area = new JTextArea(initial, 5, 36);
            area.setLineWrap(true);
            area.setFont(Theme.font(Font.PLAIN, 15f));
            JScrollPane sp = new JScrollPane(area);
            sp.setBorder(BorderFactory.createLineBorder(Theme.INK, 2));
            FlatBars.apply(sp);
            input = sp;
            field = null;
        } else {
            field = new JTextField(initial, 20);
            field.setFont(Theme.font(Font.PLAIN, 16f));
            field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.INK, 2),
                    BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            input = field;
            area = null;
        }
        input.setAlignmentX(Component.LEFT_ALIGNMENT);
        input.setMaximumSize(new Dimension(Integer.MAX_VALUE, input.getPreferredSize().height));
        box.add(input);
        box.add(javax.swing.Box.createVerticalStrut(8));
        error.setForeground(Color.BLACK);
        box.add(left(error));
        box.add(javax.swing.Box.createVerticalStrut(10));

        JPanel okRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        okRow.setOpaque(false);
        okRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        okRow.add(ok);
        ok.addActionListener(e -> submit(submitter, onClose));
        box.add(okRow);
        if (field != null) {
            field.addActionListener(e -> submit(submitter, onClose));
        }
        setDismiss(() -> {
            if (!pending) {
                onClose.run();
            }
        });
    }

    private void submit(Submitter submitter, Runnable onClose) {
        if (pending) {
            return;
        }
        pending = true;
        ok.setEnabled(false);
        error.setText("處理中…");
        submitter.submit(text(), problem -> {
            pending = false;
            ok.setEnabled(true);
            if (problem == null) {
                onClose.run();
            } else {
                error.setText(problem);
            }
        });
    }

    private static Component left(JLabel l) {
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    public String text() {
        return field != null ? field.getText() : area.getText();
    }

    public void setText(String t) {
        if (field != null) {
            field.setText(t);
        } else {
            area.setText(t);
        }
    }

    public String errorText() {
        return error.getText();
    }

    public void focusInput() {
        (field != null ? field : area).requestFocusInWindow();
    }

    /** 小工具：避免直接依賴 gui.view 內部類別。 */
    static final class FlatBars {
        static void apply(JScrollPane sp) {
            gui.view.FlatScrollBarUI.apply(sp);
        }
    }
}
