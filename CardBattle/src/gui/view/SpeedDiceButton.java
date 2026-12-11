package gui.view;

import entity.CombatDice;
import entity.SpeedDice;

import javax.swing.JButton;
import javax.swing.JToolTip;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;

/**
 * 速度骰子按鈕（線框風、自訂繪製）。
 *
 * 兩種版型：
 *  - 極簡版 (compact)：狀態 A 使用，只顯示速度數字。
 *  - 詳細版：狀態 B 的敵方資訊使用，另外顯示骰子編號、卡名與指向目標。
 * 邊框用來辨識是否裝載：空載 = 灰色虛線細框；已配置 = 黑色實線粗框。
 * 游標懸停在「已裝載」的骰子上時，會浮出卡牌詳情與指向目標；移開即消失。
 *
 * 建構時就把需要顯示的資料「拍成快照」，繪製時不再讀取 Model，
 * 因此戰鬥執行緒在改動 Model 的期間，重繪也不會讀到一半的資料。
 */
public class SpeedDiceButton extends JButton {

    /** 骰子本體外圍預留的空間：外層提示框畫在這裡，和骰子自己的邊框隔出留白。 */
    public static final int MARGIN = 5;
    public static final int WIDTH = 82 + 2 * MARGIN;
    public static final int HEIGHT = 64 + 2 * MARGIN;
    public static final int COMPACT_SIZE = 56 + 2 * MARGIN;

    private final SpeedDice die;
    private final boolean ally;
    private final boolean compact;
    private final String label;
    private final int speed;
    private final boolean loaded;
    private final String cardName;
    private final String targetText;
    private boolean selectedLook;
    private Hint hint = Hint.NONE;
    private boolean dimmed;
    private int badge;                      // 被幾顆我方骰子鎖定（>= 2 時在右下角顯示「×n」）

    /**
     * 純灰階的外框提示（全部畫在骰子外圈，先用白色蓋掉原本的外框再畫提示框）：
     * 懸停 = 虛線、鎖定檢視 = 實線；拼點 = 深黑色粗框、單方面 = 淺灰色框、被檢視的敵方骰 = 中灰（懸停）/ 黑（鎖定）。
     * 狀態 B 的預覽：將會拼點 = 深黑色粗實線、將會單方面攻擊 = 淺灰色虛線。
     */
    public enum Hint {
        NONE(null, 0, false),
        FOCUS_HOVER(Theme.GRAY_DARK, 2f, true),
        CLASH_HOVER(Theme.INK, 3f, true),
        SINGLE_HOVER(Theme.GRAY_MID, 2f, true),
        FOCUS_LOCK(Theme.INK, 2f, false),
        CLASH_LOCK(Theme.INK, 3f, false),
        SINGLE_LOCK(Theme.GRAY_MID, 2f, false),
        PREVIEW_CLASH(Theme.INK, 3f, false),
        PREVIEW_SINGLE(Theme.GRAY_MID, 2f, true);

        final java.awt.Color color;
        final float width;
        final boolean dashed;

        Hint(java.awt.Color color, float width, boolean dashed) {
            this.color = color;
            this.width = width;
            this.dashed = dashed;
        }

        public boolean isDashed() { return dashed; }
        public float strokeWidth() { return width; }
        public java.awt.Color color() { return color; }
    }

    public void setHint(Hint hint) {
        Hint h = hint == null ? Hint.NONE : hint;
        if (h != this.hint) {
            this.hint = h;
            repaint();
        }
    }

    public Hint getHint() {
        return hint;
    }

    public void setBadge(int count) {
        if (count != badge) {
            badge = count;
            repaint();
        }
    }

    public int getBadge() {
        return badge;
    }

    /** 淡化：與目前懸停 / 鎖定的指向無關的骰子，內框與數字改為極淺灰。 */
    public void setDimmed(boolean dimmed) {
        if (dimmed != this.dimmed) {
            this.dimmed = dimmed;
            repaint();
        }
    }

