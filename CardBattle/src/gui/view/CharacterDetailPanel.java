package gui.view;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.util.Locale;

/** 角色詳情資訊框：白底黑框，顯示名稱、數值、速度範圍、抗性，並顯示 Buff / Debuff（流血、強壯層數）。 */
class CharacterDetailPanel extends JPanel {

    CharacterDetailPanel(CharacterDetailData d) {
        setOpaque(true);
        setBackground(Theme.BG);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.INK, 2),
                BorderFactory.createEmptyBorder(18, 22, 16, 22)));
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setPreferredSize(new Dimension(400, 400));

        // 標題列：名稱 + 陣營
        JLabel name = label(d.name(), java.awt.Font.BOLD, 24f, Theme.INK);
        JLabel side = label(d.ally() ? "我方" : "敵方", java.awt.Font.PLAIN, 12f, Theme.GRAY_DARK);
        side.setHorizontalAlignment(SwingConstants.RIGHT);
        JPanel title = new JPanel(new BorderLayout());
        title.setOpaque(false);
        title.add(name, BorderLayout.WEST);
        title.add(side, BorderLayout.EAST);
        addRow(title);
        addGap(8);
        addRow(separator());
        addGap(10);

        // 基本數值
        JPanel stats = new JPanel(new GridLayout(0, 2, 8, 6));
        stats.setOpaque(false);
        addPair(stats, "HP", d.hp() + " / " + d.maxHp());
        addPair(stats, "Cost", d.cost() + " / " + d.maxCost());
        addPair(stats, "速度骰子", d.diceCount() + " 顆");
        addPair(stats, "速度範圍", d.speedMin() < 0 ? "—" : d.speedMin() + " ~ " + d.speedMax());
        addRow(stats);
        addGap(14);

        // 抗性
        addRow(sectionTitle("抗性（受傷倍率）"));
        addGap(6);
        JPanel resist = new JPanel(new GridLayout(0, 3, 8, 6));
        resist.setOpaque(false);
        addResistance(resist, "斬擊", d.slash());
        addResistance(resist, "突刺", d.pierce());
        addResistance(resist, "打擊", d.blunt());
        addRow(resist);
        addGap(14);

        // Buff / Debuff 預留空間
        addRow(sectionTitle("Buff / Debuff"));
        addGap(6);
        StringBuilder status = new StringBuilder();
        for (java.util.Map.Entry<entity.StatusType, Integer> e : d.statuses().entrySet()) {      // 本回合（所有狀態）
            status.append(status.length() > 0 ? "\n" : "").append(e.getKey().displayName()).append(' ')
                    .append(e.getValue()).append(" 層（").append(e.getKey().describe(e.getValue())).append("）");
        }
        for (java.util.Map.Entry<entity.StatusType, Integer> e : d.pendingStatuses().entrySet()) {   // 下回合才轉入
            status.append(status.length() > 0 ? "\n" : "").append("下回合").append(e.getKey().displayName())
                    .append(" +").append(e.getValue());
        }
        String statusText = status.length() == 0 ? "目前沒有任何狀態效果" : "<html>" + status.toString().replace("\n", "<br>") + "</html>";
        JLabel placeholder = label(statusText, java.awt.Font.PLAIN, 12f, status.length() == 0 ? Theme.GRAY_DARK : Theme.INK);
        placeholder.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel buffBox = new JPanel(new BorderLayout());
        buffBox.setOpaque(false);
        buffBox.setBorder(new DashedBorder(Theme.GRAY_MID, 10));
        buffBox.setPreferredSize(new Dimension(0, 56));
        buffBox.add(placeholder, BorderLayout.CENTER);
        addRow(buffBox);

        add(Box.createVerticalGlue());
    }

    private void addRow(JComponent c) {
        c.setAlignmentX(LEFT_ALIGNMENT);
        if (c instanceof JPanel || c instanceof JLabel) {
            c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c.getPreferredSize().height));
        }
        add(c);
    }

    private void addGap(int height) {
        add(Box.createVerticalStrut(height));
    }

    private void addPair(JPanel grid, String key, String value) {
        grid.add(label(key, java.awt.Font.PLAIN, 14f, Theme.GRAY_DARK));
        grid.add(label(value, java.awt.Font.BOLD, 14f, Theme.INK));
    }

    private void addResistance(JPanel grid, String type, double multiplier) {
        String note = multiplier == 0 ? "免疫" : multiplier < 1 ? "抗性" : multiplier > 1 ? "弱點" : "一般";
        grid.add(label(type, java.awt.Font.PLAIN, 14f, Theme.GRAY_DARK));
        grid.add(label(String.format(Locale.ROOT, "× %.2f", multiplier), java.awt.Font.BOLD, 14f, Theme.INK));
        grid.add(label(note, java.awt.Font.PLAIN, 13f, "一般".equals(note) ? Theme.GRAY_MID : Theme.INK));
    }

    private JLabel sectionTitle(String text) {
        return label(text, java.awt.Font.BOLD, 13f, Theme.INK);
    }

    private JComponent separator() {
        JPanel line = new JPanel();
        line.setBackground(Theme.INK);
        line.setMinimumSize(new Dimension(0, 1));       // 沒有設最小高度的話，BoxLayout 會把它撐成 10px
        line.setPreferredSize(new Dimension(0, 1));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        return line;
    }

    private JLabel label(String text, int style, float size, java.awt.Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(style, size));
        l.setForeground(color);
        return l;
    }
}
