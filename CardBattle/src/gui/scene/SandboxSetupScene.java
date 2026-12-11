package gui.scene;

import data.CardDef;
import data.SandboxConfig;
import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 木偶訓練場設定：自訂木偶的數量 / 數值 / 抗性 / 牌組，以玩家目前存檔的牌組開戰。不會寫入正式存檔。 */
public class SandboxSetupScene extends JPanel implements Scene {

    private final AppController app;
    private final Stepper count = new Stepper(SandboxConfig.MIN_COUNT, SandboxConfig.MAX_COUNT, 1, 2);
    private final Stepper hp = new Stepper(SandboxConfig.MIN_HP, SandboxConfig.MAX_HP, 5, 30);
    private final Stepper speedMin = new Stepper(SandboxConfig.MIN_SPEED, SandboxConfig.MAX_SPEED, 1, 1);
    private final Stepper speedMax = new Stepper(SandboxConfig.MIN_SPEED, SandboxConfig.MAX_SPEED, 1, 5);
    private final Stepper dice = new Stepper(SandboxConfig.MIN_DICE, SandboxConfig.MAX_DICE, 1, 2);
    private final Segments slash = new Segments(SandboxConfig.RESISTANCE_CHOICES.stream().mapToDouble(Double::doubleValue).toArray(), 1.0);
    private final Segments pierce = new Segments(SandboxConfig.RESISTANCE_CHOICES.stream().mapToDouble(Double::doubleValue).toArray(), 1.0);
    private final Segments blunt = new Segments(SandboxConfig.RESISTANCE_CHOICES.stream().mapToDouble(Double::doubleValue).toArray(), 1.0);
    private final ScrollGrid pool = new ScrollGrid(10);
    private final ScrollGrid chips = new ScrollGrid(6);
    private final JLabel deckTitle = Box.label("", Font.BOLD, 14f);
    private final JLabel status = Box.muted(" ");
    private final WireButton startButton = new WireButton("開始測試", WireButton.Kind.BIG);
    private final List<String> deck = new ArrayList<>();

