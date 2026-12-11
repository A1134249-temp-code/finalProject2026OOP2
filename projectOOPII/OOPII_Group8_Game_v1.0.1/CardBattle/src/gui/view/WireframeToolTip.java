package gui.view;

import javax.swing.JComponent;
import javax.swing.JToolTip;
import javax.swing.ToolTipManager;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * 線框風浮動提示：白底黑框，多行文字（以 \n 分行，第一行為標題）。
 * 滑鼠移開就消失。取代 Swing 預設的黃底提示框。
 */
class WireframeToolTip extends JToolTip {

    private static final int PAD_X = 10;
    private static final int PAD_Y = 7;
    private static final int LINE_HEIGHT = 18;

    WireframeToolTip(JComponent owner) {
        setComponent(owner);
        setOpaque(true);
        setBackground(Theme.BG);
        setBorder(null);
    }

    /** 讓提示「幾乎立刻」出現、不會自己消失（移開滑鼠才消失）。 */
    static void installDefaults() {
        ToolTipManager manager = ToolTipManager.sharedInstance();
        manager.setInitialDelay(0);
        manager.setReshowDelay(0);
        manager.setDismissDelay(Integer.MAX_VALUE);
    }

    private static volatile boolean armed;     // 檢查用：有提示框「可能正在顯示」（滑鼠停在有提示的骰子上）

    static void arm() {
        armed = true;
    }

    static boolean isArmed() {
        return armed;
    }

    /**
     * 無條件收掉目前顯示中的提示框（也重置 ToolTipManager 的內部狀態）。
     * 關閉 / 重新開啟 manager 會呼叫它的 hideTipWindow()，是公開 API 中唯一能強制隱藏的方式。
     */
    static void hideAll() {
        armed = false;
        ToolTipManager manager = ToolTipManager.sharedInstance();
        manager.setEnabled(false);
        manager.setEnabled(true);
    }

    /** 某段提示文字需要多大的框（供呼叫端決定要擺在元件的上方還是下方）。 */
    static Dimension sizeFor(Component c, String text) {
        FontMetrics bold = c.getFontMetrics(Theme.font(java.awt.Font.BOLD, 13f));
        FontMetrics plain = c.getFontMetrics(Theme.font(java.awt.Font.PLAIN, 12f));
        String[] lines = text.split("\n");
        int width = 0;
        for (int i = 0; i < lines.length; i++) {
            width = Math.max(width, (i == 0 ? bold : plain).stringWidth(lines[i]));
        }
        return new Dimension(width + 2 * PAD_X, lines.length * LINE_HEIGHT + 2 * PAD_Y);
    }

    @Override
    public Dimension getPreferredSize() {
        String text = getTipText();
        return text == null ? new Dimension(0, 0) : sizeFor(this, text);
    }

    @Override
    protected void paintComponent(Graphics g) {
        String text = getTipText();
        if (text == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();

        g2.setColor(Theme.BG);
        g2.fillRect(0, 0, w, h);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(0, 0, w - 1, h - 1);

        String[] lines = text.split("\n");
        int y = PAD_Y;
        for (int i = 0; i < lines.length; i++) {
            g2.setFont(Theme.font(i == 0 ? java.awt.Font.BOLD : java.awt.Font.PLAIN, i == 0 ? 13f : 12f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(i == 0 ? Theme.INK : Theme.TEXT);
            g2.drawString(lines[i], PAD_X, y + (LINE_HEIGHT - fm.getHeight()) / 2 + fm.getAscent());
            y += LINE_HEIGHT;
        }
        g2.dispose();
    }
}
