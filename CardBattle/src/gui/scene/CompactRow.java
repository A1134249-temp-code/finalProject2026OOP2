package gui.scene;

import data.CardDef;
import gui.view.Theme;

import javax.swing.JComponent;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.StringJoiner;

/** 牌組裡的一列精簡卡牌：「名稱  Cost N  攻擊(斬擊)3~7 / …」；可點擊（用來移除）。card 為 null 表示空位（虛線框）。 */
public class CompactRow extends JComponent {

    public static final int HEIGHT = 30;

    private final CardDef card;
    private final String extra;
    private Runnable onClick;
    private boolean hot;

    public CompactRow(CardDef card, String extra) {
        this.card = card;
        this.extra = extra;
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hot = onClick != null;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hot = false;
                repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (onClick != null && javax.swing.SwingUtilities.isLeftMouseButton(e) && contains(e.getPoint())) {
                    onClick.run();
                }
            }
        });
    }

    public CompactRow onClick(Runnable r) {
        this.onClick = r;
        setCursor(Cursor.getPredefinedCursor(r == null ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
        return this;
    }

    public CardDef card() {
        return card;
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(300, HEIGHT);
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, HEIGHT);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();
        g2.setColor(hot ? Theme.GRAY_FAINT : Theme.BG);
        g2.fillRect(0, 0, w, h);
        if (card == null) {
            g2.setColor(Theme.GRAY_MID);
            g2.setStroke(Theme.dashed(1.2f));
            g2.drawRect(1, 1, w - 3, h - 3);
            g2.setFont(Theme.font(Font.PLAIN, 13f));
            g2.drawString("（空）", 10, (h + g2.getFontMetrics().getAscent()) / 2 - 2);
            g2.dispose();
            return;
        }
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.2f));
        g2.drawRect(1, 1, w - 3, h - 3);
        g2.setFont(Theme.font(Font.BOLD, 14f));
        FontMetrics fm = g2.getFontMetrics();
        int base = (h - fm.getHeight()) / 2 + fm.getAscent();
        String tail = marks(card) + (extra == null ? "" : " " + extra);
        String name = Theme.ellipsize(card.name(), fm, Math.max(30, 116 - fm.stringWidth(tail))) + tail;
        g2.drawString(name, 10, base);
        int x = 10 + 120;
        g2.setFont(Theme.font(Font.PLAIN, 13f));
        fm = g2.getFontMetrics();
        g2.setColor(Theme.GRAY_DARK);
        g2.drawString("Cost " + card.cost(), x, base);
        x += 56;
        StringJoiner sj = new StringJoiner(" / ");
        for (CardDef.DiceDef d : card.dice()) {
            sj.add(CardTile.diceText(d));
        }
        g2.drawString(Theme.ellipsize(sj.toString(), fm, w - x - 8), x, base);
        g2.dispose();
    }

    /** 只標示 ◆（有卡牌效果）/ ★（有骰子效果），全文在 CardTile。 */
    public static String marks(CardDef card) {
        return (card.hasCardEffects() ? " ◆" : "") + (card.hasDiceEffects() ? " ★" : "");
    }
}
