package gui.view;

import entity.GameCharacter;
import entity.SpeedDice;

import java.util.List;
import javax.swing.Box;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 角色「透明觸發容器」：不畫任何底色，只負責排版與保留滑鼠點擊範圍。
 *
 * 版面（由上到下）：
 *   角色名稱
 *   HP 血條
 *   [牌庫資訊]  [ 角色圖示（正方形 JLabel 佔位） ]  [Cost 光芒（直式）]
 *   速度骰子（極簡版：只顯示速度數字）
 *
 * 資料綁定方式：容器持有角色的參照，呼叫 {@link #refresh()} 時重新讀取 Model。
 * （Model 沒有事件機制，所以由 Controller 在「輪到玩家操作」時通知畫面更新。）
 * 交鋒動畫期間「不會」呼叫 refresh，所以畫面維持結算前的樣子，由動畫逐步改變血條與圖示。
 */
public class CharacterCardPanel extends JPanel {

    /** 容器上的互動事件（由 Controller 決定要做什麼）。 */
    public interface Listener {
        void onDiceClicked(SpeedDice die);

        void onBodyClicked(GameCharacter character);

        /** 在速度骰子上按右鍵。 */
        default void onDiceRightClicked(SpeedDice die) {
        }

        /** 滑鼠進入 / 離開某顆速度骰子（entered = true 為進入）。 */
        default void onDiceHover(SpeedDice die, boolean entered) {
        }
    }

    private static final int SIDE_COLUMN = 62;
    private static final int COMPACT_SIDE_COLUMN = 48;     // 同側 4 人時：把兩側欄位縮窄，四張卡才排得進 1040 寬
    private static final int COMPACT_PADDING = 4;
    private static final int DICE_GAP = 0;
    private static final int SIDE_PADDING = 8;

    private final GameCharacter character;
    private final String characterName;
    private final boolean allySide;

    private final JLabel nameLabel = new JLabel("", SwingConstants.CENTER);
    private final HpBar hpBar = new HpBar();
    private final CharacterIcon icon = new CharacterIcon();
    private final JLabel deckLabel = new JLabel("", SwingConstants.CENTER);
    private final CostBar costBar = new CostBar();
    private final JPanel dicePanel = new JPanel();

    private Listener listener;
    private boolean alive = true;

    public CharacterCardPanel(GameCharacter character, boolean allySide) {
        this(character, allySide, false);
    }

    /** compact = true：窄版（同側 4 人用），寬度由 280 縮到 244。 */
    public CharacterCardPanel(GameCharacter character, boolean allySide, boolean compact) {
        final int sideColumn = compact ? COMPACT_SIDE_COLUMN : SIDE_COLUMN;
        final int padding = compact ? COMPACT_PADDING : SIDE_PADDING;
        this.character = character;
        this.characterName = character.getName();      // 名稱是不可變的，之後可安全讀取
        this.allySide = allySide;

        setOpaque(false);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(BorderFactory.createEmptyBorder(4, padding, 4, padding));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // 寬度依速度骰子數量自動撐開，確保骰子按鈕排得下
        int diceCount = character.getSpeedDice().size();
        int diceWidth = diceCount * SpeedDiceButton.COMPACT_SIZE + Math.max(0, diceCount - 1) * DICE_GAP;
        int width = Math.max(CharacterIcon.WIDTH + 2 * sideColumn, diceWidth) + 2 * padding;
        setPreferredSize(new Dimension(width, 220));   // 名稱 21 + HP 條 20 + 圖示列 88 + 骰子列 66 + 間距與邊框 24 = 219

        nameLabel.setFont(Theme.font(java.awt.Font.BOLD, 14f));
        nameLabel.setForeground(Theme.TEXT);
        nameLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));

        JPanel iconHolder = new JPanel(new GridBagLayout());
        iconHolder.setOpaque(false);
        iconHolder.add(icon);

        deckLabel.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        deckLabel.setForeground(Theme.GRAY_DARK);
        deckLabel.setPreferredSize(new Dimension(sideColumn, CharacterIcon.BOX));
        costBar.setPreferredSize(new Dimension(sideColumn, CharacterIcon.BOX));

        JPanel iconRow = new JPanel(new BorderLayout());
        iconRow.setOpaque(false);
        iconRow.add(deckLabel, BorderLayout.WEST);
        iconRow.add(iconHolder, BorderLayout.CENTER);
        iconRow.add(costBar, BorderLayout.EAST);
        iconRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, CharacterIcon.BOX + 4));

        dicePanel.setOpaque(false);
        dicePanel.setLayout(new BoxLayout(dicePanel, BoxLayout.X_AXIS));
        dicePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, SpeedDiceButton.COMPACT_SIZE));

        for (JComponent c : new JComponent[]{nameLabel, hpBar, iconRow, dicePanel}) {
            c.setAlignmentX(CENTER_ALIGNMENT);
        }
        add(nameLabel);
        add(Box.createVerticalStrut(2));
        add(hpBar);
        add(Box.createVerticalStrut(6));
        add(iconRow);
        add(Box.createVerticalStrut(8));
        add(dicePanel);

        // 整個容器（骰子按鈕除外，它們會自己攔截點擊）都是「點擊角色」的觸發範圍
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && listener != null) {
                    listener.onBodyClicked(CharacterCardPanel.this.character);
                }
            }
        });

        refresh();
    }

    public boolean isAllySide() {
        return allySide;
    }

    public GameCharacter getCharacter() {
        return character;
    }

    /** 角色名稱（建構時就記下，動畫期間可安全呼叫）。 */
    public String getCharacterName() {
        return characterName;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // ---- 動畫用：不碰 Model，只操作畫面元件 ----
    public CharacterIcon getIcon() {
        return icon;
    }

    public double getDisplayedHp() {
        return hpBar.getDisplayHp();
    }

    public void setDisplayedHp(double hp) {
        hpBar.setDisplayHp(hp);
    }

    /** 重新讀取角色資料並更新畫面。必須在 Event Dispatch Thread 呼叫，且 Model 不能正在被改動。 */
    public void refresh() {
        alive = character.isAlive();
        nameLabel.setText(characterName);
        hpBar.setValues(character.getHp(), character.getMaxHp());
        costBar.setValues(character.getCost(), character.getMaxCost(), character.equippedCost());

        String hand = allySide ? "<br>手牌 " + character.getHand().size() : "";
        deckLabel.setText("<html><div style='text-align:center'>牌庫 " + character.getDrawPileSize()
                + "<br>棄牌 " + character.getDiscardPileSize() + hand + "</div></html>");

        // 速度骰子每回合都會重新排序 / 重新編號，所以整排重建
        dicePanel.removeAll();
        if (alive) {
            dicePanel.add(Box.createHorizontalGlue());
            for (SpeedDice die : character.getSpeedDice()) {
                SpeedDiceButton button = new SpeedDiceButton(die, allySide, true);
                button.addActionListener(e -> {
                    if (listener != null) {
                        listener.onDiceClicked(die);
                    }
                });
                button.setHoverListener(entered -> {
                    if (listener != null) {
                        listener.onDiceHover(die, entered);
                    }
                });
                button.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseReleased(MouseEvent e) {
                        if (SwingUtilities.isRightMouseButton(e) && button.contains(e.getPoint()) && listener != null) {
                            listener.onDiceRightClicked(die);
                        }
                    }
                });
                if (dicePanel.getComponentCount() > 1) {
                    dicePanel.add(Box.createHorizontalStrut(DICE_GAP));
                }
                dicePanel.add(button);
            }
            dicePanel.add(Box.createHorizontalGlue());
        }
        dicePanel.revalidate();
        dicePanel.repaint();
        repaint();
    }

    /** 這張卡片目前所有的速度骰子按鈕（每次 refresh 都會重建）。 */
    public List<SpeedDiceButton> diceButtons() {
        List<SpeedDiceButton> out = new java.util.ArrayList<>();
        for (java.awt.Component c : dicePanel.getComponents()) {
            if (c instanceof SpeedDiceButton b) {
                out.add(b);
            }
        }
        return out;
    }

    /** 角色倒下時在整個容器上蓋一層半透明白色與文字（唯一的繪製）。 */
    @Override
    protected void paintChildren(Graphics g) {
        super.paintChildren(g);
        if (!alive) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            g2.setColor(Theme.withAlpha(Theme.BG, 205));
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setFont(Theme.font(java.awt.Font.BOLD, 20f));
            FontMetrics fm = g2.getFontMetrics();
            String text = "已倒下";
            g2.setColor(Theme.GRAY_DARK);
            g2.drawString(text, (getWidth() - fm.stringWidth(text)) / 2,
                    (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }
}
