package gui.scene;

import data.GameData;
import data.CharacterDef;
import data.PartyMember;
import gui.resource.ResourceManager;
import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** 「查看隊伍」覆蓋面板：並排顯示簡化角色卡（不含速度骰）；點擊其中一張，下方列出該角色的 12 張牌組。左鍵「關閉」或右鍵任意處關閉。 */
public class PartyOverlay extends Overlay {

    private final GameData data;
    private final JPanel cardRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 16, 0));
    private final JPanel deckPanel = new JPanel();
    private final JLabel deckTitle = Box.label(" ", Font.BOLD, 15f);
    private final java.util.List<PartyCard> cards = new java.util.ArrayList<>();
    private PartyMember selected;

    /** @param title 例如「Alice#1024 的隊伍　4 回合」；party 只有角色 id 與牌組，固定數值由 GameData 查詢。 */
    public PartyOverlay(GameData data, String title, java.util.List<PartyMember> party, Runnable onClose) {
        super(new Box(2.5f, false, 22));
        this.data = data;
        Box box = (Box) getComponent(0);
        box.setLayout(new BorderLayout(0, 12));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Box.label(title, Font.BOLD, 18f), BorderLayout.WEST);
        WireButton close = new WireButton("關閉");
        close.addActionListener(e -> onClose.run());
        head.add(close, BorderLayout.EAST);
        box.add(head, BorderLayout.NORTH);

        cardRow.setOpaque(false);
        for (PartyMember m : party) {
            CharacterDef def = data.character(m.characterId());
            if (def == null) {
                continue;                                  // 角色已不存在於 characters.json，略過
            }
            PartyCard card = new PartyCard(m, def);
            card.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseReleased(MouseEvent e) {
                    if (javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                        select(m);
                    }
                }
            });
            cards.add(card);
            cardRow.add(card);
        }
        JPanel middle = new JPanel(new BorderLayout(0, 10));
        middle.setOpaque(false);
        middle.add(cardRow, BorderLayout.NORTH);

        deckPanel.setOpaque(false);
        deckPanel.setLayout(new BoxLayout(deckPanel, BoxLayout.Y_AXIS));
        JScrollPane sp = new JScrollPane(deckPanel);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(Theme.BG);
        gui.view.FlatScrollBarUI.apply(sp);
        sp.setPreferredSize(new Dimension(0, 250));
        JPanel deckBox = new JPanel(new BorderLayout(0, 6));
        deckBox.setOpaque(false);
        deckBox.add(deckTitle, BorderLayout.NORTH);
        deckBox.add(sp, BorderLayout.CENTER);
        middle.add(deckBox, BorderLayout.CENTER);
        box.add(middle, BorderLayout.CENTER);

        int w = Math.max(560, cards.size() * 196 + 60);
        box.setPreferredSize(new Dimension(w, 560));
        deckTitle.setText("點擊角色卡查看牌組");
        setDismiss(onClose);
    }

    public void select(PartyMember m) {
        selected = m;
        for (PartyCard c : cards) {
            c.setSelected(c.member == m);
        }
        deckTitle.setText(data.character(m.characterId()).name() + " 的牌組（" + m.deckCardIds().size() + " 張）");
        deckPanel.removeAll();
        Map<String, Integer> grouped = new LinkedHashMap<>();
        m.deckCardIds().forEach(id -> grouped.merge(id, 1, Integer::sum));
        grouped.forEach((id, n) -> {
            var card = data.card(id);
            CompactRow row = new CompactRow(card, n > 1 ? "×" + n : null);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            if (card == null) {
                return;
            }
            deckPanel.add(row);
            deckPanel.add(javax.swing.Box.createVerticalStrut(3));
        });
        deckPanel.revalidate();
        deckPanel.repaint();
    }

    public PartyMember selectedMember() { return selected; }
    public java.util.List<PartyCard> partyCards() { return cards; }
    public int deckRowCount() { return deckPanel.getComponentCount() / 2; }
    public String deckTitleText() { return deckTitle.getText(); }

    /** 簡化的角色卡：圖示（有圖才畫，沒有圖就不留空框）、名稱、HP、速度範圍、抗性。沒有速度骰。 */
    public static class PartyCard extends JComponent {
        final PartyMember member;
        private final CharacterDef def;
        private final Optional<ImageIcon> icon;
        private boolean selected;
        private static final int BOX = 88;

        PartyCard(PartyMember member, CharacterDef def) {
            this.member = member;
            this.def = def;
            this.icon = def.iconPath() == null || def.iconPath().isBlank() ? Optional.empty()
                    : ResourceManager.getInstance().getIcon(def.iconPath(), BOX, BOX);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(180, icon.isPresent() ? 210 : 210 - BOX - 8));
        }

        public PartyMember member() { return member; }

        public CharacterDef definition() { return def; }

        void setSelected(boolean s) {
            selected = s;
            repaint();
        }

        public boolean isSelectedCard() { return selected; }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int w = getWidth(), h = getHeight();
            g2.setColor(selected ? Theme.GRAY_FAINT : Theme.BG);
            g2.fillRect(0, 0, w, h);
            g2.setColor(Theme.INK);
            g2.setStroke(Theme.solid(selected ? 3.5f : 1.8f));
            g2.drawRect(2, 2, w - 5, h - 5);

            int top = 14;
            if (icon.isPresent()) {
                icon.get().paintIcon(this, g2, (w - BOX) / 2, top);
                top += BOX + 8;
            }
            g2.setColor(Theme.INK);
            g2.setFont(Theme.font(Font.BOLD, 17f));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(def.name(), (w - fm.stringWidth(def.name())) / 2, top + 18);
            g2.setFont(Theme.font(Font.PLAIN, 13f));
            fm = g2.getFontMetrics();
            int y = top + 40;
            String[] lines = {"HP " + def.hp(), "速度 " + def.speedMin() + "~" + def.speedMax(),
                    "抗性 " + fmt(def.slashRes()) + "/" + fmt(def.pierceRes()) + "/" + fmt(def.bluntRes())};
            for (String line : lines) {
                g2.drawString(line, (w - fm.stringWidth(line)) / 2, y);
                y += 18;
            }
            g2.dispose();
        }

        private static String fmt(double v) {
            return String.format("%.1f", v);
        }
    }
}
