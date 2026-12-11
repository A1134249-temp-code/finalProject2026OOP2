package gui.scene;

import data.CardDef;
import data.CharacterDef;
import data.DeckRules;
import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 隊伍整備（只負責編輯各角色的 12 張牌組；誰出戰在戰前編隊決定）：上方 ← 返回 + 角色切換；左 角色屬性摘要 + 目前牌組（固定 12 張，點擊移除）；右 已解鎖卡牌（點擊加入）。 */
public class DeckBuildScene extends JPanel implements Scene {

    private final AppController app;
    private final Map<String, List<String>> working = new LinkedHashMap<>();   // 尚未儲存的編輯中牌組
    private final Map<String, WireButton> tabs = new LinkedHashMap<>();
    private final JPanel tabRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    private final JPanel summary = new JPanel();
    private final JPanel deckList = new JPanel();
    private final JLabel deckCount = Box.label("", Font.BOLD, 16f);
    private final JLabel status = Box.muted(" ");
    private final ScrollGrid pool = new ScrollGrid(10);
    private final WireButton saveButton = new WireButton("儲存牌組");
    private String current;

    public DeckBuildScene(AppController app) {
        this.app = app;
        setBackground(Theme.BG);
        setLayout(new BorderLayout(16, 12));
        setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));
        top.setOpaque(false);
        WireButton back = new WireButton("← 返回");
        back.addActionListener(e -> guarded(app::leaveDeckBuild));
        top.add(back);
        top.add(Box.label("隊伍整備", Font.BOLD, 22f));
        tabRow.setOpaque(false);
        top.add(tabRow);
        add(top, BorderLayout.NORTH);

        // 左
        Box left = new Box();
        left.setLayout(new BorderLayout(0, 10));
        left.setPreferredSize(new Dimension(440, 0));
        summary.setOpaque(false);
        summary.setLayout(new BoxLayout(summary, BoxLayout.Y_AXIS));
        left.add(summary, BorderLayout.NORTH);
        JPanel deckBox = new JPanel(new BorderLayout(0, 6));
        deckBox.setOpaque(false);
        JPanel deckHead = new JPanel(new BorderLayout());
        deckHead.setOpaque(false);
        deckHead.add(Box.label("目前牌組（點擊卡牌移除）", Font.PLAIN, 14f), BorderLayout.WEST);
        deckHead.add(deckCount, BorderLayout.EAST);
        deckBox.add(deckHead, BorderLayout.NORTH);
        deckList.setOpaque(false);
        deckList.setLayout(new BoxLayout(deckList, BoxLayout.Y_AXIS));
        javax.swing.JScrollPane sp = new javax.swing.JScrollPane(deckList);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(Theme.BG);
        gui.view.FlatScrollBarUI.apply(sp);
        deckBox.add(sp, BorderLayout.CENTER);
        JPanel save = new JPanel(new BorderLayout(10, 0));
        save.setOpaque(false);
        save.add(status, BorderLayout.CENTER);
        save.add(saveButton, BorderLayout.EAST);
        deckBox.add(save, BorderLayout.SOUTH);
        left.add(deckBox, BorderLayout.CENTER);
        add(left, BorderLayout.WEST);

        // 右
        JPanel right = new JPanel(new BorderLayout(0, 6));
        right.setOpaque(false);
        right.add(Box.label("已解鎖卡牌（點擊加入；同名最多 " + DeckRules.MAX_SAME_NAME + " 張，庫存不限）", Font.PLAIN, 14f),
                BorderLayout.NORTH);
        right.add(pool, BorderLayout.CENTER);
        add(right, BorderLayout.CENTER);

        saveButton.addActionListener(e -> save());
    }

    @Override
    public void onShow() {
        working.clear();
        for (CharacterDef c : app.data().unlockedPlayers(app.save())) {          // 只列出已解鎖的角色
            working.put(c.id(), new ArrayList<>(app.data().deckOf(app.save(), c.id())));
        }
        tabs.clear();
        tabRow.removeAll();
        for (CharacterDef c : app.data().unlockedPlayers(app.save())) {
            WireButton b = new WireButton(c.name());
            b.addActionListener(e -> guarded(() -> select(c.id())));
            tabs.put(c.id(), b);
            tabRow.add(b);
        }
        String focus = app.takeDeckFocus();
        if (focus != null && working.containsKey(focus)) {
            current = focus;
        } else if (current == null || !working.containsKey(current)) {
            current = app.data().unlockedPlayers(app.save()).get(0).id();
        }
        select(current);
    }

    private void select(String id) {
        current = id;
        tabs.forEach((k, b) -> b.setSelectedLook(k.equals(id)));
        status.setText(" ");
        rebuild();
    }

    // ---- 未儲存防呆 ----
    /** 目前角色的編輯中牌組是否和已儲存的不一樣。 */
    public boolean isDirty() {
        if (current == null) {
            return false;
        }
        return !deck().equals(app.data().deckOf(app.save(), current));
    }

    /** 要離開目前編輯（切換角色 / 返回）前先檢查：有未儲存的變更就跳出三選一確認，否則直接執行。 */
    private void guarded(Runnable proceed) {
        if (!isDirty()) {
            proceed.run();
            return;
        }
        app.root().pushOverlay(new ChoiceOverlay("牌組尚未儲存",
                "「" + app.data().character(current).name() + "」的牌組有尚未儲存的變更。要怎麼處理？",
                List.of(new ChoiceOverlay.Choice("儲存並繼續", () -> {
                            app.root().popOverlay();
                            if (deck().size() != DeckRules.DECK_SIZE) {
                                status.setText("牌組必須剛好 " + DeckRules.DECK_SIZE + " 張才能儲存，已留在原處");
                                return;
                            }
                            save();
                            if (!isDirty()) {
                                proceed.run();
                            }
                        }),
                        new ChoiceOverlay.Choice("捨棄變更", () -> {
                            app.root().popOverlay();
                            discardChanges();
                            proceed.run();
                        }),
                        new ChoiceOverlay.Choice("取消（留在原處）", app.root()::popOverlay)),
                app.root()::popOverlay));
    }

    private void discardChanges() {
        working.put(current, new ArrayList<>(app.data().deckOf(app.save(), current)));
    }

    private List<String> deck() {
        return working.get(current);
    }

    private void rebuild() {
        CharacterDef c = app.data().character(current);
        summary.removeAll();
        summary.add(line(c.name(), Font.BOLD, 20f));
        summary.add(line("HP " + c.hp() + "　　速度 " + c.speedMin() + "~" + c.speedMax() + "　　速度骰 " + c.diceCount() + " 顆", Font.PLAIN, 14f));
        summary.add(line("抗性　斬擊 ×" + c.slashRes() + "　突刺 ×" + c.pierceRes() + "　打擊 ×" + c.bluntRes(), Font.PLAIN, 14f));
        summary.add(line("Cost 上限 " + c.maxCost() + "　初始 " + c.startCost() + "　每回合恢復 " + c.costRegen(), Font.PLAIN, 14f));
        summary.add(javax.swing.Box.createVerticalStrut(4));

        deckList.removeAll();
        List<String> deck = deck();
        for (int i = 0; i < DeckRules.DECK_SIZE; i++) {
            final int index = i;
            CompactRow row = i < deck.size() ? new CompactRow(app.data().card(deck.get(i)), null).onClick(() -> removeAt(index))
                    : new CompactRow(null, null);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            deckList.add(row);
            deckList.add(javax.swing.Box.createVerticalStrut(3));
        }
        deckCount.setText(deck.size() + " / " + DeckRules.DECK_SIZE);
        refreshSaveButton();

        pool.clear();
        for (CardDef card : app.data().cards()) {
            if (!app.save().unlockedCardIds().contains(card.id())) {
                continue;
            }
            int count = (int) deck.stream().filter(id -> app.data().card(id).name().equals(card.name())).count();
            boolean blocked = count >= DeckRules.MAX_SAME_NAME;
            pool.addItem(new CardTile(card).badge(count).dim(blocked).onClick(() -> addCard(card)));
        }
        pool.done();
        summary.revalidate();
        deckList.revalidate();
        revalidate();
        repaint();
    }

    private void refreshSaveButton() {
        saveButton.setEnabled(deck().size() == DeckRules.DECK_SIZE);
    }

    private void addCard(CardDef card) {
        List<String> deck = deck();
        if (deck.size() >= DeckRules.DECK_SIZE) {
            status.setText("牌組已滿 " + DeckRules.DECK_SIZE + " 張，請先移除一張");
            return;
        }
        long same = deck.stream().filter(id -> app.data().card(id).name().equals(card.name())).count();
        if (same >= DeckRules.MAX_SAME_NAME) {
            status.setText("「" + card.name() + "」在同一個牌組最多 " + DeckRules.MAX_SAME_NAME + " 張");
            return;
        }
        deck.add(card.id());
        status.setText("有未儲存的變更");
        rebuild();
    }

    private void removeAt(int index) {
        if (index >= 0 && index < deck().size()) {
            deck().remove(index);
            status.setText("有未儲存的變更");
            rebuild();
        }
    }

    private void save() {
        String problem = app.saveDeck(current, new ArrayList<>(deck()));
        status.setText(problem == null ? "已儲存" : problem);
    }

    private static JLabel line(String text, int style, float size) {
        JLabel l = Box.label(text, style, size);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
        return l;
    }

    // 檢查用
    public String currentCharacter() { return current; }
    public List<String> workingDeck() { return deck(); }
    public WireButton saveButton() { return saveButton; }
    public JLabel statusLabel() { return status; }
    public ScrollGrid pool() { return pool; }
    public JPanel deckList() { return deckList; }
    public WireButton tab(String id) { return tabs.get(id); }
    public java.util.Set<String> tabIds() { return java.util.Set.copyOf(tabs.keySet()); }
}
