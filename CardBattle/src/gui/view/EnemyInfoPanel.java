package gui.view;

import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.Box;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;

/** 敵方資訊（狀態 B 右上）：列出每個敵方角色的名稱、HP 與速度骰子；骰子可懸停預覽、點擊指定為目標。 */
class EnemyInfoPanel extends JPanel {

    interface Handler {
        void onDiceClicked(SpeedDice die);

        void onDiceHover(SpeedDice die, boolean entered);
    }

    private final JPanel content = new JPanel();
    private Handler handler;
    private final java.util.List<SpeedDiceButton> diceButtons = new java.util.ArrayList<>();
    private final java.util.List<String> resistanceTexts = new java.util.ArrayList<>();

    EnemyInfoPanel() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        JLabel title = new JLabel("敵方資訊");
        title.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        title.setForeground(Theme.TEXT);
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(title, BorderLayout.WEST);

        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        JScrollPane scroll = new JScrollPane(content,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(null);
        FlatScrollBarUI.apply(scroll);

        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
    }

    void setHandler(Handler handler) {
        this.handler = handler;
    }

    /** 重新讀取敵方角色（在 EDT、Model 暫停時呼叫）。 */
    void rebuild(List<GameCharacter> enemies) {
        content.removeAll();
        diceButtons.clear();
        resistanceTexts.clear();
        for (GameCharacter enemy : enemies) {
            JLabel name = new JLabel(enemy.isAlive() ? enemy.getName() : enemy.getName() + "（已倒下）");
            name.setFont(Theme.font(java.awt.Font.BOLD, 13f));
            name.setForeground(enemy.isAlive() ? Theme.TEXT : Theme.GRAY_DARK);
            name.setPreferredSize(new Dimension(86, 20));

            HpBar hp = new HpBar();
            hp.setValues(enemy.getHp(), enemy.getMaxHp());
            hp.setPreferredSize(new Dimension(170, 18));

            JPanel head = new JPanel(new BorderLayout(10, 0));
            head.setOpaque(false);
            head.add(name, BorderLayout.WEST);
            head.add(hp, BorderLayout.CENTER);
            head.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
            head.setAlignmentX(LEFT_ALIGNMENT);
            content.add(head);

            if (enemy.isAlive()) {
                String resText = String.format("抗性倍率：斬擊 ×%s　突刺 ×%s　打擊 ×%s",
                        fmt(enemy.getResistance(strategy.DamageType.SLASH)),
                        fmt(enemy.getResistance(strategy.DamageType.PIERCE)),
                        fmt(enemy.getResistance(strategy.DamageType.BLUNT)));
                resistanceTexts.add(resText);
                JLabel res = new JLabel(resText);
                res.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
                res.setForeground(Theme.GRAY_DARK);
                res.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
                res.setAlignmentX(LEFT_ALIGNMENT);
                content.add(res);
                JPanel diceRow = new JPanel();
                diceRow.setOpaque(false);
                diceRow.setLayout(new BoxLayout(diceRow, BoxLayout.X_AXIS));
                diceRow.setAlignmentX(LEFT_ALIGNMENT);
                for (SpeedDice die : enemy.getSpeedDice()) {
                    SpeedDiceButton button = new SpeedDiceButton(die, false);
                    diceButtons.add(button);
                    button.addActionListener(e -> {
                        if (handler != null) {
                            handler.onDiceClicked(die);
                        }
                    });
                    button.setHoverListener(entered -> {
                        if (handler != null) {
                            handler.onDiceHover(die, entered);
                        }
                    });
                    if (diceRow.getComponentCount() > 0) {
                        diceRow.add(Box.createHorizontalStrut(6));
                    }
                    diceRow.add(button);
                }
                content.add(Box.createVerticalStrut(6));
                content.add(diceRow);
            }
            content.add(Box.createVerticalStrut(14));
        }
        content.add(Box.createVerticalGlue());
        content.revalidate();
        content.repaint();
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.format("%.1f", v) : String.valueOf(v);
    }

    List<String> resistanceTexts() {
        return java.util.List.copyOf(resistanceTexts);
    }

    SpeedDiceButton.Hint hintOf(SpeedDice die) {
        for (SpeedDiceButton b : diceButtons) {
            if (b.getDie() == die) {
                return b.getHint();
            }
        }
        return SpeedDiceButton.Hint.NONE;
    }

    /** 懸停預覽：target 為 null = 清除。 */
    void setPreview(SpeedDice target, boolean clash) {
        for (SpeedDiceButton b : diceButtons) {
            b.setHint(b.getDie() == target
                    ? (clash ? SpeedDiceButton.Hint.PREVIEW_CLASH : SpeedDiceButton.Hint.PREVIEW_SINGLE)
                    : SpeedDiceButton.Hint.NONE);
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
