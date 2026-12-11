package gui.view;

import entity.Card;
import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 交鋒預覽時間軸（狀態 B 的中層）：由上到下列出全場「依速度排序後」的預期行動。
 *
 * 列的組成邏輯與 ClashState 的結算流程一致（速度高→低、互相鎖定=拼點、否則=單方面攻擊），
 * 但「已處理」的標記只存在本類別的區域變數中，絕不會去修改 Model 的 isResolved。
 *
 * 額外功能（供狀態 B 使用）：
 *  - setFocusDice：標示「正在配置的骰子」目前已有的行動
 *  - setGhost：滑鼠懸停在敵方骰子上時，插入一列「假想配置」，讓玩家看見這個動作在全域的順位
 */
public class TimelinePanel extends JPanel {

    enum Kind { CLASH, ONE_SIDED }

    /**
     * 一列預期行動。拼點：left = 我方骰子、right = 對手骰子；單方面攻擊：left = 發動者、right = 被指向的骰子。
     * leftCard 為 null 時使用 left 目前掛載的卡牌；ghost 為 true 代表這是尚未送出的假想列。
     */
    record Row(Kind kind, SpeedDice left, SpeedDice right, Card leftCard, boolean ghost) {
    }

    private final JPanel listPanel = new ListPanel();
    private final JScrollPane scrollPane;
    private final JLabel titleLabel = new JLabel("交鋒預覽");

    private final List<TimelineRowPanel> rowPanels = new ArrayList<>();
    private final List<String> rowKeys = new ArrayList<>();

    private Predicate<GameCharacter> allyTester = c -> false;
    private List<SpeedDice> lastDice = List.of();
    private SpeedDice focusDice;
    private Row ghostRow;