    public boolean isDimmed() {
        return dimmed;
    }

    /** 骰子本體（內框）在元件內的範圍，提示外框一定在它的外側、不與它重疊。 */
    public java.awt.Rectangle bodyBounds() {
        return new java.awt.Rectangle(MARGIN, MARGIN, getWidth() - 2 * MARGIN, getHeight() - 2 * MARGIN);
    }

    public SpeedDiceButton(SpeedDice die, boolean ally) {
        this(die, ally, false);
    }

    public SpeedDiceButton(SpeedDice die, boolean ally, boolean compact) {
        this.die = die;
        this.ally = ally;
        this.compact = compact;
        this.label = die.getLabel();
        this.speed = die.getSpeed();
        this.loaded = die.isLoaded();
        this.cardName = loaded ? die.getEquippedCard().getName() : "";
        SpeedDice target = die.getTargetDice();
        this.targetText = (!loaded || target == null) ? ""
                : "→ " + target.getOwner().getName() + " " + target.getLabel();

        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setFocusable(false);            // 讓空白鍵永遠交給全域的 KeyBinding
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setToolTipText(buildTip());     // 空載時為 null = 不顯示提示
    }

    /** 懸停提示內容：骰子 / 卡牌（含每顆戰鬥骰子）/ 指向目標。空載的骰子沒有提示。 */
    private String buildTip() {
        if (!loaded) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(die.getFullLabel()).append("  速度 ").append(speed).append('\n');
        sb.append(String.join("\n", EffectGlyphs.fullText(die.getEquippedCard())));      // 卡名 + 效果全文
        if (!compact) {                 // 狀態 A 的極簡骰子不寫指向（代號 P1 / E2 不直觀），改看懸停 / 鎖定的外框
            SpeedDice target = die.getTargetDice();
            sb.append("\n指向：").append(target == null ? "無" : target.getFullLabel());
        }
        return sb.toString();
    }

    public SpeedDice getDie() {
        return die;
    }

    /** 以藍色粗框標示「目前正在操作的骰子」。 */
    public void setSelectedLook(boolean selected) {
        this.selectedLook = selected;
        repaint();
    }

