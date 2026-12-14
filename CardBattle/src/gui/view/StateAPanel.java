package gui.view;

import battle.BattleContext;
import entity.GameCharacter;
import entity.SpeedDice;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 【狀態 A：全局觀測模式】
 * 上：敵方角色　中：回合數 + 戰鬥紀錄（上一回合結算）+ 開始交鋒按鈕　下：我方角色。
 *
 * 注意：本類別的 {@link #updateUI(BattleContext)} 是 JComponent.updateUI()（更換外觀用）的「多載」，
 * 兩者簽章不同，不會互相影響。
 */
public class StateAPanel extends JPanel {

    /** 狀態 A 會對外發出的事件，由 Controller 實作。 */
    public interface Listener {
        void onStartClash();

        void onAllyDiceClicked(SpeedDice die);

        void onEnemyDiceClicked(SpeedDice die);

        void onCharacterClicked(GameCharacter character);

        /** 在「我方」速度骰子上按右鍵（用來取消配置）。 */
        default void onAllyDiceRightClicked(SpeedDice die) {
        }

        /** 點擊左側角落的「[撤退]」。 */
        default void onRetreatRequested() {
        }

        /** 鎖定敵方骰 enemy 時，要求讓我方骰 mine 取得與它的拼點優先權（以重新送出 set 指令達成）。 */
        default void onClashPriorityRequested(SpeedDice mine, SpeedDice enemy) {
        }
    }

    private static final String START_ACTION_KEY = "startClash";

    /** 所有子元件都鋪滿整個容器（可見性由我們自己控制；不像 CardLayout 會在排版時把目前那張卡強制設回可見）。 */
    private static class StackLayout implements java.awt.LayoutManager {
        @Override public void addLayoutComponent(String name, java.awt.Component comp) { }
        @Override public void removeLayoutComponent(java.awt.Component comp) { }
        @Override public Dimension preferredLayoutSize(java.awt.Container parent) { return new Dimension(0, 0); }
        @Override public Dimension minimumLayoutSize(java.awt.Container parent) { return new Dimension(0, 0); }
        @Override
        public void layoutContainer(java.awt.Container parent) {
            for (java.awt.Component c : parent.getComponents()) {
                c.setBounds(0, 0, parent.getWidth(), parent.getHeight());
            }
        }
    }

    private final JPanel enemyCardsRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 24, 0));
    private final JPanel allyCardsRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 24, 0));
    private final List<CharacterCardPanel> enemyCards = new ArrayList<>();
    private final List<CharacterCardPanel> allyCards = new ArrayList<>();

    private final JLabel turnLabel = new JLabel("第 - 回合", SwingConstants.CENTER);
    private final JPanel cornerBox = new JPanel();                       // 左側角落：模式 / 速度 / 撤退
    private final CornerButton retreatButton = new CornerButton("[撤退]");
    private final JLabel waveLabel = new JLabel(" ", SwingConstants.CENTER);   // 多波次關卡才顯示「第 X / Y 波」
    private final CombatLogPanel combatLog = new CombatLogPanel();
    private final TimelinePanel planTimeline = new TimelinePanel();
    private final JPanel centerHost = new JPanel(new StackLayout());
    private boolean planMode;                   // 中央目前是「本回合交鋒」時間軸（true）還是戰鬥紀錄（false）
    private final Action startAction;
    private final CornerButton logToggle = new CornerButton("[隱藏紀錄]");
    private boolean logVisible = true;

    // ---- 懸停 / 鎖定檢視（純灰階外框）----
    private final java.util.Map<SpeedDice, SpeedDice> targetSnapshot = new java.util.IdentityHashMap<>();
    private final java.util.Map<SpeedDice, SpeedDice> declaredSnapshot = new java.util.IdentityHashMap<>();
    private final List<SpeedDice> allyDiceSnapshot = new ArrayList<>();
    private final List<SpeedDice> enemyDiceSnapshot = new ArrayList<>();
    private SpeedDice hoverDie;
    private SpeedDice lockedEnemy;

    private List<GameCharacter> boundAllies = List.of();
    private List<GameCharacter> boundEnemies = List.of();
    private Listener listener;
    private Function<GameCharacter, String> iconPathProvider = c -> "";

    public StateAPanel() {
        setOpaque(true);
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 16, 12, 16));
        setLayout(new GridBagLayout());

        startAction = new AbstractAction("開始交鋒 (Space)") {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (listener != null) {
                    listener.onStartClash();
                }
            }
        };
        JButton startButton = new StartClashButton(startAction);

        enemyCardsRow.setOpaque(false);
        allyCardsRow.setOpaque(false);

        JPanel enemyRegion = region("敵方陣營", enemyCardsRow);
        JPanel allyRegion = region("我方陣營", allyCardsRow);
        JPanel control = buildControlArea(startButton);

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.gridy = 0;
        c.weighty = 0.31;
        add(enemyRegion, c);
        c.gridy = 1;
        c.weighty = 0.38;
        c.insets = new Insets(8, 0, 8, 0);
        add(control, c);
        c.gridy = 2;
        c.weighty = 0.31;
        c.insets = new Insets(0, 0, 0, 0);
        add(allyRegion, c);

        // 空白鍵不用 InputMap 綁定（焦點停在隱藏元件時會被吃掉）：由 GameScreen 的 KeyEventDispatcher 全域攔截，
        // 觸發的仍是這個 startAction（按鈕與空白鍵共用）。
    }

    // ------------------------------------------------------------------
    // 版面建構
    // ------------------------------------------------------------------
    private JPanel region(String title, JPanel cardsRow) {
        JLabel caption = new JLabel(title);
        caption.setFont(Theme.font(java.awt.Font.BOLD, 12f));
        caption.setForeground(Theme.GRAY_DARK);
        caption.setBorder(BorderFactory.createEmptyBorder(0, 6, 2, 0));

        JPanel region = new JPanel(new BorderLayout());
        region.setOpaque(false);
        region.setPreferredSize(new Dimension(0, 244));
        region.add(caption, BorderLayout.NORTH);
        region.add(cardsRow, BorderLayout.CENTER);
        return region;
    }

    private JPanel buildControlArea(JButton startButton) {
        JLabel phase = new JLabel("配置階段", SwingConstants.CENTER);
        phase.setFont(Theme.font(java.awt.Font.PLAIN, 12f));
        phase.setForeground(Theme.GRAY_DARK);
        turnLabel.setFont(Theme.font(java.awt.Font.BOLD, 26f));
        turnLabel.setForeground(Theme.TEXT);

        JPanel turnPanel = new JPanel(new GridBagLayout());
        turnPanel.setOpaque(false);
        turnPanel.setPreferredSize(new Dimension(150, 0));
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = 0;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.weightx = 1;
        turnPanel.add(phase, g);
        g.gridy = 1;
        turnPanel.add(turnLabel, g);
        waveLabel.setFont(Theme.font(java.awt.Font.PLAIN, 14f));
        waveLabel.setForeground(Theme.GRAY_DARK);
        g.gridy = 2;
        turnPanel.add(waveLabel, g);
        g.gridy = 3;
        g.insets = new java.awt.Insets(10, 0, 0, 0);
        cornerBox.setOpaque(false);
        cornerBox.setLayout(new javax.swing.BoxLayout(cornerBox, javax.swing.BoxLayout.Y_AXIS));
        turnPanel.add(cornerBox, g);

        JPanel startPanel = new JPanel(new BorderLayout());
        startPanel.setOpaque(false);
        startPanel.setPreferredSize(new Dimension(200, 0));
        startPanel.setBorder(BorderFactory.createEmptyBorder(30, 10, 30, 0));
        startPanel.add(startButton, BorderLayout.CENTER);

        JPanel control = new JPanel(new BorderLayout(10, 0));
        control.setOpaque(false);
        control.setPreferredSize(new Dimension(0, 280));
        // 中央平常是「戰鬥紀錄」（上一回合的結算）；按下開始交鋒後換成「本回合交鋒」時間軸，供動畫高亮
        planTimeline.setTitle("本回合交鋒");
        centerHost.setOpaque(false);
        centerHost.add(combatLog);
        centerHost.add(planTimeline);
        updateCenter();
        control.add(turnPanel, BorderLayout.WEST);
        control.add(centerHost, BorderLayout.CENTER);
        control.add(startPanel, BorderLayout.EAST);
        return control;
    }

    // ------------------------------------------------------------------
    // 對外介面
    // ------------------------------------------------------------------
    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 角色 -> 圖示路徑（相對於 resources/images/）。必須在第一次 updateUI 之前設定；沒設定就一律顯示佔位圖示。 */
    public void setIconPathProvider(Function<GameCharacter, String> provider) {
        this.iconPathProvider = provider == null ? c -> "" : provider;
    }

    /** 啟用 / 停用「開始交鋒」按鈕與空白鍵快捷鍵（兩者共用同一個 Action）。 */
    public void setStartEnabled(boolean enabled) {
        startAction.setEnabled(enabled);
        retreatButton.setEnabled(enabled);          // 動畫 / 結算鎖定期間不能撤退
        applyHints();                               // 鎖定中暫時隱藏外框，恢復輸入時再顯示
    }

    // ------------------------------------------------------------------
    // 紀錄顯示 / 隱藏
    // ------------------------------------------------------------------
    public void setLogVisible(boolean visible) {
        logVisible = visible;                       // 狀態保存在這裡：之後任何刷新都不會把它改回來
        logToggle.setText(visible ? "[隱藏紀錄]" : "[顯示紀錄]");
        updateCenter();
    }

    /** 依「目前顯示紀錄還是時間軸」與「紀錄是否被使用者隱藏」決定整個紀錄容器 / 時間軸的可見性。 */
    private void updateCenter() {
        combatLog.setVisible(!planMode && logVisible);
        planTimeline.setVisible(planMode);
        centerHost.revalidate();
        centerHost.repaint();
    }

    public boolean isLogVisible() {
        return logVisible;
    }

    public javax.swing.JButton getLogToggleButton() {
        return logToggle;
    }

    // ------------------------------------------------------------------
    // 懸停 / 鎖定檢視
    // ------------------------------------------------------------------
    /** 目前鎖定檢視的敵方骰（沒有時為 null）。 */
    /** 是否為敵方的速度骰（用於判斷點擊是否落在敵方骰上）。 */
    public boolean isEnemyDie(SpeedDice die) {
        return enemyDiceSnapshot.contains(die);
    }

    public SpeedDice getLockedEnemy() {
        return lockedEnemy;
    }

    public void lockEnemy(SpeedDice enemy) {
        if (enemy != null && !enemyDiceSnapshot.contains(enemy)) {
            return;
        }
        lockedEnemy = enemy;
        applyHints();
    }

    /** 解除鎖定；回傳先前是否有鎖定。 */
    public boolean clearLock() {
        boolean had = lockedEnemy != null;
        lockedEnemy = null;
        if (had) {
            applyHints();
        }
        return had;
    }

    /** 檢查用：目前這顆骰子的外框提示。 */
    public SpeedDiceButton.Hint getHintOf(SpeedDice die) {
        for (CharacterCardPanel card : allyCards) {
            for (SpeedDiceButton b : card.diceButtons()) {
                if (b.getDie() == die) {
                    return b.getHint();
                }
            }
        }
        for (CharacterCardPanel card : enemyCards) {
            for (SpeedDiceButton b : card.diceButtons()) {
                if (b.getDie() == die) {
                    return b.getHint();
                }
            }
        }
        return SpeedDiceButton.Hint.NONE;
    }

    /** 檢查用：直接模擬滑鼠進入 / 離開。 */
    public void hoverDie(SpeedDice die, boolean entered) {
        if (entered) {
            hoverDie = die;
        } else if (hoverDie == die) {
            hoverDie = null;
        }
        applyHints();
    }

    private boolean isClash(SpeedDice mine, SpeedDice enemy) {
        return targetSnapshot.get(mine) == enemy && targetSnapshot.get(enemy) == mine;
    }

    /** 鎖定的敵方骰 E 上，可競爭拼點的我方骰（已指向 E，且速度嚴格較快或 E 本來就宣告打它）。 */
    private List<SpeedDice> clashCandidates(SpeedDice enemy) {
        List<SpeedDice> out = new ArrayList<>();
        for (SpeedDice p : allyDiceSnapshot) {
            if (targetSnapshot.get(p) == enemy
                    && (p.getSpeed() > enemy.getSpeed() || declaredSnapshot.get(enemy) == p)) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * 鎖定中按 Tab：把拼點優先權輪流交給下一顆符合資格的我方骰。回傳是否有送出切換。
     */
    public boolean cycleLockedClash(boolean forward) {
        if (lockedEnemy == null || !startAction.isEnabled()) {
            return false;
        }
        List<SpeedDice> cands = clashCandidates(lockedEnemy);
        if (cands.isEmpty()) {
            return false;
        }
        int cur = -1;
        for (int i = 0; i < cands.size(); i++) {
            if (isClash(cands.get(i), lockedEnemy)) {
                cur = i;
            }
        }
        if (cands.size() < 2 && cur >= 0) {
            return false;
        }
        int n = cands.size();
        int next = cur < 0 ? (forward ? 0 : n - 1) : ((cur + (forward ? 1 : n - 1)) % n);
        if (listener != null) {
            listener.onClashPriorityRequested(cands.get(next), lockedEnemy);
        }
        return true;
    }

    private void snapshotRelations(BattleContext context) {
        targetSnapshot.clear();
        declaredSnapshot.clear();
        allyDiceSnapshot.clear();
        enemyDiceSnapshot.clear();
        for (GameCharacter c : context.getAllies()) {
            allyDiceSnapshot.addAll(c.getSpeedDice());
        }
        for (GameCharacter c : context.getEnemies()) {
            enemyDiceSnapshot.addAll(c.getSpeedDice());
        }
        for (SpeedDice d : allyDiceSnapshot) {
            snap(d);
        }
        for (SpeedDice d : enemyDiceSnapshot) {
            snap(d);
        }
    }

    private void snap(SpeedDice d) {
        if (d.getTargetDice() != null) {
            targetSnapshot.put(d, d.getTargetDice());
        }
        if (d.getDeclaredTarget() != null) {
            declaredSnapshot.put(d, d.getDeclaredTarget());
        }
    }

    private void applyHints() {
        java.util.Map<SpeedDice, SpeedDiceButton.Hint> hints = new java.util.IdentityHashMap<>();
        java.util.Map<SpeedDice, Integer> badges = new java.util.IdentityHashMap<>();
        if (startAction.isEnabled()) {
            if (lockedEnemy != null && !enemyDiceSnapshot.contains(lockedEnemy)) {
                lockedEnemy = null;
            }
            if (lockedEnemy != null) {
                SpeedDice e = lockedEnemy;
                hints.put(e, SpeedDiceButton.Hint.FOCUS_LOCK);
                for (SpeedDice p : allyDiceSnapshot) {
                    if (targetSnapshot.get(p) == e) {
                        hints.put(p, isClash(p, e) ? SpeedDiceButton.Hint.CLASH_LOCK : SpeedDiceButton.Hint.SINGLE_LOCK);
                    }
                }
            } else if (hoverDie != null) {
                if (enemyDiceSnapshot.contains(hoverDie)) {
                    SpeedDice e = hoverDie;
                    hints.put(e, SpeedDiceButton.Hint.FOCUS_HOVER);
                    for (SpeedDice p : allyDiceSnapshot) {
                        if (targetSnapshot.get(p) == e) {
                            hints.put(p, isClash(p, e) ? SpeedDiceButton.Hint.CLASH_HOVER : SpeedDiceButton.Hint.SINGLE_HOVER);
                        }
                    }
                } else if (allyDiceSnapshot.contains(hoverDie)) {
                    SpeedDice p = hoverDie;
                    SpeedDice t = targetSnapshot.get(p);
                    if (t != null) {
                        hints.put(t, isClash(p, t) ? SpeedDiceButton.Hint.CLASH_HOVER : SpeedDiceButton.Hint.SINGLE_HOVER);
                    }
                    for (SpeedDice e : enemyDiceSnapshot) {
                        if (targetSnapshot.get(e) == p) {
                            hints.put(e, isClash(p, e) ? SpeedDiceButton.Hint.CLASH_HOVER : SpeedDiceButton.Hint.SINGLE_HOVER);
                        }
                    }
                }
            }
        }
        boolean focusing = startAction.isEnabled() && (lockedEnemy != null || hoverDie != null);
        java.util.Set<SpeedDice> involved = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        involved.addAll(hints.keySet());
        if (focusing && lockedEnemy == null && hoverDie != null) {
            involved.add(hoverDie);                         // 被懸停的骰子本身不淡化
        }
        for (SpeedDice e : enemyDiceSnapshot) {
            int n = 0;
            for (SpeedDice p : allyDiceSnapshot) {
                if (targetSnapshot.get(p) == e) {
                    n++;
                }
            }
            badges.put(e, n);
        }
        for (List<CharacterCardPanel> cards : List.of(allyCards, enemyCards)) {
            for (CharacterCardPanel card : cards) {
                for (SpeedDiceButton b : card.diceButtons()) {
                    b.setHint(hints.getOrDefault(b.getDie(), SpeedDiceButton.Hint.NONE));
                    b.setBadge(badges.getOrDefault(b.getDie(), 0));
                    b.setDimmed(focusing && !involved.contains(b.getDie()));
                }
            }
        }
    }

    /** 左側角落的「[模式：自動]」「[速度：1x]」「[撤退]」按鈕。 */
    public void setPlayback(PlaybackSettings playback) {
        CornerButton mode = new CornerButton(playback.modeText());
        CornerButton speed = new CornerButton(playback.speedText());
        mode.addActionListener(e -> playback.toggleMode());
        speed.addActionListener(e -> playback.cycleSpeed());
        playback.addListener(() -> {
            mode.setText(playback.modeText());
            speed.setText(playback.speedText());
        });
        retreatButton.setEnabled(startAction.isEnabled());
        retreatButton.addActionListener(e -> {
            if (listener != null && retreatButton.isEnabled()) {
                listener.onRetreatRequested();
            }
        });
        logToggle.addActionListener(e -> setLogVisible(!logVisible));
        for (CornerButton b : new CornerButton[]{mode, speed, retreatButton, logToggle}) {
            b.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
            cornerBox.add(b);
        }
    }

    /** 檢查用：撤退按鈕。 */
    public javax.swing.JButton getRetreatButton() {
        return retreatButton;
    }

    public Action getStartAction() {
        return startAction;
    }

    /**
     * 依 BattleContext 更新畫面上所有的角色血條、Cost、速度骰子與回合數。
     * 必須在 Event Dispatch Thread、且戰鬥執行緒正在等待玩家輸入時呼叫（Model 此刻不會被改動）。
     */
    public void updateUI(BattleContext context) {
        bindCharacters(context);
        allyCards.forEach(CharacterCardPanel::refresh);
        enemyCards.forEach(CharacterCardPanel::refresh);
        turnLabel.setText("第 " + context.getTurn() + " 回合");
        snapshotRelations(context);
        hoverDie = null;                                // 按鈕每次都重建，舊的懸停狀態作廢
        applyHints();
        waveLabel.setText(context.getWaveCount() > 1 ? "第 " + context.getWaveIndex() + " / " + context.getWaveCount() + " 波" : " ");
    }

    /**
     * 按下開始交鋒時呼叫：把「結算前」的預期交鋒拍成快照，換到中央的時間軸卷軸顯示。
     * 必須在 Model 還沒開始結算、且正在等待輸入時呼叫。
     */
    public void showClashPlan(BattleContext context) {
        lockedEnemy = null;                             // 開始交鋒：解除鎖定檢視
        hoverDie = null;
        applyHints();
        planTimeline.setAllyTester(context::isAlly);
        planTimeline.updateTimeline(context.globalDiceList());
        planMode = true;
        updateCenter();
        WireframeToolTip.hideAll();
    }

    /** 中央改回顯示戰鬥紀錄。 */
    public void showCombatLogView() {
        planMode = false;
        updateCenter();
    }

    /** 動畫用：結算前快照的時間軸。 */
    TimelinePanel getPlanTimeline() {
        return planTimeline;
    }

    /** 新手教學：雙方角色的容器（頭像、血條、骰子），說明框盡量不要蓋住。 */
    List<java.awt.Component> characterCards() {
        List<java.awt.Component> out = new ArrayList<>(enemyCards);
        out.addAll(allyCards);
        return out;
    }

    /** 動畫用：依角色名稱找到對應的容器（找不到回傳 null）。 */
    CharacterCardPanel findCard(String characterName) {
        for (CharacterCardPanel card : allyCards) {
            if (card.getCharacterName().equals(characterName)) {
                return card;
            }
        }
        for (CharacterCardPanel card : enemyCards) {
            if (card.getCharacterName().equals(characterName)) {
                return card;
            }
        }
        return null;
    }

    /** 更新中央的戰鬥紀錄（上一回合的結算）。lines 為空代表尚無紀錄。 */
    public void setCombatLog(List<CombatLogPanel.Entry> history, Predicate<String> allyNames) {
        combatLog.setHistory(history, allyNames);
    }

    public CombatLogPanel getCombatLog() {
        return combatLog;
    }

    /** 角色名單第一次出現（或改變）時，為每個角色建立一個容器。 */
    private void bindCharacters(BattleContext context) {
        if (!context.getAllies().equals(boundAllies)) {
            boundAllies = context.getAllies();
            rebuildCards(boundAllies, allyCardsRow, allyCards, true);
        }
        if (!context.getEnemies().equals(boundEnemies)) {
            boundEnemies = context.getEnemies();
            rebuildCards(boundEnemies, enemyCardsRow, enemyCards, false);
        }
    }

    private void rebuildCards(List<GameCharacter> characters, JPanel row,
                              List<CharacterCardPanel> cards, boolean ally) {
        row.removeAll();
        cards.clear();
        boolean compact = characters.size() >= 4;
        ((FlowLayout) row.getLayout()).setHgap(compact ? 8 : 24);
        for (GameCharacter character : characters) {
            CharacterCardPanel card = new CharacterCardPanel(character, ally, compact);
            card.getIcon().setIconPath(iconPathProvider.apply(character));
            card.setListener(new CharacterCardPanel.Listener() {
                @Override
                public void onDiceClicked(SpeedDice die) {
                    if (listener == null) {
                        return;
                    }
                    if (ally) {
                        listener.onAllyDiceClicked(die);
                    } else {
                        if (startAction.isEnabled()) {
                            lockEnemy(die);
                        }
                        listener.onEnemyDiceClicked(die);
                    }
                }

                @Override
                public void onDiceHover(SpeedDice die, boolean entered) {
                    hoverDie(die, entered);
                }

                @Override
                public void onDiceRightClicked(SpeedDice die) {
                    if (listener != null && ally) {
                        listener.onAllyDiceRightClicked(die);
                    }
                }

                @Override
                public void onBodyClicked(GameCharacter c) {
                    if (listener != null) {
                        listener.onCharacterClicked(c);
                    }
                }
            });
            cards.add(card);
            row.add(card);
        }
        row.revalidate();
        row.repaint();
    }

    // ------------------------------------------------------------------
    // 大型「開始交鋒」按鈕（線框風、自訂繪製）
    // ------------------------------------------------------------------
    private static class StartClashButton extends JButton {

        StartClashButton(Action action) {
            super(action);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setFocusable(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Theme.aa(g2);
            int w = getWidth();
            int h = getHeight();
            boolean enabled = isEnabled();
            boolean pressed = enabled && getModel().isPressed();
            boolean hot = enabled && getModel().isRollover();

            g2.setColor(pressed ? Theme.GRAY_LIGHT : hot ? Theme.GRAY_FAINT : Theme.BG);
            g2.fillRect(0, 0, w, h);
            g2.setColor(enabled ? Theme.INK : Theme.GRAY_MID);
            g2.setStroke(Theme.solid(enabled ? 2.5f : 1.5f));
            g2.drawRect(1, 1, w - 3, h - 3);

            String[] parts = splitText(getText());
            g2.setColor(enabled ? Theme.INK : Theme.GRAY_MID);
            g2.setFont(Theme.font(java.awt.Font.BOLD, 22f));
            FontMetrics fm = g2.getFontMetrics();
            int blockHeight = fm.getHeight() + (parts[1].isEmpty() ? 0 : 20);
            int y = (h - blockHeight) / 2 + fm.getAscent();
            g2.drawString(parts[0], (w - fm.stringWidth(parts[0])) / 2, y);
            if (!parts[1].isEmpty()) {
                g2.setFont(Theme.font(java.awt.Font.PLAIN, 13f));
                fm = g2.getFontMetrics();
                g2.drawString(parts[1], (w - fm.stringWidth(parts[1])) / 2, y + 22);
            }
            g2.dispose();
        }

        /** "開始交鋒 (Space)" -> {"開始交鋒", "(Space)"}：主標題大字、快捷鍵小字。 */
        private static String[] splitText(String text) {
            int i = text.indexOf(" (");
            return i < 0 ? new String[]{text, ""} : new String[]{text.substring(0, i), text.substring(i + 1)};
        }
    }
}
