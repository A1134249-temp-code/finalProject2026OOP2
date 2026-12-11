package gui.view;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;

/**
 * 單次交鋒特寫（狀態 B 左上）：滑鼠懸停在敵方骰子上時，放大呈現「我方骰子 VS 敵方骰子」的單次對決，
 * 並說明這次配置會變成拼點還是單方面攻擊。內容皆為快照，繪製時不碰 Model。
 */
class CloseUpPanel extends JPanel {

    private enum Mode { IDLE, MINE_ONLY, PREVIEW }

    private Mode mode = Mode.IDLE;

    private String leftTitle = "";
    private int leftSpeed;
    private List<String> leftLines = List.of();

    private String rightTitle = "";
    private int rightSpeed;
    private List<String> rightLines = List.of();

    private boolean clash;
    private String pill = "";
    private Color pillColor = Theme.GRAY_LIGHT;
    private String message = "";

    CloseUpPanel() {
        setOpaque(false);
        setPreferredSize(new Dimension(520, 250));
    }

    /** 尚未選手牌：只有空白外框。 */
    List<String> leftLines() {
        return leftLines;
    }

    void showIdle() {
        this.mode = Mode.IDLE;
        repaint();
    }

    /** 已選好手牌，但還沒懸停在敵方骰子上：只畫左側我方，右側留空框。 */
    void showMine(String title, int speed, List<String> lines) {
        this.mode = Mode.MINE_ONLY;
        this.leftTitle = title;
        this.leftSpeed = speed;
        this.leftLines = lines;
        repaint();
    }

    void showPreview(String leftTitle, int leftSpeed, List<String> leftLines,
                     String rightTitle, int rightSpeed, List<String> rightLines,
                     boolean clash, String pill, Color pillColor, String message) {
        this.mode = Mode.PREVIEW;
        this.leftTitle = leftTitle;
        this.leftSpeed = leftSpeed;
        this.leftLines = leftLines;
        this.rightTitle = rightTitle;
        this.rightSpeed = rightSpeed;
        this.rightLines = rightLines;
        this.clash = clash;
        this.pill = pill;
        this.pillColor = pillColor;
        this.message = message;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int w = getWidth();
        int h = getHeight();

        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(0, 0, w - 1, h - 1);
        g2.setFont(Theme.font(java.awt.Font.BOLD, 11f));
        g2.setColor(Theme.GRAY_DARK);
        g2.drawString("單次交鋒特寫", 12, 18);

        int messageHeight = 78;
        int boxTop = 28;
        int boxHeight = h - messageHeight - boxTop - 6;
        int centerWidth = 78;
        int margin = 14;
        int boxWidth = (w - 2 * margin - centerWidth) / 2;
        int rightX = w - margin - boxWidth;

        if (mode == Mode.IDLE) {
            g2.dispose();
            return;
        }

        drawBox(g2, margin, boxTop, boxWidth, boxHeight, leftTitle, leftSpeed, leftLines);

        if (mode == Mode.MINE_ONLY) {
            g2.setColor(Theme.GRAY_MID);
            g2.setStroke(Theme.dashed(1.2f));
            g2.drawRect(rightX, boxTop, boxWidth, boxHeight);
        } else {
            drawBox(g2, rightX, boxTop, boxWidth, boxHeight, rightTitle, rightSpeed, rightLines);
            drawSymbol(g2, clash ? "VS" : "→", margin + boxWidth, boxTop, centerWidth, boxHeight, Theme.INK);

            // 結果標籤 + 說明
            g2.setFont(Theme.font(java.awt.Font.BOLD, 11f));
            FontMetrics fm = g2.getFontMetrics();
            int pw = fm.stringWidth(pill) + 14;
            int py = h - messageHeight + 6;
            g2.setColor(pillColor);
            g2.fillRect(margin, py, pw, 17);
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(1f));
            g2.drawRect(margin, py, pw, 17);
            g2.setColor(Theme.readableOn(pillColor));
            g2.drawString(pill, margin + 7, py + (17 - fm.getHeight()) / 2 + fm.getAscent());

            g2.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
            drawWrapped(g2, message, margin, py + 24, w - 2 * margin, Theme.INK, 3);
        }
        g2.dispose();
    }

    private void drawBox(Graphics2D g2, int x, int y, int w, int h, String title, int speed, List<String> lines) {
        g2.setColor(Theme.BG);
        g2.fillRect(x, y, w, h);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(2f));
        g2.drawRect(x, y, w, h);

        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(x + 8, y + 8, 26, 26);
        g2.setFont(Theme.font(java.awt.Font.BOLD, 15f));
        FontMetrics fm = g2.getFontMetrics();
        String s = String.valueOf(speed);
        g2.drawString(s, x + 8 + (26 - fm.stringWidth(s)) / 2 + 1, y + 8 + (26 - fm.getHeight()) / 2 + fm.getAscent());

        g2.setFont(Theme.font(java.awt.Font.BOLD, 13f));
        fm = g2.getFontMetrics();
        g2.drawString(Theme.ellipsize(title, fm, w - 52), x + 42, y + 27);

        g2.setColor(Theme.GRAY_LIGHT);
        g2.setStroke(Theme.solid(1f));
        g2.drawLine(x + 8, y + 42, x + w - 8, y + 42);

        g2.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
        fm = g2.getFontMetrics();
        int ly = y + 60;
        for (int i = 0; i < lines.size() && ly < y + h - 4; i++) {
            g2.setColor(i == 0 ? Theme.INK : Theme.GRAY_DARK);
            g2.drawString(Theme.ellipsize(lines.get(i), fm, w - 16), x + 8, ly);
            ly += 16;
        }
    }

    private void drawSymbol(Graphics2D g2, String text, int x, int y, int w, int h, Color color) {
        g2.setFont(Theme.font(java.awt.Font.BOLD, 22f));
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(color);
        g2.drawString(text, x + (w - fm.stringWidth(text)) / 2, y + (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    private void drawCentered(Graphics2D g2, String text, int x, int y, int w, int h, Color color) {
        FontMetrics fm = g2.getFontMetrics();
        List<String> lines = Theme.wrap(text, fm, w - 16);
        int total = lines.size() * fm.getHeight();
        int ty = y + (h - total) / 2 + fm.getAscent();
        g2.setColor(color);
        for (String line : lines) {
            g2.drawString(line, x + (w - fm.stringWidth(line)) / 2, ty);
            ty += fm.getHeight();
        }
    }

    private void drawWrapped(Graphics2D g2, String text, int x, int y, int w, Color color, int maxLines) {
        FontMetrics fm = g2.getFontMetrics();
        List<String> lines = Theme.wrap(text, fm, w);
        g2.setColor(color);
        int ty = y + fm.getAscent();
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            g2.drawString(lines.get(i), x, ty);
            ty += fm.getHeight() + 1;
        }
    }
}
