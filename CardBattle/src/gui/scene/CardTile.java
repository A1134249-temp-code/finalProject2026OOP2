package gui.scene;

import data.CardDef;
import data.EffectRegistry;
import gui.resource.ResourceManager;
import gui.view.Theme;
import strategy.DamageType;

import javax.swing.ImageIcon;
import javax.swing.JComponent;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 一張卡牌的線框資訊：名稱、Cost、每顆戰鬥骰（屬性與點數範圍）、特效說明；有 iconPath 且圖檔存在才顯示圖示，否則只畫乾淨的框。
 * 可選擇性顯示右上角的「×N」張數徽章；可點擊（右鍵點擊另有 onRight）。
 */
public class CardTile extends JComponent {

    public static final int WIDTH = 210;
    public static final int ICON = 44;
    private static final int BODY_TOP = 62;      // 分隔線以下才是骰子資訊
    private static final int MAX_LINES = 6;      // 卡牌效果與骰子效果各占一行以上，需要 6 行

    private final CardDef card;
    private final Optional<ImageIcon> icon;
    private int badge = -1;
    private boolean dim;
    private boolean hot;
    private Runnable onClick;
    private final List<String> lines = new ArrayList<>();

    public CardTile(CardDef card) {
        this.card = card;
        // 圖示在建立時載入一次（同 CharacterIcon）：paintComponent 每次重畫都查檔案系統太浪費；畫面重新整理時會重建卡牌
        this.icon = card.iconPath() == null || card.iconPath().isBlank() ? Optional.empty()
                : ResourceManager.getInstance().getIcon(card.iconPath(), ICON, ICON);
        lines.addAll(describeLines(card));
        if (lines.size() > MAX_LINES || card.hasCardEffects() || card.hasDiceEffects()) {
            setToolTipText(tooltipHtml(card.name() + "（Cost " + card.cost() + "）", lines));   // 全文
        }
        setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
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

    public CardDef card() {
        return card;
    }

    public CardTile onClick(Runnable r) {
        this.onClick = r;
        setCursor(Cursor.getPredefinedCursor(r == null ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
        return this;
    }

    /** 右上角徽章，例如已放入牌組的張數；負數 = 不顯示。 */
    public CardTile badge(int n) {
        this.badge = n;
        repaint();
        return this;
    }

    public CardTile dim(boolean dim) {
        this.dim = dim;
        repaint();
        return this;
    }

    /**
     * 顯示格式（灰階，以符號與縮排區分）：
     * 「◆ 時機：效果」= 卡牌效果；骰子一行；「  - 時機：效果」= 該骰子的效果。只用 ASCII、◆、★（Big5 內的字元）。
     */
    public static List<String> describeLines(CardDef card) {
        List<String> out = new ArrayList<>();
        for (CardDef.EffectDef e : card.effects()) {
            out.add("◆ " + EffectRegistry.describe(e));
        }
        for (CardDef.DiceDef d : card.dice()) {
            out.add(diceText(d));
            for (CardDef.EffectDef e : d.effects()) {
                out.add("  - " + EffectRegistry.describe(e));
            }
        }
        return out;
    }

    static String tooltipHtml(String title, List<String> lines) {
        StringBuilder sb = new StringBuilder("<html><b>").append(escape(title)).append("</b>");
        for (String l : lines) {
            sb.append("<br>").append(escape(l).replace("  - ", "&nbsp;&nbsp;- "));
        }
        return sb.append("</html>").toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** 檢查用：卡片上顯示的說明行（未截斷前的全文）。 */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    public static String diceText(CardDef.DiceDef d) {
        String name = d.type() == DamageType.EVADE ? "閃避"
                : d.type().isDefense() ? "防禦" : "攻擊（" + d.type().getDisplayName() + "）";
        return (d.counter() ? "反擊 " : "") + name + " " + d.min() + "~" + d.max();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(WIDTH, BODY_TOP + MAX_LINES * 18 + 8);     // 固定高度：同一排的卡牌永遠對齊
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
        g2.setColor(hot ? Theme.GRAY_FAINT : Theme.BG);
        g2.fillRect(0, 0, w, h);
        g2.setColor(dim ? Theme.GRAY_MID : Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(1, 1, w - 3, h - 3);

        int textX = 10;
        if (icon.isPresent()) {
            icon.get().paintIcon(this, g2, 8, 8);
            textX = 8 + ICON + 8;
        }
        g2.setColor(dim ? Theme.GRAY_MID : Theme.INK);
        g2.setFont(Theme.font(Font.BOLD, 16f));
        FontMetrics fm = g2.getFontMetrics();
        int rightRoom = badge >= 0 ? 44 : 0;
        g2.drawString(Theme.ellipsize(card.name(), fm, w - textX - 54 - rightRoom), textX, 8 + fm.getAscent());

        // Cost 方框
        String cost = "Cost " + card.cost();
        g2.setFont(Theme.font(Font.PLAIN, 13f));
        FontMetrics cf = g2.getFontMetrics();
        g2.setColor(dim ? Theme.GRAY_MID : Theme.GRAY_DARK);
        g2.drawString(cost, textX, 8 + fm.getHeight() + cf.getAscent());

        if (badge >= 0) {
            String b = "×" + badge;
            g2.setFont(Theme.font(Font.BOLD, 14f));
            FontMetrics bf = g2.getFontMetrics();
            int bw = bf.stringWidth(b) + 12;
            int bx = w - bw - 8;
            g2.setColor(badge > 0 ? Theme.INK : Theme.BG);
            g2.fillRect(bx, 8, bw, 22);
            g2.setColor(badge > 0 ? Theme.BG : Theme.GRAY_MID);
            g2.setStroke(Theme.solid(1.2f));
            if (badge == 0) {
                g2.setColor(Theme.GRAY_MID);
                g2.drawRect(bx, 8, bw - 1, 21);
            }
            g2.drawString(b, bx + 6, 8 + (22 - bf.getHeight()) / 2 + bf.getAscent());
        }

        int y = BODY_TOP;
        g2.setColor(Theme.GRAY_LIGHT);
        g2.drawLine(8, y - 6, w - 9, y - 6);
        g2.setFont(Theme.font(Font.PLAIN, 13f));
        FontMetrics lf = g2.getFontMetrics();
        for (int i = 0; i < lines.size() && i < MAX_LINES; i++) {
            String line = lines.get(i);
            if (i == MAX_LINES - 1 && lines.size() > MAX_LINES) {
                line = "…（共 " + lines.size() + " 行，游標停留可看全文）";
            }
            boolean effect = line.startsWith("◆") || line.startsWith("  - ");
            g2.setColor(dim ? Theme.GRAY_MID : effect ? Theme.GRAY_DARK : Theme.INK);
            g2.drawString(Theme.ellipsize(line, lf, w - 20), 10, y + lf.getAscent());
            y += 18;
        }
        g2.dispose();
    }
}
