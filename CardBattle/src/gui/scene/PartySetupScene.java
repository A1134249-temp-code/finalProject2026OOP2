package gui.scene;

import data.CharacterDef;
import data.LevelDef;
import data.PlayerSave;
import data.SandboxConfig;
import gui.resource.ResourceManager;
import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GridLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 戰前編隊：決定誰出戰（1~4 人）。流程：選關 / 訓練場設定 →（這裡）→ 戰鬥。
 * 上半部 4 個固定槽位（點擊或 [×] 移出、[編輯牌組] 跳到隊伍整備），下半部是所有我方角色的清單（點擊出戰 / 撤下）。
 * 每次變動都立刻寫進存檔的 activePartyIds（沿用 AppController 的存檔與雲端同步）。
 */
public class PartySetupScene extends JPanel implements Scene {

    private final AppController app;
    private final JLabel title = Box.label(" ", Font.BOLD, 20f);
    private final JLabel subtitle = Box.muted(" ");
    private final JLabel countLabel = Box.label(" ", Font.BOLD, 16f);
    private final WireButton startButton = new WireButton("進入戰鬥", WireButton.Kind.BIG);
    private final JLabel status = Box.muted(" ");
    private final List<Slot> slots = new ArrayList<>();
    private final ScrollGrid roster = new ScrollGrid(12);
    private final List<RosterCard> rosterCards = new ArrayList<>();

