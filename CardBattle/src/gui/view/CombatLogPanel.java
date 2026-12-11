package gui.view;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SwingConstants;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 戰鬥紀錄（狀態 A 的中央區塊）：顯示「上一回合」的交鋒結算結果。第 1 回合開始時為空。
 * 「拼點」與「單方面攻擊」的標籤沿用時間軸的指定色（黃 / 藍 / 紅），其餘維持黑白灰線框風。
 */
public class CombatLogPanel extends JPanel {

    private static final Pattern ATTACKER = Pattern.compile("^\\[單方面攻擊\\] \\[(.+?)\\]");

    /** 一個回合的結算紀錄。 */
    public record Entry(int turn, List<String> lines) {
    }

    private final JLabel titleLabel = new JLabel("戰鬥紀錄");
    private final JLabel subtitleLabel = new JLabel("", SwingConstants.CENTER);
    private final CornerButton prevButton = new CornerButton("[ < 上一回合 ]");
    private final CornerButton nextButton = new CornerButton("[ 下一回合 > ]");
    private List<Entry> history = List.of();
    private Predicate<String> allyNames = n -> false;
    private int viewIndex = -1;
    private final JTextPane pane = new JTextPane();

    private final Style base;
    private final Style dim;
    private final Style bold;
    private final Style tagClash;
    private final Style tagAlly;
    private final Style tagEnemy;

    public CombatLogPanel() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        titleLabel.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        titleLabel.setForeground(Theme.TEXT);
        subtitleLabel.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        subtitleLabel.setForeground(Theme.GRAY_DARK);
        subtitleLabel.setFont(Theme.font(java.awt.Font.BOLD, 12f));
        subtitleLabel.setForeground(Theme.TEXT);
        prevButton.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
        nextButton.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
        prevButton.addActionListener(e -> show(viewIndex - 1));
        nextButton.addActionListener(e -> show(viewIndex + 1));
        // 頂部精簡切換列：[ < 上一回合 ]   第 X 回合紀錄（共 Y 回合）   [ 下一回合 > ]
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(prevButton, BorderLayout.WEST);
        header.add(subtitleLabel, BorderLayout.CENTER);
        header.add(nextButton, BorderLayout.EAST);

        pane.setEditable(false);
        pane.enableInputMethods(false);
        pane.setBackground(Theme.BG);
        pane.setForeground(Theme.TEXT);
        pane.setMargin(new java.awt.Insets(6, 8, 6, 8));
        ((DefaultCaret) pane.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);

        base = pane.addStyle("base", null);
        StyleConstants.setFontFamily(base, Theme.fontFamily());
        StyleConstants.setFontSize(base, 12);
        StyleConstants.setForeground(base, Theme.TEXT);

        dim = pane.addStyle("dim", base);
        StyleConstants.setForeground(dim, Theme.GRAY_DARK);

        bold = pane.addStyle("bold", base);
        StyleConstants.setBold(bold, true);

        tagClash = tag("tagClash", Theme.TL_CLASH);
        tagAlly = tag("tagAlly", Theme.TL_ALLY);
        tagEnemy = tag("tagEnemy", Theme.TL_ENEMY);

        JScrollPane scroll = new JScrollPane(pane);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.GRAY_LIGHT));
        scroll.getViewport().setBackground(Theme.BG);
        FlatScrollBarUI.apply(scroll);

        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        clear();
    }

    private Style tag(String name, Color background) {
        Style style = pane.addStyle(name, bold);
        StyleConstants.setBackground(style, background);
        StyleConstants.setForeground(style, Theme.readableOn(background));
        return style;
    }

    /** 第 1 回合開始時的空白狀態。 */
    public void clear() {
        history = List.of();
        viewIndex = -1;
        render();
    }

    /**
     * 更新各回合的紀錄。有新回合加入時自動跳到最新一回合；沒有新回合就維持玩家正在看的那一回合。
     *
     * @param allyNames 判斷「某個角色名稱是不是我方」，用來決定單方面攻擊的標籤顏色
     */
    public void setHistory(List<Entry> entries, Predicate<String> allyNames) {
        boolean grew = entries.size() != history.size();
        this.history = List.copyOf(entries);
        this.allyNames = allyNames;
        if (history.isEmpty()) {
            viewIndex = -1;
        } else if (grew || viewIndex < 0 || viewIndex >= history.size()) {
            viewIndex = history.size() - 1;
        }
        render();
    }

    private void show(int index) {
        if (index >= 0 && index < history.size()) {
            viewIndex = index;
            render();
        }
    }

    // ---- 檢查 / 外部查詢 ----
    public int getViewedTurn() { return viewIndex < 0 ? 0 : history.get(viewIndex).turn(); }
    public int getTurnCount() { return history.size(); }
    public String getHeaderText() { return subtitleLabel.getText(); }
    public String getLogText() { return pane.getText(); }
    public javax.swing.JButton getPrevButton() { return prevButton; }
    public javax.swing.JButton getNextButton() { return nextButton; }
    public JTextPane getTextPane() { return pane; }

    private void render() {
        prevButton.setEnabled(viewIndex > 0);
        nextButton.setEnabled(viewIndex >= 0 && viewIndex < history.size() - 1);
        pane.setText("");
        if (viewIndex < 0) {
            subtitleLabel.setText("尚無紀錄");
            return;
        }
        Entry entry = history.get(viewIndex);
        subtitleLabel.setText("第 " + entry.turn() + " 回合紀錄（共 " + history.get(history.size() - 1).turn() + " 回合）");
        List<String> lines = entry.lines();
        boolean first = true;
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            if (line.startsWith("[拼點]")) {
                startBlock(first);
                append(" 拼點 ", tagClash);
                append(line.substring("[拼點]".length()), bold);
            } else if (line.startsWith("[單方面攻擊]")) {
                startBlock(first);
                Matcher m = ATTACKER.matcher(line);
                boolean ally = m.find() && allyNames.test(m.group(1));
                append(" 單方面 ", ally ? tagAlly : tagEnemy);
                append(line.substring("[單方面攻擊]".length()), bold);
            } else if (line.startsWith("  ")) {
                append("\n" + line, base);
            } else {
                startBlock(first);
                append(line, bold);
            }
            first = false;
        }
        pane.setCaretPosition(0);
    }

    private void startBlock(boolean first) {
        if (!first) {
            append("\n\n", base);
        }
    }

    private void append(String text, Style style) {
        StyledDocument doc = pane.getStyledDocument();
        try {
            doc.insertString(doc.getLength(), text, style);
        } catch (BadLocationException ignored) {
            // 文件結尾插入不會發生
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
        g2.dispose();
    }
}
