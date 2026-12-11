package gui.view;

import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * 交鋒動畫用的浮動 JLabel（由 ClashAnimator 動態生成與移除）。
 *  - 擲骰彈出：白底黑框的 "[ 5 ]"（勝方框較粗）
 *  - 傷害跳字：紅色 "-5"，沒有外框
 *  - 回合結算提示：置中的大框文字
 * 可調整透明度（淡出）。contains() 一律回傳 false，所以不會擋住底下元件的滑鼠事件。
 */
class FloatingLabel extends JLabel {

    private enum Kind { POPUP, DAMAGE, BANNER }

    private final Kind kind;
    private final boolean emphasized;
    private float alpha = 1f;

    private FloatingLabel(String text, Kind kind, boolean emphasized, float fontSize, int padX, int padY) {
        super(text, SwingConstants.CENTER);
        this.kind = kind;
        this.emphasized = emphasized;
        setOpaque(false);
        setFont(Theme.font(java.awt.Font.BOLD, fontSize));
        FontMetrics fm = getFontMetrics(getFont());
        setSize(fm.stringWidth(text) + 2 * padX, fm.getHeight() + 2 * padY);
    }

    /** 擲骰彈出：例如 "[ 5 ]"。 */
    static FloatingLabel popup(int roll, boolean emphasized) {
        return new FloatingLabel("[ " + roll + " ]", Kind.POPUP, emphasized, 20f, 12, 4);
    }

    /** 傷害跳字：例如 "-5"（傷害為 0 時顯示灰色 "0"）。 */
    static FloatingLabel damage(int amount) {
        return new FloatingLabel(amount > 0 ? "-" + amount : "0", Kind.DAMAGE, amount > 0, 28f, 4, 2);
    }

    /** 文字跳字：例如 "閃避"、"流血 -4"（紅色 = 強調）。 */
    static FloatingLabel text(String text, boolean emphasized) {
        return new FloatingLabel(text, Kind.DAMAGE, emphasized, 24f, 4, 2);
    }

    /** 置中的提示橫幅，例如 "回合結算中..."。 */
    static FloatingLabel banner(String text) {
        return new FloatingLabel(text, Kind.BANNER, true, 26f, 36, 14);
    }

    void setAlpha(float alpha) {
        this.alpha = Math.max(0f, Math.min(1f, alpha));
        repaint();
    }

    /** 以中心點定位。 */
    void setCenter(int centerX, int centerY) {
        setLocation(centerX - getWidth() / 2, centerY - getHeight() / 2);
    }

    @Override
    public boolean contains(int x, int y) {
        return false;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setComposite(AlphaComposite.SrcOver.derive(alpha));
        int w = getWidth();
        int h = getHeight();

        Color textColor = Theme.INK;
        if (kind == Kind.POPUP || kind == Kind.BANNER) {
            g2.setColor(Theme.BG);
            g2.fillRect(0, 0, w, h);
            g2.setColor(emphasized ? Theme.INK : Theme.GRAY_MID);
            g2.setStroke(Theme.solid(emphasized ? 3f : 1.5f));
            g2.drawRect(1, 1, w - 3, h - 3);
            textColor = emphasized ? Theme.INK : Theme.GRAY_DARK;
        } else {
            textColor = emphasized ? Theme.TL_ENEMY : Theme.GRAY_DARK;
        }

        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(textColor);
        g2.drawString(getText(), (w - fm.stringWidth(getText())) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
        g2.dispose();
    }
}