    public TimelinePanel() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        titleLabel.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        titleLabel.setForeground(Theme.TEXT);
        JLabel hint = new JLabel("速度高 → 低");
        hint.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        hint.setForeground(Theme.GRAY_DARK);
        hint.setHorizontalAlignment(SwingConstants.RIGHT);
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.WEST);
        header.add(hint, BorderLayout.EAST);

        listPanel.setOpaque(false);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

        scrollPane = new JScrollPane(listPanel,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.setBorder(null);
        FlatScrollBarUI.apply(scrollPane);

        add(header, BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
        rebuild();
    }

    public void setTitle(String title) {
        titleLabel.setText(title);
    }

    /** 設定「怎麼判斷一個角色是不是我方」（用來決定顏色）。 */
    public void setAllyTester(Predicate<GameCharacter> allyTester) {
        this.allyTester = allyTester;
    }

    /**
     * 依傳入的骰子清單重畫整條時間軸。必須在 Event Dispatch Thread 呼叫。
     * 傳入清單不需要事先排序，也不會被修改。
     */
    public void updateTimeline(List<SpeedDice> globalDiceList) {
        this.lastDice = new ArrayList<>(globalDiceList);
        rebuild();
        scrollPane.getVerticalScrollBar().setValue(0);
    }

    /** 標示正在配置的骰子（null = 取消標示）。 */
    public void setFocusDice(SpeedDice die) {
        this.focusDice = die;
        rebuild();
    }

    /** 插入（或清除）一列「假想配置」：mine 以 card 指向 enemy。三個參數皆為 null 代表清除。 */
    public void setGhost(SpeedDice mine, SpeedDice enemy, Card card) {
        if (mine == null || enemy == null) {
            ghostRow = null;
        } else {
            boolean clash = ClashPredictor.predict(mine, enemy).clash();
            ghostRow = new Row(clash ? Kind.CLASH : Kind.ONE_SIDED, mine, enemy, card, true);
        }
        rebuild();
    }

    private void rebuild() {
        List<Row> rows = new ArrayList<>(buildRows(lastDice));
        if (ghostRow != null) {
            int at = 0;
            while (at < rows.size() && key(rows.get(at)) >= key(ghostRow)) {
                at++;
            }
            rows.add(at, ghostRow);
        }

        listPanel.removeAll();
        rowPanels.clear();
        rowKeys.clear();
        if (rows.isEmpty()) {
            JLabel empty = new JLabel("尚未有任何預期行動");
            empty.setFont(Theme.font(java.awt.Font.PLAIN, 13f));
            empty.setForeground(Theme.GRAY_DARK);
            empty.setAlignmentX(CENTER_ALIGNMENT);
            listPanel.add(Box.createVerticalStrut(20));
            listPanel.add(empty);
        } else {
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                boolean focus = !row.ghost() && focusDice != null && (row.left() == focusDice || row.right() == focusDice);
                TimelineRowPanel panel = new TimelineRowPanel(i + 1, row, allyTester, focus);
                rowPanels.add(panel);
                rowKeys.add(keyOf(row));
                listPanel.add(panel);
                listPanel.add(Box.createVerticalStrut(2));
            }
        }
        listPanel.add(Box.createVerticalGlue());
        listPanel.revalidate();
        listPanel.repaint();
    }

    /** 這一列的識別字串（建立列的當下就決定，之後 Model 怎麼變都不受影響），用來和戰鬥紀錄的區塊對應。 */
    private static String keyOf(Row row) {
        return (row.ghost() ? "G" : row.kind() == Kind.CLASH ? "C" : "S")
                + "|" + row.left().getFullLabel() + "|" + row.right().getFullLabel();
    }

    /** 第 index 列的獨立複本（狀態 D 的標題用）。index 不合法回傳 null。 */
    TimelineRowPanel copyRow(int index) {
        return index >= 0 && index < rowPanels.size() ? new TimelineRowPanel(rowPanels.get(index)) : null;
    }

    /** 目前每一列的識別字串（由上到下）。格式："C|[勇者] P1|[木偶A] E1" 或 "S|[木偶A] E2|[勇者] P2"。 */
    public List<String> rowKeys() {
        return List.copyOf(rowKeys);
    }

    /**
     * 交鋒動畫用：把第 index 列的背景高亮（其他列取消）。index 為 -1 代表全部取消。
     * 只改畫面，不重建列、也不讀取 Model。
     */
    public void setHighlightedRow(int index) {
        for (int i = 0; i < rowPanels.size(); i++) {
            rowPanels.get(i).setHighlighted(i == index);
        }
        if (index >= 0 && index < rowPanels.size()) {
            listPanel.scrollRectToVisible(rowPanels.get(index).getBounds());
        }
    }

    /** 目前被高亮的列索引（沒有則為 -1）。 */
    public int getHighlightedRow() {
        for (int i = 0; i < rowPanels.size(); i++) {
            if (rowPanels.get(i).isHighlighted()) {
                return i;
            }
        }
        return -1;
    }

    /** 這一列在 ClashState 中會被結算的時間點 = 先被走訪到的那顆骰子（較快者）的速度。 */
    private static int key(Row row) {
        return row.kind() == Kind.CLASH
                ? Math.max(row.left().getSpeed(), row.right().getSpeed())
                : row.left().getSpeed();
    }

    /** 把骰子清單轉成時間軸的列（與 ClashState 同樣的規則，但不修改任何 Model 狀態）。 */
    static List<Row> buildRows(List<SpeedDice> globalDiceList) {
        List<SpeedDice> sorted = new ArrayList<>(globalDiceList);
        sorted.sort(Comparator.comparingInt(SpeedDice::getSpeed).reversed());   // 穩定排序，同速維持原順序

        Set<SpeedDice> consumed = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Row> rows = new ArrayList<>();
        for (SpeedDice die : sorted) {
            if (!die.isLoaded() || consumed.contains(die)) {
                continue;
            }
            SpeedDice target = die.getTargetDice();
            if (target == null) {
                continue;
            }
            boolean mutual = target.isLoaded() && !consumed.contains(target) && target.getTargetDice() == die;
            consumed.add(die);
            if (mutual) {
                consumed.add(target);
                rows.add(new Row(Kind.CLASH, die, target, null, false));
            } else {
                rows.add(new Row(Kind.ONE_SIDED, die, target, null, false));
            }
        }
        return rows;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(1.5f));
        g2.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
        g2.dispose();
    }

    /** 讓內容寬度永遠等於可視寬度（不出現水平捲軸）。 */
    private static class ListPanel extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
