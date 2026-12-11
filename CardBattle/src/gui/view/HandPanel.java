package gui.view;

import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.Box;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 手牌區（狀態 B 底層）：橫向展開被選中角色的手牌。 */
class HandPanel extends JPanel {

    private final JLabel titleLabel = new JLabel("手牌");
    private final JLabel hintLabel = new JLabel("");
    private final JPanel row = new JPanel();
    private final List<HandCardButton> buttons = new ArrayList<>();
    private Consumer<Card> onCardClicked = c -> { };

    HandPanel() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        titleLabel.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        titleLabel.setForeground(Theme.TEXT);
        hintLabel.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        hintLabel.setForeground(Theme.GRAY_DARK);
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.WEST);
        header.add(hintLabel, BorderLayout.EAST);

        row.setOpaque(false);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        JScrollPane scroll = new JScrollPane(row,
                JScrollPane.VERTICAL_SCROLLBAR_NEVER, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setBorder(null);
        FlatScrollBarUI.apply(scroll);

        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
    }

    void setOnCardClicked(Consumer<Card> handler) {
        this.onCardClicked = handler;
    }

    /** 重新讀取手牌與可用狀態（在 EDT、Model 暫停時呼叫）。 */
    void rebuild(GameCharacter owner, SpeedDice die) {
        titleLabel.setText("手牌 — " + owner.getName());
        int reserved = owner.equippedCost();
        hintLabel.setText("Cost " + owner.getCost() + "/" + owner.getMaxCost()
                + (reserved > 0 ? "（已預約 " + reserved + "）" : ""));

        row.removeAll();
        buttons.clear();
        List<Card> hand = owner.getHand();
        if (hand.isEmpty()) {
            JLabel empty = new JLabel("沒有手牌");
            empty.setFont(Theme.font(java.awt.Font.PLAIN, 13f));
            empty.setForeground(Theme.GRAY_DARK);
            row.add(empty);
        }
        // 這顆骰子目前已佔用的 Cost 在重新配置時會被釋放，所以不算進「已預約」
        int committedByOthers = reserved - (die.isLoaded() ? die.getEquippedCard().getCost() : 0);
        for (Card card : hand) {
            SpeedDice holder = owner.findDiceHolding(card);
            boolean affordable = committedByOthers + card.getCost() <= owner.getCost();
            boolean usable = (holder == null || holder == die) && affordable;
            String status;
            if (holder == die) {
                status = "目前配置於此骰";
            } else if (holder != null) {
                status = "已配置於 " + holder.getLabel();
            } else if (!affordable) {
                status = "Cost 不足";
            } else {
                status = "";
            }

            HandCardButton button = new HandCardButton(card, usable, status);
            button.addActionListener(e -> {
                if (button.isUsable()) {
                    onCardClicked.accept(card);
                }
            });
            if (!buttons.isEmpty()) {
                row.add(Box.createHorizontalStrut(10));
            }
            buttons.add(button);
            row.add(button);
        }
        row.add(Box.createHorizontalGlue());
        row.revalidate();
        row.repaint();
    }

    /** 檢查用：每張手牌按鈕的（卡名, 標題, 提示框全文）。 */
    List<String[]> describeButtons() {
        List<String[]> out = new ArrayList<>();
        for (HandCardButton b : buttons) {
            out.add(new String[]{b.getCard().getName(), b.titleText(), b.getToolTipText() == null ? "" : b.getToolTipText()});
        }
        return out;
    }

    void setSelected(Card selected) {
        for (HandCardButton b : buttons) {
            b.setSelectedLook(b.getCard() == selected);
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
