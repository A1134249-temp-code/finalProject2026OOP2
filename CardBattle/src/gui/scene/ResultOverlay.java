package gui.scene;

import gui.view.Theme;

import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;

/** 戰鬥結算覆蓋面板：戰鬥勝利 / 戰鬥失敗、回合數、新解鎖卡牌，以及 重新挑戰 / 返回。正式關卡勝利時成績會自動上傳，結果顯示在下方的一行回饋文字。 */
public class ResultOverlay extends Overlay {

    private final JLabel feedback = Box.muted(" ");

    /** @param initialFeedback 回饋行的初始文字（例如「成績上傳中…」），沒有就傳 null；之後用 {@link #setFeedback} 更新 */
    public ResultOverlay(boolean win, int turns, List<String> newCards, String saveError, String initialFeedback,
                         Runnable onRetry, Runnable onBack) {
        this(win, turns, newCards, List.of(), saveError, initialFeedback, onRetry, onBack);
    }

    /** newCards / newCharacters：這次新解鎖的卡牌與角色名稱，分兩行顯示。 */
    public ResultOverlay(boolean win, int turns, List<String> newCards, List<String> newCharacters, String saveError,
                         String initialFeedback, Runnable onRetry, Runnable onBack) {
        super(new Box(2.5f, false, 30));
        Box box = (Box) ((java.awt.Container) this).getComponent(0);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));

        add(box, center(Box.label(win ? "戰鬥勝利" : "戰鬥失敗", Font.BOLD, 34f)));
        box.add(javax.swing.Box.createVerticalStrut(10));
        add(box, center(Box.label("回合數：" + turns, Font.PLAIN, 18f)));
        if (!newCards.isEmpty()) {
            box.add(javax.swing.Box.createVerticalStrut(8));
            add(box, center(Box.label("新解鎖卡牌：" + String.join("、", newCards), Font.BOLD, 16f)));
        }
        if (!newCharacters.isEmpty()) {
            box.add(javax.swing.Box.createVerticalStrut(8));
            add(box, center(Box.label("獲得新角色：" + String.join("、", newCharacters), Font.BOLD, 16f)));
        }
        if (saveError != null) {
            box.add(javax.swing.Box.createVerticalStrut(8));
            add(box, center(Box.label(saveError, Font.PLAIN, 13f)));
        }
        box.add(javax.swing.Box.createVerticalStrut(16));

        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        row.setOpaque(false);
        WireButton retry = new WireButton("重新挑戰");
        retry.addActionListener(e -> onRetry.run());
        row.add(retry);
        WireButton back = new WireButton("返回");
        back.addActionListener(e -> onBack.run());
        row.add(back);
        add(box, row);
        box.add(javax.swing.Box.createVerticalStrut(10));
        add(box, center(feedback));
        if (initialFeedback != null) {
            feedback.setText(initialFeedback);
        }
    }

    public void setFeedback(String text) {
        feedback.setText(text == null || text.isEmpty() ? " " : text);
    }

    private static void add(Box box, Component c) {
        box.add(c);
    }

    private static Component center(JLabel l) {
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        return l;
    }

    public String feedbackText() { return feedback.getText(); }
}
