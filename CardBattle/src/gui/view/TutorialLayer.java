package gui.view;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 新手教學的提示層：鋪滿戰鬥畫面的透明圖層（在動畫層之上、詳情覆蓋層之下）。
 *  - 用藍色粗框標出「現在該看 / 該點的地方」；
 *  - 旁邊放一個說明框（文字 + 按鈕），自動避開被框起來的區域。
 * 圖層本身沒有滑鼠監聽，所以點擊會穿透到底下的遊戲畫面；只有說明框會接住滑鼠。
 */
public class TutorialLayer extends JComponent {

    /** 說明框上的一顆按鈕。 */
    public record Action(String text, Runnable run) {
    }

    private static final int MARGIN = 14;
    private static final int PAD = 6;               // 標示框比目標大一圈

    private final JPanel box = new JPanel(new BorderLayout(0, 10));
    private final JLabel text = new JLabel();
    private final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    private Supplier<List<Component>> targets = List::of;
    private Supplier<List<Component>> avoid = List::of;
    private String plainText = "";

    public TutorialLayer() {
        setLayout(null);
        setOpaque(false);
        box.setBackground(Theme.BG);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.HIGHLIGHT, 3),
                BorderFactory.createEmptyBorder(12, 14, 10, 14)));
        text.setFont(Theme.font(Font.PLAIN, 14f));
        text.setForeground(Theme.TEXT);
        buttons.setOpaque(false);
        box.add(text, BorderLayout.CENTER);
        box.add(buttons, BorderLayout.SOUTH);
        box.addMouseListener(new MouseAdapter() { });      // 接住說明框上的點擊，不要穿透到底下的骰子
        box.setVisible(false);
        add(box);
    }

    /**
     * 顯示一則提示。html = 說明內文（可用 &lt;b&gt;、&lt;br&gt;）；targets = 要框起來的元件（每次重畫都重新取，空 = 不框）；
     * actions = 說明框下方的按鈕（可為空，例如「等玩家自己點」的步驟）。
     */
    public void show(String html, Supplier<List<Component>> targets, List<Action> actions) {
        this.targets = targets == null ? List::of : targets;
        this.plainText = html.replaceAll("<[^>]+>", "");
        text.setText("<html><div style='width:300px'>" + html + "</div></html>");
        buttons.removeAll();
        for (Action a : actions) {
            CornerButton b = new CornerButton("[" + a.text() + "]");
            b.addActionListener(e -> a.run().run());
            buttons.add(b);
        }
        buttons.setVisible(!actions.isEmpty());
        box.setVisible(true);
        refresh();
    }

    /** 說明框盡量不要蓋住的元件（每次排版都重新取）；放不開時選蓋住最少的位置。 */
    public void setAvoid(Supplier<List<Component>> avoid) {
        this.avoid = avoid == null ? List::of : avoid;
    }

    public void hideGuide() {
        box.setVisible(false);
        targets = List::of;
        plainText = "";
        repaint();
    }

    /** 目標元件可能剛重建或換位置：重新排版與重畫。 */
    public void refresh() {
        revalidate();
        repaint();
    }

    // ---- 檢查用 ----
    public boolean isGuideVisible() {
        return box.isVisible();
    }

    /** 目前說明的純文字（去掉 HTML 標籤）。 */
    public String guideText() {
        return plainText;
    }

    /** 目前說明框上的按鈕文字。 */
    public List<String> guideButtons() {
        List<String> out = new ArrayList<>();
        for (Component c : buttons.getComponents()) {
            if (c instanceof CornerButton b) {
                out.add(b.getText());
            }
        }
        return out;
    }

    /** 等同按下說明框上的某顆按鈕（文字不含中括號）。 */
    public boolean clickGuideButton(String label) {
        for (Component c : buttons.getComponents()) {
            if (c instanceof CornerButton b && b.getText().equals("[" + label + "]")) {
                b.doClick(0);
                return true;
            }
        }
        return false;
    }

    /** 被框起來的範圍（座標相對於這個圖層）；沒有目標時為 null。 */
    public Rectangle highlightBounds() {
        Rectangle r = null;
        for (Rectangle b : boundsOf(targets.get())) {
            r = r == null ? b : r.union(b);
        }
        if (r != null) {
            r.grow(PAD, PAD);
        }
        return r;
    }

    /** 可見元件在這個圖層上的範圍。 */
    private List<Rectangle> boundsOf(List<Component> components) {
        List<Rectangle> out = new ArrayList<>();
        for (Component c : components) {
            if (c != null && c.getParent() != null && c.getWidth() > 0 && visibleUpTo(c)) {
                out.add(SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), this));
            }
        }
        return out;
    }

    /** 元件與它所有上層都可見（CardLayout 隱藏的頁面不算）。 */
    private boolean visibleUpTo(Component c) {
        for (Component p = c; p != null && p != getParent(); p = p.getParent()) {
            if (!p.isVisible()) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    @Override
    public void doLayout() {
        placeBox(highlightBounds());
    }

    /**
     * 說明框依序試放在目標的下方 / 右邊 / 左邊 / 上方（上方常常是角色頭像與血條，所以排最後），
     * 放不下或會蓋到目標就改放角落。
     */
    private void placeBox(Rectangle target) {
        if (!box.isVisible()) {
            return;
        }
        Dimension d = box.getPreferredSize();
        int w = getWidth();
        int h = getHeight();
        List<Rectangle> candidates = new ArrayList<>();
        if (target != null) {
            int cx = target.x + target.width / 2 - d.width / 2;
            int cy = target.y + target.height / 2 - d.height / 2;
            candidates.add(new Rectangle(cx, target.y + target.height + MARGIN, d.width, d.height));
            candidates.add(new Rectangle(target.x + target.width + MARGIN, cy, d.width, d.height));
            candidates.add(new Rectangle(target.x - MARGIN - d.width, cy, d.width, d.height));
            candidates.add(new Rectangle(cx, target.y - MARGIN - d.height, d.width, d.height));
        }
        candidates.add(new Rectangle(MARGIN, MARGIN, d.width, d.height));
        candidates.add(new Rectangle(w - MARGIN - d.width, MARGIN, d.width, d.height));
        candidates.add(new Rectangle(MARGIN, h - MARGIN - d.height, d.width, d.height));
        candidates.add(new Rectangle(w - MARGIN - d.width, h - MARGIN - d.height, d.width, d.height));
        List<Rectangle> keep = boundsOf(avoid.get());
        Rectangle pick = candidates.get(candidates.size() - 1);
        long best = Long.MAX_VALUE;
        for (Rectangle c : candidates) {
            // 超出畫面就往內推；推完會蓋到目標的話換下一個位置。
            // 不蓋到目標的位置裡，取第一個完全不蓋到「盡量別蓋」區塊的；都會蓋到就取蓋住面積最小的
            c.x = Math.max(MARGIN, Math.min(c.x, w - MARGIN - c.width));
            c.y = Math.max(MARGIN, Math.min(c.y, h - MARGIN - c.height));
            if (target != null && c.intersects(target)) {
                continue;
            }
            long covered = 0;
            for (Rectangle k : keep) {
                Rectangle o = c.intersection(k);
                covered += o.isEmpty() ? 0 : (long) o.width * o.height;
            }
            if (covered < best) {
                best = covered;
                pick = c;
            }
            if (covered == 0) {
                break;
            }
        }
        if (!pick.equals(box.getBounds())) {
            box.setBounds(pick);
            box.validate();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (!box.isVisible()) {
            return;
        }
        Rectangle r = highlightBounds();
        placeBox(r);                                // 目標換位置時（例如重新整理盤面）說明框跟著移動
        if (r == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setColor(Theme.withAlpha(Theme.HIGHLIGHT, 40));
        g2.fillRoundRect(r.x, r.y, r.width, r.height, 12, 12);
        g2.setColor(Theme.HIGHLIGHT);
        g2.setStroke(Theme.solid(3f));
        g2.drawRoundRect(r.x, r.y, r.width, r.height, 12, 12);
        g2.dispose();
    }
}
