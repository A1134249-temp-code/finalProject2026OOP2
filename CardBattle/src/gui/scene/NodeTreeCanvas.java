package gui.scene;

import data.LevelDef;
import gui.view.Theme;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** 動態節點樹畫布：依 {@link LevelTreeLayout} 的座標在 paintComponent 畫出節點與分支連線。已解鎖 = 黑色實線框，未解鎖 = 灰色虛線框。 */
public class NodeTreeCanvas extends JComponent {

    public static final int NODE_W = 130, NODE_H = 62, H_GAP = 12, V_GAP = 56, MARGIN = 10;

    private LevelTreeLayout layout = new LevelTreeLayout(List.of());
    private Set<String> cleared = Set.of();
    private Predicate<LevelDef> unlocked = l -> true;
    private String selectedId;
    private Consumer<LevelDef> onSelect = l -> { };

    public NodeTreeCanvas() {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                if (!javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                for (LevelTreeLayout.Node n : layout.nodes().values()) {
                    if (rectOf(n).contains(e.getPoint())) {
                        select(n.level().id(), true);
                        return;
                    }
                }
            }
        });
        addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                boolean over = layout.nodes().values().stream().anyMatch(n -> rectOf(n).contains(e.getPoint()));
                setCursor(Cursor.getPredefinedCursor(over ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }
        });
    }

    public void setLevels(List<LevelDef> levels) {
        layout = new LevelTreeLayout(levels);
        revalidate();
        repaint();
    }

    public void setStates(Set<String> cleared, Predicate<LevelDef> unlocked) {
        this.cleared = cleared;
        this.unlocked = unlocked;
        repaint();
    }

    public void onSelect(Consumer<LevelDef> c) {
        this.onSelect = c;
    }

    public void select(String id, boolean notify) {
        selectedId = id;
        repaint();
        if (notify && id != null && layout.nodes().containsKey(id)) {
            onSelect.accept(layout.nodes().get(id).level());
        }
    }

    public String selectedId() {
        return selectedId;
    }

    public LevelTreeLayout treeLayout() {
        return layout;
    }

    @Override
    public Dimension getPreferredSize() {
        int w = Math.max(1, layout.widestTier()) * (NODE_W + H_GAP) + 2 * MARGIN;
        int h = Math.max(1, layout.tierCount()) * (NODE_H + V_GAP) - V_GAP + 2 * MARGIN;
        return new Dimension(w, h);
    }

    /**
     * 節點矩形（畫布座標）：x 依 fx 均分整個畫布寬度，y 依 tier。檢查程式也用它來模擬點擊。
     * 均分的間距放不下節點時（同一層節點多、視窗窄），改成以中心往兩側、間距 NODE_W + H_GAP 排開，節點不會互相重疊。
     */
    public Rectangle rectOf(LevelTreeLayout.Node n) {
        int w = Math.max(getWidth(), getPreferredSize().width);
        double step = Math.max(w / (n.tierSize() + 1.0), NODE_W + H_GAP);      // 放得下時 = fx * w，結果與原本相同
        int cx = (int) Math.round(w / 2.0 + (n.index() - (n.tierSize() - 1) / 2.0) * step);
        return new Rectangle(cx - NODE_W / 2, MARGIN + n.tier() * (NODE_H + V_GAP), NODE_W, NODE_H);
    }

    public Rectangle rectOf(String levelId) {
        return rectOf(layout.nodes().get(levelId));
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setColor(Theme.BG);
        g2.fillRect(0, 0, getWidth(), getHeight());

        // 連線（先畫，節點蓋在上面）
        for (LevelTreeLayout.Edge e : layout.edges()) {
            LevelTreeLayout.Node p = layout.nodes().get(e.parentId());
            LevelTreeLayout.Node c = layout.nodes().get(e.childId());
            Rectangle pr = rectOf(p);
            Rectangle cr = rectOf(c);
            boolean open = unlocked.test(c.level());
            g2.setColor(open ? Theme.INK : Theme.GRAY_MID);
            g2.setStroke(open ? Theme.solid(1.8f) : Theme.dashed(1.5f));
            int x1 = pr.x + pr.width / 2, y1 = pr.y + pr.height;
            int x2 = cr.x + cr.width / 2, y2 = cr.y;
            int midY = y1 + (y2 - y1) / 2;
            g2.drawLine(x1, y1, x1, midY);
            g2.drawLine(x1, midY, x2, midY);
            g2.drawLine(x2, midY, x2, y2);
        }

        for (LevelTreeLayout.Node n : layout.nodes().values()) {
            paintNode(g2, n);
        }
        g2.dispose();
    }

    private void paintNode(Graphics2D g2, LevelTreeLayout.Node n) {
        Rectangle r = rectOf(n);
        LevelDef level = n.level();
        boolean open = unlocked.test(level);
        boolean done = cleared.contains(level.id());
        boolean selected = level.id().equals(selectedId);

        g2.setColor(selected ? Theme.GRAY_FAINT : Theme.BG);
        g2.fillRect(r.x, r.y, r.width, r.height);
        g2.setColor(open ? Theme.INK : Theme.GRAY_MID);
        BasicStroke stroke = open ? Theme.solid(selected ? 3.5f : 2f) : Theme.dashed(selected ? 3f : 1.5f);
        g2.setStroke(stroke);
        g2.drawRect(r.x + 1, r.y + 1, r.width - 3, r.height - 3);

        g2.setFont(Theme.font(Font.BOLD, 15f));
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(open ? Theme.INK : Theme.GRAY_DARK);
        String name = Theme.ellipsize(level.name(), fm, r.width - 20);
        g2.drawString(name, r.x + (r.width - fm.stringWidth(name)) / 2, r.y + 12 + fm.getAscent());

        g2.setFont(Theme.font(Font.PLAIN, 13f));
        fm = g2.getFontMetrics();
        String state = done ? "★ 已通關" : open ? "可挑戰" : "未解鎖";
        g2.setColor(open ? Theme.GRAY_DARK : Theme.GRAY_MID);
        g2.drawString(state, r.x + (r.width - fm.stringWidth(state)) / 2, r.y + r.height - 12);
    }

    /** 檢查用：目前每個節點的狀態文字。 */
    public Map<String, String> stateTexts() {
        Map<String, String> m = new LinkedHashMap<>();
        for (LevelTreeLayout.Node n : layout.nodes().values()) {
            LevelDef l = n.level();
            m.put(l.id(), cleared.contains(l.id()) ? "cleared" : unlocked.test(l) ? "open" : "locked");
        }
        return m;
    }
}