    public SandboxSetupScene(AppController app) {
        this.app = app;
        setBackground(Theme.BG);
        setLayout(new BorderLayout(16, 12));
        setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));
        top.setOpaque(false);
        WireButton back = new WireButton("← 返回主畫面");
        back.addActionListener(e -> app.showMainMenu());
        top.add(back);
        top.add(Box.label("木偶訓練場", Font.BOLD, 22f));
        top.add(Box.muted("（不會寫入正式存檔；我方使用你目前儲存的牌組）"));
        add(top, BorderLayout.NORTH);

        // 左：數值設定
        Box left = new Box();
        left.setLayout(new GridBagLayout());
        left.setPreferredSize(new Dimension(400, 0));
        int row = 0;
        row = addRow(left, row, "木偶數量", count);
        row = addRow(left, row, "最大 HP", hp);
        row = addRow(left, row, "速度下限", speedMin);
        row = addRow(left, row, "速度上限", speedMax);
        row = addRow(left, row, "速度骰數量", dice);
        row = addRow(left, row, "斬擊抗性 ×", slash);
        row = addRow(left, row, "突刺抗性 ×", pierce);
        row = addRow(left, row, "打擊抗性 ×", blunt);
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridy = row;
        filler.weighty = 1;
        left.add(new JPanel() {{ setOpaque(false); }}, filler);
        add(left, BorderLayout.WEST);

        speedMin.onChange(v -> {
            if (v > speedMax.value()) {
                speedMax.set(v, false);
            }
        });
        speedMax.onChange(v -> {
            if (v < speedMin.value()) {
                speedMin.set(v, false);
            }
        });

        // 右：卡池 + 目前木偶牌組
        JPanel right = new JPanel(new BorderLayout(0, 8));
        right.setOpaque(false);
        JPanel poolBox = new JPanel(new BorderLayout(0, 4));
        poolBox.setOpaque(false);
        poolBox.add(Box.label("全部卡牌（點擊加入木偶牌組）", Font.PLAIN, 14f), BorderLayout.NORTH);
        poolBox.add(pool, BorderLayout.CENTER);
        JPanel deckBox = new JPanel(new BorderLayout(0, 4));
        deckBox.setOpaque(false);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(deckTitle, BorderLayout.WEST);
        WireButton reset = new WireButton("恢復預設牌組");
        reset.addActionListener(e -> resetDeck());
        head.add(reset, BorderLayout.EAST);
        deckBox.add(head, BorderLayout.NORTH);
        deckBox.add(chips, BorderLayout.CENTER);
        deckBox.setPreferredSize(new Dimension(0, 190));
        right.add(poolBox, BorderLayout.CENTER);
        right.add(deckBox, BorderLayout.SOUTH);
        add(right, BorderLayout.CENTER);

        // 底部
        JPanel bottom = new JPanel(new BorderLayout(14, 0));
        bottom.setOpaque(false);
        bottom.add(status, BorderLayout.CENTER);
        startButton.setPreferredSize(new Dimension(300, 58));
        bottom.add(startButton, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        startButton.addActionListener(e -> start());
    }

    private static int addRow(JPanel p, int row, String label, java.awt.Component c) {
        GridBagConstraints a = new GridBagConstraints();
        a.gridx = 0;
        a.gridy = row;
        a.anchor = GridBagConstraints.WEST;
        a.insets = new Insets(8, 4, 8, 12);
        p.add(Box.label(label, Font.PLAIN, 15f), a);
        GridBagConstraints b = new GridBagConstraints();
        b.gridx = 1;
        b.gridy = row;
        b.anchor = GridBagConstraints.WEST;
        b.weightx = 1;
        b.insets = new Insets(4, 0, 4, 4);
        p.add(c, b);
        return row + 1;
    }

    @Override
    public void onShow() {
        SandboxConfig c = app.sandbox();
        count.set(c.puppetCount(), false);
        hp.set(c.hp(), false);
        speedMin.set(c.speedMin(), false);
        speedMax.set(c.speedMax(), false);
        dice.set(c.diceCount(), false);
        slash.set(c.slashRes(), false);
        pierce.set(c.pierceRes(), false);
        blunt.set(c.bluntRes(), false);
        deck.clear();
        deck.addAll(c.deckCardIds());
        status.setText(" ");
        rebuildCards();
    }

    private void resetDeck() {
        deck.clear();
        deck.addAll(app.data().defaultSandboxConfig().deckCardIds());
        status.setText("已恢復為預設木偶牌組");
        rebuildCards();
    }

    private void rebuildCards() {
        pool.clear();
        for (CardDef card : app.data().cards()) {
            int n = (int) deck.stream().filter(card.id()::equals).count();
            pool.addItem(new CardTile(card).badge(n).dim(deck.size() >= SandboxConfig.MAX_DECK)
                    .onClick(() -> addToDeck(card)));
        }
        pool.done();

        chips.clear();
        Map<String, Integer> grouped = new LinkedHashMap<>();
        deck.forEach(id -> grouped.merge(id, 1, Integer::sum));
        grouped.forEach((id, n) -> chips.addItem(chip(app.data().card(id).name() + " ×" + n, () -> removeFromDeck(id))));
        chips.done();
        deckTitle.setText("木偶牌組　" + deck.size() + " / " + SandboxConfig.MAX_DECK + " 張（點擊移除一張）");
        revalidate();
        repaint();
    }

    private static WireButton chip(String text, Runnable onClick) {
        WireButton b = new WireButton(text);
        b.setFont(Theme.font(Font.PLAIN, 13f));
        b.setPreferredSize(new Dimension(b.getFontMetrics(b.getFont()).stringWidth(text) + 24, 30));
        b.addActionListener(e -> onClick.run());
        return b;
    }

    private void addToDeck(CardDef card) {
        if (deck.size() >= SandboxConfig.MAX_DECK) {
            status.setText("木偶牌組最多 " + SandboxConfig.MAX_DECK + " 張");
            return;
        }
        deck.add(card.id());
        status.setText(" ");
        rebuildCards();
    }

    private void removeFromDeck(String id) {
        deck.remove(id);
        status.setText(" ");
        rebuildCards();
    }

    /** 目前畫面上的設定。 */
    public SandboxConfig currentConfig() {
        return new SandboxConfig(count.value(), hp.value(), speedMin.value(), speedMax.value(), dice.value(),
                slash.value(), pierce.value(), blunt.value(), deck);
    }

    private void start() {
        SandboxConfig config = currentConfig();
        List<String> problems = config.validate(app.data());
        if (!problems.isEmpty()) {
            status.setText(String.join("；", problems));
            return;
        }
        app.setSandbox(config);
        app.showPartySetup(null);
    }

    // 檢查用
    public Stepper countStepper() { return count; }
    public Stepper hpStepper() { return hp; }
    public Stepper speedMinStepper() { return speedMin; }
    public Stepper speedMaxStepper() { return speedMax; }
    public Stepper diceStepper() { return dice; }
    public Segments slashSegments() { return slash; }
    public Segments pierceSegments() { return pierce; }
    public Segments bluntSegments() { return blunt; }
    public ScrollGrid pool() { return pool; }
    public ScrollGrid chips() { return chips; }
    public WireButton startButton() { return startButton; }
    public JLabel statusLabel() { return status; }
    public List<String> deckIds() { return deck; }
    public void resetDeckForTest() { resetDeck(); }
}
