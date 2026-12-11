package gui.view;

import entity.Card;
import entity.CombatDice;

import javax.swing.JButton;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * 手牌按鈕（線框風）。左上角圓圈 = Cost，下方列出卡上每顆戰鬥骰子（◆ = 有卡牌效果、★ = 有骰子效果；全文在提示框）。
 * 不可用的牌（Cost 不足 / 已配置在別顆骰子上）以虛線灰字顯示，點擊無效。
 * 這裡不呼叫 setEnabled(false)，因為停用的元件在某些情況下不會收到右鍵事件。
 */
class HandCardButton extends JButton {

    static final int WIDTH = 124;
    static final int HEIGHT = 150;

    private final Card card;
    private final boolean usable;
    private final String status;
    private final String name;
    private final int cost;
    private final String[] diceLines;
    private boolean selectedLook;

    HandCardButton(Card card, boolean usable, String status) {
        this.card = card;
        this.usable = usable;
        this.status = status;
        this.name = EffectGlyphs.title(card);           // 有卡牌效果時標題前加 ◆
        this.cost = card.getCost();
        this.diceLines = card.getDice().stream().map(EffectGlyphs::diceLine).toArray(String[]::new);   // 骰子行保留 ★
        if (!card.getEffects().isEmpty() || card.hasDiceEffects()) {
            setToolTipText(String.join("\n", EffectGlyphs.fullText(card)));     // 手牌空間不足：效果全文放進提示框
        }

        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setFocusable(false);
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(usable ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    // ---- 浮動提示（線框風，往上展開，不擋住手牌列）----
    @Override
    public javax.swing.JToolTip createToolTip() {
        return new WireframeToolTip(this);
    }

    @Override
    public java.awt.Point getToolTipLocation(java.awt.event.MouseEvent event) {
        String text = getToolTipText();
        if (text == null) {
            return null;
        }
        Dimension size = WireframeToolTip.sizeFor(this, text);
        return new java.awt.Point((getWidth() - size.width) / 2, -size.height - 6);
    }

    String titleText() {
        return name;
    }

    Card getCard() {
        return card;
    }

    boolean isUsable() {
        return usable;
    }

    void setSelectedLook(boolean selected) {
        this.selectedLook = selected;
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(WIDTH, HEIGHT);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();
        boolean rollover = usable && getModel().isRollover();

        g2.setColor(rollover ? Theme.GRAY_FAINT : Theme.BG);
        g2.fillRect(0, 0, w - 1, h - 1);

        if (selectedLook) {
            g2.setColor(Theme.HIGHLIGHT);
            g2.setStroke(Theme.solid(3.5f));
            g2.drawRect(2, 2, w - 5, h - 5);
        } else if (usable) {
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(2f));
            g2.drawRect(1, 1, w - 3, h - 3);
        } else {
            g2.setColor(Theme.GRAY_MID);
            g2.setStroke(Theme.dashed(1.2f));
            g2.drawRect(0, 0, w - 1, h - 1);
        }

        java.awt.Color ink = usable ? Theme.INK : Theme.GRAY_DARK;

        // Cost 圓圈
        g2.setColor(ink);
        g2.setStroke(Theme.solid(1.6f));
        g2.drawOval(9, 9, 26, 26);
        g2.setFont(Theme.font(java.awt.Font.BOLD, 15f));
        FontMetrics fm = g2.getFontMetrics();
        String costText = String.valueOf(cost);
        g2.drawString(costText, 9 + (26 - fm.stringWidth(costText)) / 2, 9 + (26 - fm.getHeight()) / 2 + fm.getAscent());

        // 卡名
        g2.setFont(Theme.font(java.awt.Font.BOLD, 13f));
        fm = g2.getFontMetrics();
        g2.drawString(Theme.ellipsize(name, fm, w - 50), 42, 28);

        g2.setColor(Theme.GRAY_LIGHT);
        g2.setStroke(Theme.solid(1f));
        g2.drawLine(9, 44, w - 10, 44);

        // 戰鬥骰子
        g2.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
        fm = g2.getFontMetrics();
        g2.setColor(ink);
        int y = 64;
        for (String line : diceLines) {
            if (y > h - 30) {
                break;
            }
            g2.drawString(Theme.ellipsize(line, fm, w - 18), 9, y);
            y += 18;
        }

        // 狀態說明
        if (!status.isEmpty()) {       // 只在「不可用」時說明原因，不顯示操作提示
            g2.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
            fm = g2.getFontMetrics();
            g2.setColor(Theme.GRAY_DARK);
            g2.drawString(Theme.ellipsize(status, fm, w - 18), 9, h - 11);
        }
        g2.dispose();
    }
}
