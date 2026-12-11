package gui.view;

import battle.BattleContext;
import entity.CombatDice;
import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.SwingUtilities;

/**
 * 【狀態 D：交鋒演出模式 (Clash Cinema Mode)】
 *
 * 版面（線框風）：
 *   上：目前正在結算的那一列時間軸條目（交鋒標題）
 *   中：左右對峙。左 = 發起方（速度較快者）、右 = 承受方。
 *       每一側由上到下：擲骰彈出的預留空間 / [卡牌資訊 + 方形圖示]（卡牌資訊放在外側，衝撞時不會被擋住）/ 名稱 / HP 血條
 *
 * 本面板只持有「快照」：開始交鋒的瞬間（Model 正在等待輸入、不會變動）由 {@link #snapshot(BattleContext)} 拍下
 * 每顆骰子的卡牌資訊與每個角色的血量；之後整場演出都不再讀取 Model。
 */
public class ClashCinemaPanel extends JPanel {

    // ------------------------------------------------------------------
    // 快照
    // ------------------------------------------------------------------
    /** 一顆速度骰子在開始交鋒當下的樣子。 */
    public record DieInfo(String fullLabel, String ownerName, int speed, boolean loaded,
                          String cardName, int cost, List<String> diceLines) {
    }

    /** 整場演出需要的 Model 資料（純資料）。 */
    public record Snapshot(Map<String, DieInfo> dice, Map<String, int[]> hp, Set<String> allyNames,
                           Map<String, String> iconPaths) {
        public static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Set.of(), Map.of());
    }

    /** 必須在 EDT、且 Model 正在等待輸入時呼叫。 */
    public static Snapshot snapshot(BattleContext ctx) {
        return snapshot(ctx, c -> "");
    }

    /** @param iconPaths 角色 -> 圖示路徑（相對於 resources/images/） */
    public static Snapshot snapshot(BattleContext ctx, java.util.function.Function<GameCharacter, String> iconPaths) {
        Map<String, String> icons = new HashMap<>();
        Map<String, DieInfo> dice = new HashMap<>();
        Map<String, int[]> hp = new HashMap<>();
        Set<String> allies = new HashSet<>();
        for (GameCharacter c : ctx.getAllies()) {
            allies.add(c.getName());
        }
        List<GameCharacter> everyone = new ArrayList<>(ctx.getAllies());
        everyone.addAll(ctx.getEnemies());
        for (GameCharacter c : everyone) {
            hp.put(c.getName(), new int[]{c.getHp(), c.getMaxHp()});
            icons.put(c.getName(), iconPaths.apply(c));
            for (SpeedDice d : c.getSpeedDice()) {
                List<String> lines = new ArrayList<>();
                String cardName = "";
                int cost = 0;
                if (d.isLoaded()) {
                    cardName = EffectGlyphs.title(d.getEquippedCard());          // 有卡牌效果：◆
                    cost = d.getEquippedCard().getCost();
                    for (CombatDice cd : d.getEquippedCard().getDice()) {
                        lines.add(EffectGlyphs.diceLine(cd));                       // 有骰子效果：★
                    }
                }
                dice.put(d.getFullLabel(), new DieInfo(d.getFullLabel(), c.getName(), d.getSpeed(),
                        d.isLoaded(), cardName, cost, List.copyOf(lines)));
            }
        }
        return new Snapshot(dice, hp, allies, icons);
    }

    // ------------------------------------------------------------------
    // 版面元件
    // ------------------------------------------------------------------
    static final int ICON_BOX = 150;
    static final int ICON_ROOM = 64;
    private static final int POPUP_SPACE = 70;

    private final JPanel titleHolder = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
    private final JLabel counterLabel = new JLabel(" ", SwingConstants.CENTER);
    private final Side left = new Side(false);
    private final Side right = new Side(true);
    private final Map<String, double[]> hpByName = new HashMap<>();
    private Snapshot snapshot = Snapshot.EMPTY;
    private final JLabel hintLabel = new JLabel(" ", SwingConstants.CENTER);      // 手動模式：「點擊左鍵或按 Space 繼續」
    private final JPanel cornerBox = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));

    public ClashCinemaPanel() {
        setOpaque(true);
        setBackground(Theme.BG);
        setLayout(new BorderLayout(0, 8));
        setBorder(BorderFactory.createEmptyBorder(14, 24, 18, 24));

        counterLabel.setFont(Theme.font(java.awt.Font.BOLD, 13f));
        counterLabel.setForeground(Theme.GRAY_DARK);
        titleHolder.setOpaque(false);
        titleHolder.setPreferredSize(new Dimension(0, TimelineRowPanel.HEIGHT + 4));

        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.setOpaque(false);
        north.add(counterLabel, BorderLayout.NORTH);
        north.add(titleHolder, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        JPanel center = new JPanel(new GridLayout(1, 2, 0, 0)) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D g2 = (Graphics2D) g.create();
                Theme.aa(g2);
                g2.setColor(Theme.GRAY_LIGHT);
                g2.setStroke(Theme.dashed(1.5f));
                g2.drawLine(getWidth() / 2, 10, getWidth() / 2, getHeight() - 10);
                g2.dispose();
            }
        };
        center.setOpaque(false);
        center.add(left);
        center.add(right);
        add(center, BorderLayout.CENTER);

        hintLabel.setFont(Theme.font(java.awt.Font.BOLD, 15f));
        hintLabel.setForeground(Theme.INK);
        cornerBox.setOpaque(false);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.setPreferredSize(new Dimension(0, 34));
        south.add(hintLabel, BorderLayout.CENTER);
        south.add(cornerBox, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);
    }

    /** 右下角的「[模式：自動]」「[速度：1x]」按鈕，與狀態 A 共用同一份設定。 */
    void setPlayback(PlaybackSettings playback) {
        CornerButton mode = new CornerButton(playback.modeText());
        CornerButton speed = new CornerButton(playback.speedText());
        mode.addActionListener(e -> playback.toggleMode());
        speed.addActionListener(e -> playback.cycleSpeed());
        playback.addListener(() -> {
            mode.setText(playback.modeText());
            speed.setText(playback.speedText());
        });
        cornerBox.add(mode);
        cornerBox.add(speed);
    }

    /** 手動模式等待中時，在畫面下方提示玩家如何繼續。 */
    void setWaitingHint(boolean waiting) {
        hintLabel.setText(waiting ? "點擊左鍵或按 Space 繼續" : " ");
    }

    String getHintText() {
        return hintLabel.getText();
    }

    // ------------------------------------------------------------------
    // 演出用介面（皆不碰 Model）
    // ------------------------------------------------------------------
    /** 開始一場演出：載入快照、重設血量。 */
    void prepare(Snapshot snapshot) {
        this.snapshot = snapshot;
        hpByName.clear();
        snapshot.hp().forEach((name, v) -> hpByName.put(name, new double[]{v[0], v[1]}));
        titleHolder.removeAll();
        counterLabel.setText(" ");
    }

    /** 換到下一組交鋒：標題列、左右兩側的卡牌資訊與血量。 */
    void showBlock(ClashScript.Block block, TimelineRowPanel titleRow, int number, int total) {
        titleHolder.removeAll();
        if (titleRow != null) {
            titleHolder.add(titleRow);
        }
        counterLabel.setText("交鋒 " + number + " / " + total);

        String[] keyParts = block.key().split("\\|");
        String leftLabel = keyParts.length > 1 ? keyParts[1] : "";
        String rightLabel = keyParts.length > 2 ? keyParts[2] : "";
        // 固定陣營位置：我方永遠在左、敵方永遠在右（不論誰速度快，也不論拼點或單方面攻擊）
        final String attackerLabel = leftLabel;          // 單方面攻擊：key 的第一個是攻擊者（只有攻擊者的卡牌算「有應戰」）
        if (!isAllyLabel(leftLabel) && isAllyLabel(rightLabel)) {
            String t = leftLabel;
            leftLabel = rightLabel;
            rightLabel = t;
        }
        left.show(snapshot.dice().get(leftLabel), leftLabel, block.clash() || leftLabel.equals(attackerLabel), snapshot);
        right.show(snapshot.dice().get(rightLabel), rightLabel, block.clash() || rightLabel.equals(attackerLabel), snapshot);
        left.setHp(hpByName);
        right.setHp(hpByName);
        revalidate();
        repaint();
    }

    private boolean isAllyLabel(String label) {
        DieInfo info = snapshot.dice().get(label);
        return info != null && snapshot.allyNames().contains(info.ownerName());
    }

    /** 這個角色在左（0）還是右（1）；不在場上回傳 -1。 */
    int sideOf(String characterName) {
        if (characterName == null) {
            return -1;
        }
        if (characterName.equals(left.owner)) {
            return 0;
        }
        return characterName.equals(right.owner) ? 1 : -1;
    }

    private Side side(int index) {
        return index == 0 ? left : right;
    }

    CharacterIcon iconOf(int side) {
        return side(side).icon;
    }

    /** 圖示方框「上緣中央」在 target（動畫圖層）座標中的位置。 */
    Point iconTopCenter(int side, JComponent target) {
        CharacterIcon icon = iconOf(side);
        return SwingUtilities.convertPoint(icon,
                new Point(icon.getWidth() / 2, (icon.getHeight() - icon.getBoxSize()) / 2), target);
    }

    double getHp(String name) {
        double[] v = hpByName.get(name);
        return v == null ? 0 : v[0];
    }

    /** 設定某角色的血量（顯示值，可為小數）；若他目前就在畫面上，同步更新血條。 */
    void setHp(String name, double hp, int max) {
        double[] v = hpByName.computeIfAbsent(name, k -> new double[]{hp, max});
        v[0] = hp;
        v[1] = max;
        int s = sideOf(name);
        if (s >= 0) {
            side(s).hpBar.setValues((int) Math.round(hp), max);
            side(s).hpBar.setDisplayHp(hp);
        }
    }

    void setCurrentDice(int side, String diceLabel) {
        if (side >= 0) {
            side(side).info.setCurrent(diceLabel);
        }
    }

    /** 測試 / 檢查用。 */
    TimelineRowPanel currentTitleRow() {
        return titleHolder.getComponentCount() > 0 ? (TimelineRowPanel) titleHolder.getComponent(0) : null;
    }

    HpBar hpBarOf(int side) {
        return side(side).hpBar;
    }

    /** 檢查用：標題條中央的符號（VS / → / ←）；沒有標題條回傳 null。 */
    String titleSymbol() {
        return titleHolder.getComponentCount() > 0 && titleHolder.getComponent(0) instanceof TimelineRowPanel row ? row.centerSymbol() : null;
    }

    /** 檢查用：標題條左半邊是否為我方；沒有標題條回傳 null。 */
    Boolean titleLeftAlly() {
        return titleHolder.getComponentCount() > 0 && titleHolder.getComponent(0) instanceof TimelineRowPanel row ? row.isLeftAlly() : null;
    }

    String ownerOf(int side) {
        return side(side).owner;
    }

    // ------------------------------------------------------------------
    // 一側（左或右）
    // ------------------------------------------------------------------
    private static final class Side extends JPanel {

        final boolean rightSide;
        final CardInfoBox info = new CardInfoBox();
        final CharacterIcon icon = new CharacterIcon(ICON_BOX, ICON_ROOM);
        final HpBar hpBar = new HpBar();
        final JLabel nameLabel = new JLabel(" ", SwingConstants.CENTER);
        final JLabel campLabel = new JLabel(" ", SwingConstants.CENTER);
        String owner = "";

        Side(boolean rightSide) {
            this.rightSide = rightSide;
            setOpaque(false);
            setLayout(new GridBagLayout());

            JPanel column = new JPanel();
            column.setOpaque(false);
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));

            campLabel.setFont(Theme.font(java.awt.Font.BOLD, 12f));
            campLabel.setForeground(Theme.GRAY_DARK);
            campLabel.setAlignmentX(CENTER_ALIGNMENT);
            campLabel.setPreferredSize(new Dimension(320, 18));
            campLabel.setMaximumSize(new Dimension(320, 18));

            // 擲骰彈出的預留空間（實際的 JLabel 由動畫圖層浮在這裡）
            JPanel popupSpace = new JPanel();
            popupSpace.setOpaque(false);
            popupSpace.setPreferredSize(new Dimension(10, POPUP_SPACE));
            popupSpace.setMaximumSize(new Dimension(Integer.MAX_VALUE, POPUP_SPACE));
            popupSpace.setMinimumSize(new Dimension(10, POPUP_SPACE));

            // 圖示放在固定大小的容器裡：閃爍時 setVisible(false) 也不會讓版面位移
            JPanel iconHolder = new JPanel(new GridBagLayout());
            iconHolder.setOpaque(false);
            Dimension iconSize = icon.getPreferredSize();
            iconHolder.setPreferredSize(iconSize);
            iconHolder.setMinimumSize(iconSize);
            iconHolder.setMaximumSize(iconSize);
            iconHolder.add(icon);

            JPanel middle = new JPanel(new BorderLayout(6, 0));
            middle.setOpaque(false);
            middle.add(iconHolder, BorderLayout.CENTER);
            // 卡牌資訊放在「外側」：左側角色的資訊在最左邊，右側角色的在最右邊
            middle.add(info, rightSide ? BorderLayout.EAST : BorderLayout.WEST);
            middle.setAlignmentX(CENTER_ALIGNMENT);
            Dimension middleSize = new Dimension(CardInfoBox.WIDTH + 6 + iconSize.width, ICON_BOX + 20);
            middle.setPreferredSize(middleSize);
            middle.setMaximumSize(middleSize);

            nameLabel.setFont(Theme.font(java.awt.Font.BOLD, 15f));
            nameLabel.setForeground(Theme.TEXT);
            nameLabel.setAlignmentX(CENTER_ALIGNMENT);
            nameLabel.setPreferredSize(new Dimension(320, 22));
            nameLabel.setMaximumSize(new Dimension(320, 22));

            JPanel hpHolder = new JPanel(new BorderLayout());
            hpHolder.setOpaque(false);
            hpHolder.add(hpBar, BorderLayout.CENTER);
            Dimension hpSize = new Dimension(320, 22);
            hpHolder.setPreferredSize(hpSize);
            hpHolder.setMaximumSize(hpSize);
            hpHolder.setAlignmentX(CENTER_ALIGNMENT);

            column.add(campLabel);
            column.add(popupSpace);
            column.add(middle);
            column.add(Box.createVerticalStrut(10));
            column.add(nameLabel);
            column.add(Box.createVerticalStrut(4));
            column.add(hpHolder);
            add(column);
        }

        void show(DieInfo die, String fullLabel, boolean usesCard, Snapshot snapshot) {
            owner = die != null ? die.ownerName() : ownerFromLabel(fullLabel);
            String dieLabel = fullLabel.contains("] ") ? fullLabel.substring(fullLabel.indexOf("] ") + 2) : fullLabel;
            nameLabel.setText(owner + "  " + dieLabel);
            campLabel.setText(snapshot.allyNames().contains(owner) ? "我方" : "敵方");
            icon.setIconPath(snapshot.iconPaths().getOrDefault(owner, ""));
            info.setDie(die, usesCard);
            icon.setVisible(true);
            icon.setOffsetX(0);
        }

        void setHp(Map<String, double[]> hpByName) {
            double[] v = hpByName.get(owner);
            if (v != null) {
                hpBar.setValues((int) Math.round(v[0]), (int) v[1]);
                hpBar.setDisplayHp(v[0]);
            }
        }

        private static String ownerFromLabel(String fullLabel) {
            int a = fullLabel.indexOf('[');
            int b = fullLabel.indexOf(']');
            return a == 0 && b > 0 ? fullLabel.substring(1, b) : fullLabel;
        }
    }

    // ------------------------------------------------------------------
    // 卡牌資訊框：卡名 + 戰鬥骰子細節，目前正在使用的那顆骰子會被標出來
    // ------------------------------------------------------------------
    private static final class CardInfoBox extends JComponent {

        static final int WIDTH = 190;
        private static final int HEIGHT = ICON_BOX;

        private final List<String> lines = new ArrayList<>();
        private String header = "";
        private String cardName = "";
        private String costText = "";
        private String note = "";
        private int current = -1;

        CardInfoBox() {
            setOpaque(false);
            setPreferredSize(new Dimension(WIDTH, HEIGHT));
            setMinimumSize(new Dimension(WIDTH, HEIGHT));
        }

        void setDie(DieInfo die, boolean usesCard) {
            lines.clear();
            current = -1;
            if (die == null) {
                header = "";
                cardName = "—";
                costText = "";
                note = "";
            } else {
                header = die.fullLabel().replaceFirst("^\\[.+?\\] ", "") + "  速度 " + die.speed();
                if (!die.loaded()) {
                    cardName = "空載";
                    costText = "";
                    note = "";
                } else {
                    cardName = die.cardName();
                    costText = "花費 " + die.cost();
                    lines.addAll(die.diceLines());
                    note = usesCard ? "" : "（未應戰）";
                }
            }
            repaint();
        }

        /** 標出目前擲的是哪一顆戰鬥骰子（依序往後找，同樣的骰子出現多次時才不會每次都標到第一顆）。 */
        void setCurrent(String diceLabel) {
            int found = -1;
            for (int i = current + 1; i < lines.size() && found < 0; i++) {
                if (lines.get(i).startsWith(diceLabel)) {
                    found = i;
                }
            }
            for (int i = 0; i < lines.size() && found < 0; i++) {
                if (lines.get(i).startsWith(diceLabel)) {
                    found = i;
                }
            }
            current = found;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int w = getWidth();
            int h = getHeight();
            int top = (h - HEIGHT) / 2;
            g2.setColor(Theme.BG);
            g2.fillRect(0, top, w - 1, HEIGHT - 1);
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(1.5f));
            g2.drawRect(1, top, w - 2, HEIGHT - 2);

            int y = top + 8;
            g2.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(Theme.GRAY_DARK);
            y += fm.getAscent();
            g2.drawString(Theme.ellipsize(header, fm, w - 16), 8, y);

            g2.setFont(Theme.font(java.awt.Font.BOLD, 15f));
            fm = g2.getFontMetrics();
            g2.setColor(Theme.INK);
            y += fm.getHeight() + 2;
            g2.drawString(Theme.ellipsize("「" + cardName + "」", fm, w - 16), 8, y);

            g2.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
            fm = g2.getFontMetrics();
            g2.setColor(Theme.GRAY_DARK);
            y += fm.getHeight();
            String sub = (costText + " " + note).trim();
            g2.drawString(sub, 8, y);

            y += 6;
            g2.setColor(Theme.GRAY_LIGHT);
            g2.setStroke(Theme.solid(1f));
            g2.drawLine(8, y, w - 9, y);

            g2.setFont(Theme.font(java.awt.Font.PLAIN, 13f));
            fm = g2.getFontMetrics();
            int lineHeight = fm.getHeight() + 3;
            y += 4;
            for (int i = 0; i < lines.size(); i++) {
                if (y + lineHeight > top + HEIGHT - 4) {
                    break;
                }
                if (i == current) {
                    g2.setColor(Theme.GRAY_LIGHT);
                    g2.fillRect(5, y, w - 10, lineHeight);
                    g2.setColor(Theme.INK);
                    g2.setFont(Theme.font(java.awt.Font.BOLD, 13f));
                    g2.drawString("> " + lines.get(i), 9, y + 1 + fm.getAscent());     // ▶ 不在 Big5，Windows 可能缺字
                    g2.setFont(Theme.font(java.awt.Font.PLAIN, 13f));
                } else {
                    g2.setColor(Theme.INK);
                    g2.drawString("   " + lines.get(i), 9, y + 1 + fm.getAscent());
                }
                y += lineHeight;
            }
            g2.dispose();
        }
    }
}