    public PartySetupScene(AppController app) {
        this.app = app;
        setBackground(Theme.BG);
        setLayout(new BorderLayout(0, 12));
        setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));

        // 頂部導覽列
        JPanel top = new JPanel(new BorderLayout(14, 0));
        top.setOpaque(false);
        WireButton back = new WireButton("← 返回");
        back.addActionListener(e -> app.leavePartySetup());
        JPanel backBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        backBox.setOpaque(false);
        backBox.add(back);
        top.add(backBox, BorderLayout.WEST);
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new javax.swing.BoxLayout(center, javax.swing.BoxLayout.Y_AXIS));
        title.setAlignmentX(CENTER_ALIGNMENT);
        subtitle.setAlignmentX(CENTER_ALIGNMENT);
        center.add(title);
        center.add(javax.swing.Box.createVerticalStrut(3));
        center.add(subtitle);
        top.add(center, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 8));
        right.setOpaque(false);
        right.add(countLabel);
        startButton.setPreferredSize(new Dimension(190, 50));
        right.add(startButton);
        top.add(right, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        // 槽位 + 清單
        JPanel body = new JPanel(new BorderLayout(0, 12));
        body.setOpaque(false);
        JPanel slotRow = new JPanel(new GridLayout(1, PlayerSave.MAX_PARTY, 14, 0));
        slotRow.setOpaque(false);
        slotRow.setPreferredSize(new Dimension(0, 250));
        for (int i = 0; i < PlayerSave.MAX_PARTY; i++) {
            Slot s = new Slot(i);
            slots.add(s);
            slotRow.add(s);
        }
        JPanel slotBox = new JPanel(new BorderLayout(0, 6));
        slotBox.setOpaque(false);
        slotBox.add(Box.label("出戰隊伍（點擊角色撤下；最多 " + PlayerSave.MAX_PARTY + " 人）", Font.PLAIN, 14f), BorderLayout.NORTH);
        slotBox.add(slotRow, BorderLayout.CENTER);
        body.add(slotBox, BorderLayout.NORTH);

        JPanel rosterBox = new JPanel(new BorderLayout(0, 6));
        rosterBox.setOpaque(false);
        JPanel rosterHead = new JPanel(new BorderLayout());
        rosterHead.setOpaque(false);
        rosterHead.add(Box.label("可用角色（點擊加入出戰 / 撤下）", Font.PLAIN, 14f), BorderLayout.WEST);
        rosterHead.add(status, BorderLayout.EAST);
        rosterBox.add(rosterHead, BorderLayout.NORTH);
        JPanel rosterFrame = new JPanel(new BorderLayout());
        rosterFrame.setBorder(BorderFactory.createLineBorder(Theme.GRAY_LIGHT));
        rosterFrame.add(roster, BorderLayout.CENTER);
        rosterBox.add(rosterFrame, BorderLayout.CENTER);
        body.add(rosterBox, BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);

        startButton.addActionListener(e -> {
            int n = app.save().activePartyIds().size();
            if (n >= PlayerSave.MIN_PARTY && n <= PlayerSave.MAX_PARTY) {
                app.startFromParty();
            }
        });
    }

    @Override
    public void onShow() {
        LevelDef level = app.partyLevel();
        if (level != null) {
            title.setText(level.name());
            subtitle.setText(waveSummary(level));
        } else {
            SandboxConfig c = app.sandbox();
            title.setText("木偶訓練場");
            subtitle.setText("木偶 " + c.puppetCount() + " 隻　HP " + c.hp() + "　速度 " + c.speedMin() + "~" + c.speedMax()
                    + "　速度骰 " + c.diceCount() + " 顆");
        }
        status.setText(" ");
        rebuildRoster();
        refresh();
    }

    private String waveSummary(LevelDef level) {
        StringBuilder sb = new StringBuilder();
        for (int w = 0; w < level.waves().size(); w++) {
            if (w > 0) {
                sb.append("　／　");
            }
            if (level.waves().size() > 1) {
                sb.append("第 ").append(w + 1).append(" 波：");
            }
            List<String> names = new ArrayList<>();
            for (LevelDef.EnemyEntry e : level.waves().get(w)) {
                names.add(e.name());
            }
            sb.append(String.join("、", names));
        }
        return "敵方 " + level.waveCount() + " 波　" + sb;
    }

    private void rebuildRoster() {
        roster.clear();
        rosterCards.clear();
        for (CharacterDef c : app.data().playerCharacters()) {
            RosterCard card = new RosterCard(c);
            rosterCards.add(card);
            roster.addItem(card);
        }
        roster.done();
    }

    private void refresh() {
        List<String> party = app.save().activePartyIds();
        for (int i = 0; i < slots.size(); i++) {
            slots.get(i).setCharacter(i < party.size() ? app.data().character(party.get(i)) : null);
        }
        for (RosterCard c : rosterCards) {
            c.repaint();
        }
        countLabel.setText("出戰人數：" + party.size() + " / " + PlayerSave.MAX_PARTY);
        startButton.setEnabled(party.size() >= PlayerSave.MIN_PARTY && party.size() <= PlayerSave.MAX_PARTY);
    }

    /** 點擊角色：已出戰 → 撤下；未出戰 → 填入空槽位。 */
    public void toggle(String id) {
        if (!app.save().isCharacterUnlocked(id)) {
            status.setText(app.data().character(id).name() + " 尚未解鎖：" + lockText(id));
            return;
        }
        List<String> party = new ArrayList<>(app.save().activePartyIds());
        if (party.contains(id)) {
            unequip(id);
            return;
        }
        if (party.size() >= PlayerSave.MAX_PARTY) {
            status.setText("最多只能 " + PlayerSave.MAX_PARTY + " 人出戰，請先撤下其他角色");
            return;
        }
        party.add(id);
        commit(party);
    }

    public void unequip(String id) {
        List<String> party = new ArrayList<>(app.save().activePartyIds());
        if (!party.contains(id)) {
            return;
        }
        if (party.size() <= PlayerSave.MIN_PARTY) {
            status.setText("至少要有 " + PlayerSave.MIN_PARTY + " 名角色出戰，無法撤下最後一名");
            return;
        }
        party.remove(id);
        commit(party);
    }

    private void commit(List<String> party) {
        String problem = app.saveActiveParty(party);
        status.setText(problem == null ? " " : problem);
        refresh();
    }

    /** 未解鎖角色的取得方式，例如「通關 重擊木偶 後取得」。 */
    private String lockText(String id) {
        LevelDef l = app.data().rewardLevelOf(id);
        return l == null ? "尚未取得" : "通關 " + l.name() + " 後取得";
    }

    private static Optional<ImageIcon> icon(CharacterDef def, int size) {
        return def.iconPath() == null || def.iconPath().isBlank() ? Optional.empty()
                : ResourceManager.getInstance().getIcon(def.iconPath(), size, size);
    }

    private static String fmt(double v) {
        return String.format("%.1f", v);
    }

    // ------------------------------------------------------------------
    // 上方的槽位
    // ------------------------------------------------------------------
    private final class Slot extends JPanel {
        private final int index;
        private CharacterDef character;
        private final WireButton removeButton = new WireButton("×", WireButton.Kind.LINK);
        private final WireButton editButton = new WireButton("編輯牌組", WireButton.Kind.LINK);
        private final JComponent bodyView = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                paintBody((Graphics2D) g.create(), getWidth(), getHeight());
            }
        };

        Slot(int index) {
            this.index = index;
            setOpaque(false);
            setLayout(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
            JPanel north = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            north.setOpaque(false);
            north.add(removeButton);
            JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
            south.setOpaque(false);
            south.add(editButton);
            add(north, BorderLayout.NORTH);
            add(bodyView, BorderLayout.CENTER);
            add(south, BorderLayout.SOUTH);
            removeButton.addActionListener(e -> {
                if (character != null) {
                    unequip(character.id());
                }
            });
            editButton.addActionListener(e -> {
                if (character != null) {
                    app.editDeckFromParty(character.id());
                }
            });
            bodyView.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (character != null && javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                        unequip(character.id());
                    }
                }
            });
            setCharacter(null);
        }

        void setCharacter(CharacterDef def) {
            this.character = def;
            removeButton.setVisible(def != null);
            editButton.setVisible(def != null);
            bodyView.setCursor(Cursor.getPredefinedCursor(def != null ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            revalidate();
            repaint();
        }

        private void paintBody(Graphics2D g2, int w, int h) {
            Theme.aa(g2);
            g2.setColor(Theme.INK);
            if (character == null) {
                g2.setFont(Theme.font(Font.PLAIN, 16f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(Theme.GRAY_DARK);
                g2.drawString("空位", (w - fm.stringWidth("空位")) / 2, h / 2);
                g2.dispose();
                return;
            }
            int y = 4;
            Optional<ImageIcon> icon = icon(character, 64);
            if (icon.isPresent()) {
                icon.get().paintIcon(this, g2, (w - 64) / 2, y);
                y += 68;
            }
            g2.setFont(Theme.font(Font.BOLD, 17f));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(character.name(), (w - fm.stringWidth(character.name())) / 2, y + 16);
            y += 36;
            g2.setFont(Theme.font(Font.PLAIN, 13f));
            fm = g2.getFontMetrics();
            String[] lines = {"HP " + character.hp() + "　速度 " + character.speedMin() + "~" + character.speedMax(),
                    "速度骰 " + character.diceCount() + " 顆",
                    "抗性 斬" + fmt(character.slashRes()) + " 突" + fmt(character.pierceRes()) + " 打" + fmt(character.bluntRes())};
            for (String line : lines) {
                g2.drawString(line, (w - fm.stringWidth(line)) / 2, y);
                y += 18;
            }
            g2.dispose();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            g2.setColor(Theme.BG);
            g2.fillRect(0, 0, getWidth(), getHeight());
            if (character == null) {
                g2.setColor(Theme.GRAY_MID);
                g2.setStroke(Theme.dashed(1.5f));
            } else {
                g2.setColor(Theme.INK);
                g2.setStroke(Theme.solid(2f));
            }
            g2.drawRect(1, 1, getWidth() - 3, getHeight() - 3);
            g2.dispose();
        }

        // 檢查用
        CharacterDef character() { return character; }
        int index() { return index; }
    }

    // ------------------------------------------------------------------
    // 下方的可用角色清單
    // ------------------------------------------------------------------
    private final class RosterCard extends JComponent {
        private final CharacterDef def;

        RosterCard(CharacterDef def) {
            this.def = def;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(220, icon(def, 56).isPresent() ? 140 : 90));
            setToolTipText(null);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                        toggle(def.id());
                    }
                }
            });
        }

        boolean active() {
            return app.save().isActive(def.id());
        }

        boolean locked() {
            return !app.save().isCharacterUnlocked(def.id());
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int w = getWidth(), h = getHeight();
            boolean on = active();
            boolean locked = locked();
            g2.setColor(on ? Theme.GRAY_FAINT : Theme.BG);
            g2.fillRect(0, 0, w, h);
            if (locked) {                                   // 未解鎖：灰色虛線框、灰字，不能選
                g2.setColor(Theme.GRAY_MID);
                g2.setStroke(Theme.dashed(1.5f));
                g2.drawRect(2, 2, w - 5, h - 5);
                int y = 10 + (icon(def, 56).isPresent() ? 60 : 0);
                g2.setFont(Theme.font(Font.BOLD, 15f));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(Theme.GRAY_DARK);
                g2.drawString(def.name(), (w - fm.stringWidth(def.name())) / 2, y + 14);
                g2.setFont(Theme.font(Font.PLAIN, 12f));
                fm = g2.getFontMetrics();
                String text = Theme.ellipsize(lockText(def.id()), fm, w - 16);
                g2.drawString(text, (w - fm.stringWidth(text)) / 2, y + 34);
                g2.dispose();
                return;
            }
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(on ? 3.5f : 1.5f));
            g2.drawRect(2, 2, w - 5, h - 5);
            int y = 10;
            Optional<ImageIcon> icon = icon(def, 56);
            if (icon.isPresent()) {
                icon.get().paintIcon(this, g2, (w - 56) / 2, y);
                y += 60;
            }
            g2.setFont(Theme.font(Font.BOLD, 15f));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(def.name(), (w - fm.stringWidth(def.name())) / 2, y + 14);
            g2.setFont(Theme.font(Font.PLAIN, 12f));
            fm = g2.getFontMetrics();
            String line = "HP " + def.hp() + "　速度 " + def.speedMin() + "~" + def.speedMax() + " ×" + def.diceCount();
            g2.drawString(line, (w - fm.stringWidth(line)) / 2, y + 34);
            if (on) {
                g2.setFont(Theme.font(Font.BOLD, 11f));
                fm = g2.getFontMetrics();
                g2.setColor(Theme.INK);
                g2.fillRect(w - fm.stringWidth("出戰中") - 16, 6, fm.stringWidth("出戰中") + 10, 17);
                g2.setColor(Theme.BG);
                g2.drawString("出戰中", w - fm.stringWidth("出戰中") - 11, 6 + 13);
            }
            g2.dispose();
        }

        CharacterDef def() { return def; }
    }

    // ------------------------------------------------------------------
    // 檢查用
    // ------------------------------------------------------------------
    public WireButton startButton() { return startButton; }
    public JLabel titleLabel() { return title; }
    public JLabel subtitleLabel() { return subtitle; }
    public JLabel countLabel() { return countLabel; }
    public JLabel statusLabel() { return status; }
    public int slotCount() { return slots.size(); }
    public String slotCharacter(int i) { return slots.get(i).character() == null ? null : slots.get(i).character().id(); }
    public WireButton slotRemoveButton(int i) { return slots.get(i).removeButton; }
    public WireButton slotEditButton(int i) { return slots.get(i).editButton; }
    public javax.swing.JComponent slotBody(int i) { return slots.get(i).bodyView; }
    public List<String> rosterIds() {
        List<String> ids = new ArrayList<>();
        rosterCards.forEach(c -> ids.add(c.def().id()));
        return ids;
    }
    /** 檢查用：清單中這名角色是否顯示為未解鎖，以及它的提示文字。 */
    public boolean rosterLocked(String id) {
        return rosterCards.stream().anyMatch(c -> c.def().id().equals(id) && c.locked());
    }

    public String rosterLockText(String id) {
        return lockText(id);
    }

    public boolean rosterActive(String id) {
        return rosterCards.stream().anyMatch(c -> c.def().id().equals(id) && c.active());
    }
    public void clickRoster(String id) {
        toggle(id);
    }
}