    /** 滑鼠進入 / 離開時回呼（true = 進入）。 */
    public void setHoverListener(Consumer<Boolean> listener) {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                listener.accept(true);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                listener.accept(false);
            }
        });
    }

    // ---- 浮動提示：線框風，我方骰子往上展開、敵方骰子往下展開（避免擋住角色圖示） ----
    @Override
    public JToolTip createToolTip() {
        return new WireframeToolTip(this);
    }

    @Override
    public Point getToolTipLocation(MouseEvent event) {
        String text = getToolTipText();
        if (text == null) {
            return null;
        }
        Dimension size = WireframeToolTip.sizeFor(this, text);
        int x = (getWidth() - size.width) / 2;
        int y = ally ? -size.height - 6 : getHeight() + 6;
        return new Point(x, y);
    }

    @Override
    public Dimension getPreferredSize() {
        return compact ? new Dimension(COMPACT_SIZE, COMPACT_SIZE) : new Dimension(WIDTH, HEIGHT);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    private static final java.awt.Color DIM = new java.awt.Color(0xCCCCCC);

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();
        drawHint(g2, w, h);                                  // 外層提示框（在骰子本體之外）

        g2.translate(MARGIN, MARGIN);                        // 以下都畫在「骰子本體」座標內
        int iw = w - 2 * MARGIN;
        int ih = h - 2 * MARGIN;
        boolean rollover = getModel().isRollover();
        g2.setColor(rollover && !dimmed ? Theme.GRAY_FAINT : Theme.BG);
        g2.fillRect(0, 0, iw, ih);
        drawFrame(g2, iw, ih);
        if (compact) {
            drawCompact(g2, iw, ih);
        } else {
            drawDetailed(g2, iw, ih);
        }
        drawBadge(g2, iw, ih);
        g2.dispose();
    }

    /** 邊框：已配置 = 黑色實線粗框；空載 = 灰色虛線細框；操作中 = 藍色粗框。 */
    private void drawFrame(Graphics2D g2, int w, int h) {
        if (selectedLook) {
            g2.setColor(Theme.HIGHLIGHT);
            g2.setStroke(Theme.solid(3f));
            g2.drawRect(1, 1, w - 3, h - 3);
        } else if (loaded) {
            g2.setColor(dimmed ? DIM : Theme.INK);
            g2.setStroke(Theme.solid(3f));
            g2.drawRect(1, 1, w - 3, h - 3);
        } else {
            g2.setColor(dimmed ? DIM : Theme.GRAY_MID);
            g2.setStroke(Theme.dashed(1.5f));
            g2.drawRect(0, 0, w - 1, h - 1);
        }
    }

    /** 外層提示框：貼著元件最外緣（與骰子內框之間留 2px 左右的空白），懸停 = 虛線、鎖定 = 實線。 */
    private void drawHint(Graphics2D g2, int w, int h) {
        if (hint == Hint.NONE) {
            return;
        }
        float t = hint.width;
        g2.setColor(hint.color);
        g2.setStroke(hint.dashed ? Theme.dashed(t) : Theme.solid(t));
        g2.draw(new java.awt.geom.Rectangle2D.Float(t / 2f, t / 2f, w - t, h - t));
    }

    private void drawBadge(Graphics2D g2, int w, int h) {
        if (badge >= 2) {
            g2.setFont(Theme.font(java.awt.Font.BOLD, 11f));
            FontMetrics fm = g2.getFontMetrics();
            String text = "×" + badge;
            g2.setColor(dimmed ? DIM : Theme.INK);
            g2.drawString(text, w - fm.stringWidth(text) - 5, h - 6);
        }
    }

    /** 極簡版：只有置中的速度數字。 */
    private void drawCompact(Graphics2D g2, int w, int h) {
        g2.setFont(Theme.font(java.awt.Font.BOLD, 24f));
        FontMetrics fm = g2.getFontMetrics();
        String text = String.valueOf(speed);
        g2.setColor(dimmed ? DIM : loaded ? Theme.INK : Theme.GRAY_DARK);
        g2.drawString(text, (w - fm.stringWidth(text)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    private void drawDetailed(Graphics2D g2, int w, int h) {
        int box = 24;
        g2.setColor(dimmed ? DIM : loaded ? Theme.INK : Theme.GRAY_MID);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(7, 7, box, box);
        g2.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        FontMetrics fm = g2.getFontMetrics();
        String speedText = String.valueOf(speed);
        g2.setColor(dimmed ? DIM : loaded ? Theme.INK : Theme.GRAY_DARK);
        g2.drawString(speedText, 7 + (box - fm.stringWidth(speedText)) / 2,
                7 + (box - fm.getHeight()) / 2 + fm.getAscent());

        g2.setFont(Theme.font(java.awt.Font.BOLD, 13f));
        fm = g2.getFontMetrics();
        g2.setColor(dimmed ? DIM : Theme.INK);
        g2.drawString(label, 7 + box + 6, 7 + (box - fm.getHeight()) / 2 + fm.getAscent());

        g2.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        fm = g2.getFontMetrics();
        g2.setColor(dimmed ? DIM : loaded ? Theme.INK : Theme.GRAY_DARK);
        g2.drawString(Theme.ellipsize(loaded ? cardName : "空載", fm, w - 14), 7, 46);

        if (!targetText.isEmpty()) {
            g2.setFont(Theme.font(java.awt.Font.PLAIN, 10f));
            fm = g2.getFontMetrics();
            g2.setColor(dimmed ? DIM : Theme.GRAY_DARK);
            g2.drawString(Theme.ellipsize(targetText, fm, w - 14), 7, 59);
        }
    }
}
