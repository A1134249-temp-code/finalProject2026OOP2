package gui.view;

import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.function.Predicate;

/**
 * 時間軸上的一列：一組預期的「拼點」或「單方面攻擊」（線框風）。
 * 建構時拍快照，繪製時不碰 Model。
 *  - 左側色條：黃 = 拼點、藍 = 我方單方面攻擊、紅 = 敵方單方面攻擊
 *  - 虛線外框 + 「預覽」標籤 = 滑鼠懸停時假想的配置（尚未真的送出）
 *  - 粗黑框 + 「目前」標籤 = 正在配置的那顆骰子目前已有的行動
 */
class TimelineRowPanel extends JPanel {

    static final int HEIGHT = 46;

    private final int index;
    private final boolean clash;
    private final boolean ghost;
    private final boolean focus;
    private final Color kindColor;
    private boolean highlighted;          // 交鋒動畫正在結算這一列

    private final int leftSpeed;
    private final String leftTitle;
    private final String leftSub;
    private final boolean leftAlly;

    private final int rightSpeed;
    private final String rightTitle;
    private final String rightSub;
    private final boolean rightAlly;
    private final boolean reversed;        // 狀態 D 用：左右對調過（我方固定在左），單方面攻擊的箭頭要反向

    TimelineRowPanel(int index, TimelinePanel.Row row, Predicate<GameCharacter> isAlly, boolean focus) {
        this.index = index;
        this.clash = row.kind() == TimelinePanel.Kind.CLASH;
        this.ghost = row.ghost();
        this.focus = focus;

        SpeedDice l = row.left();
        SpeedDice r = row.right();
        this.leftSpeed = l.getSpeed();
        this.leftTitle = l.getOwner().getName() + " " + l.getLabel();
        this.leftSub = row.leftCard() != null ? row.leftCard().getName() : l.getEquippedCard().getName();
        this.leftAlly = isAlly.test(l.getOwner());

        this.rightSpeed = r.getSpeed();
        this.rightTitle = r.getOwner().getName() + " " + r.getLabel();
        this.rightAlly = isAlly.test(r.getOwner());
        this.reversed = false;
        if (clash) {
            this.rightSub = r.getEquippedCard().getName();
            this.kindColor = Theme.TL_CLASH;
        } else {
            this.rightSub = r.isLoaded() ? "未應戰" : "空載";
            this.kindColor = leftAlly ? Theme.TL_ALLY : Theme.TL_ENEMY;
        }

        setOpaque(false);
        setPreferredSize(new Dimension(520, HEIGHT));
        setMinimumSize(new Dimension(420, HEIGHT));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, HEIGHT));
    }

    /** 複製一列（快照的快照）：給狀態 D 當標題用，不碰 Model。 */
    TimelineRowPanel(TimelineRowPanel o) {
        this.index = o.index;
        this.clash = o.clash;
        this.ghost = false;
        this.focus = false;
        this.kindColor = o.kindColor;
        this.highlighted = true;
        // 狀態 D 固定「左我方、右敵方」：左邊是敵方、右邊是我方時整列左右對調
        boolean swap = !o.leftAlly && o.rightAlly;
        this.reversed = swap;
        this.leftSpeed = swap ? o.rightSpeed : o.leftSpeed;
        this.leftTitle = swap ? o.rightTitle : o.leftTitle;
        this.leftSub = swap ? o.rightSub : o.leftSub;
        this.leftAlly = swap ? o.rightAlly : o.leftAlly;
        this.rightSpeed = swap ? o.leftSpeed : o.rightSpeed;
        this.rightTitle = swap ? o.leftTitle : o.rightTitle;
        this.rightSub = swap ? o.leftSub : o.rightSub;
        this.rightAlly = swap ? o.leftAlly : o.rightAlly;
        setOpaque(false);
        setPreferredSize(new Dimension(640, HEIGHT));
    }

    /** 檢查用：左 / 右半邊是否為我方、中央符號。 */
    boolean isLeftAlly() { return leftAlly; }
    boolean isRightAlly() { return rightAlly; }
    String centerSymbol() { return clash ? "VS" : reversed ? "←" : "→"; }

    boolean isHighlighted() {
        return highlighted;
    }

    void setHighlighted(boolean highlighted) {
        if (this.highlighted != highlighted) {
            this.highlighted = highlighted;
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();
        int top = 2;
        int rowHeight = h - 5;

        // 外框（結算中的列：整列背景高亮 + 黑色粗框）
        g2.setColor(Theme.BG);
        g2.fillRect(0, top, w - 1, rowHeight);
        if (highlighted) {
            g2.setColor(Theme.withAlpha(Theme.HIGHLIGHT, 90));
            g2.fillRect(0, top, w - 1, rowHeight);
        }
        if (highlighted) {
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(2.5f));
        } else if (ghost) {
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.dashed(1.5f));
        } else if (focus) {
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(2.2f));
        } else {
            g2.setColor(Theme.GRAY_LIGHT);
            g2.setStroke(Theme.solid(1f));
        }
        g2.drawRect(0, top, w - 1, rowHeight);

        // 左側色條（黑色細框讓黃色在白底上也清楚）
        g2.setColor(kindColor);
        g2.fillRect(1, top + 1, 8, rowHeight - 1);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1f));
        g2.drawRect(1, top + 1, 8, rowHeight - 1);

        // 序號與標籤
        g2.setFont(Theme.font(java.awt.Font.BOLD, 11f));
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(Theme.GRAY_DARK);
        g2.drawString(String.valueOf(index), 16, (h - fm.getHeight()) / 2 + fm.getAscent());

        int cx = w / 2;
        int blockMax = cx - 52 - 34 - 34;

        int lx = 36;
        drawBadge(g2, lx, h, leftSpeed, leftAlly);
        drawBlockText(g2, lx + 34, h, leftTitle, leftSub, blockMax, false, 0);

        int rEdge = w - 14;
        drawBadge(g2, rEdge - 26, h, rightSpeed, rightAlly);
        drawBlockText(g2, 0, h, rightTitle, rightSub, blockMax, true, rEdge - 34);

        // 中央：符號 + 種類標籤
        g2.setFont(Theme.font(java.awt.Font.BOLD, 15f));
        fm = g2.getFontMetrics();
        String mid = centerSymbol();
        g2.setColor(Theme.INK);
        g2.drawString(mid, cx - fm.stringWidth(mid) / 2, h / 2);
        drawPill(g2, clash ? "拼點" : "單方面", kindColor, cx, h / 2 + 5);

        // 「預覽 / 目前」標籤放在中央符號的右側，避免和速度徽章重疊
        if (ghost) {
            drawPill(g2, "預覽", Theme.GRAY_LIGHT, cx + 50, h / 2 - 12);
        } else if (focus) {
            drawPill(g2, "目前", Theme.GRAY_LIGHT, cx + 50, h / 2 - 12);
        }
        g2.dispose();
    }

    /** 小標籤：以 centerX 為中心、topY 為上緣。 */
    private void drawPill(Graphics2D g2, String text, Color fill, int centerX, int topY) {
        g2.setFont(Theme.font(java.awt.Font.BOLD, 10f));
        FontMetrics fm = g2.getFontMetrics();
        int pw = fm.stringWidth(text) + 12;
        int ph = 15;
        int x = centerX - pw / 2;
        g2.setColor(fill);
        g2.fillRect(x, topY, pw, ph);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1f));
        g2.drawRect(x, topY, pw, ph);
        g2.setColor(Theme.readableOn(fill));
        g2.drawString(text, x + 6, topY + (ph - fm.getHeight()) / 2 + fm.getAscent());
    }

    /** 速度徽章：我方白底、敵方淺灰底，皆為黑框。 */
    private void drawBadge(Graphics2D g2, int x, int h, int speed, boolean ally) {
        int size = 26;
        int y = (h - size) / 2;
        g2.setColor(ally ? Theme.BG : Theme.GRAY_LIGHT);
        g2.fillRect(x, y, size, size);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(x, y, size, size);
        g2.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        FontMetrics fm = g2.getFontMetrics();
        String text = String.valueOf(speed);
        g2.drawString(text, x + (size - fm.stringWidth(text)) / 2 + 1, y + (size - fm.getHeight()) / 2 + fm.getAscent());
    }

    private void drawBlockText(Graphics2D g2, int xAnchor, int h, String title, String sub,
                               int maxWidth, boolean rightAligned, int rightEdge) {
        g2.setFont(Theme.font(java.awt.Font.BOLD, 13f));
        FontMetrics fm = g2.getFontMetrics();
        String t = Theme.ellipsize(title, fm, maxWidth);
        g2.setColor(Theme.INK);
        g2.drawString(t, rightAligned ? rightEdge - fm.stringWidth(t) : xAnchor, h / 2 - 3);

        g2.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        fm = g2.getFontMetrics();
        String s = Theme.ellipsize(sub, fm, maxWidth);
        g2.setColor(Theme.GRAY_DARK);
        g2.drawString(s, rightAligned ? rightEdge - fm.stringWidth(s) : xAnchor, h / 2 + 13);
    }
}
