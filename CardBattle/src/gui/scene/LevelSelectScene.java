package gui.scene;

import data.CharacterDef;
import data.LeaderboardEntry;
import data.LeaderboardService;
import data.LevelDef;
import data.PartyMember;
import data.PersonalHistory;
import net.OnlineService;
import gui.view.Theme;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/** 節點選關：左邊是依 levels.json 動態算出的節點樹；右邊是關卡資訊（敵方陣容、首通獎勵）、該關排行榜、開始戰鬥。 */
public class LevelSelectScene extends JPanel implements Scene {

    private static final int BOARD_ROWS = 10;

    private final AppController app;
    private final NodeTreeCanvas canvas = new NodeTreeCanvas();
    private final JLabel levelName = Box.label(" ", Font.BOLD, 22f);
    private final JPanel enemyPanel = new JPanel();
    private final JPanel rewardPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    private final JPanel infoBody = new JPanel(new BorderLayout(14, 8));
    private final JPanel rewardWrap = new JPanel(new BorderLayout());
    private final JPanel boardPanel = new JPanel();
    private final JLabel boardTitle = Box.label("全球排行", Font.BOLD, 15f);
    private final WireButton globalTab = new WireButton("全球排行", WireButton.Kind.LINK);
    private final WireButton personalTab = new WireButton("個人紀錄", WireButton.Kind.LINK);
    private final JPanel meRow = new JPanel(new BorderLayout());
    private boolean globalMode = true;
    private boolean offline;
    private boolean stale;
    private int boardToken;
    private final JLabel startNote = Box.muted(" ");
    private final WireButton startButton = new WireButton("開始戰鬥", WireButton.Kind.BIG);
    private final List<WireButton> viewButtons = new ArrayList<>();
    private LevelDef selected;

    public LevelSelectScene(AppController app) {
        this.app = app;
        setBackground(Theme.BG);
        setLayout(new BorderLayout(14, 12));
        setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));
        top.setOpaque(false);
        WireButton back = new WireButton("← 返回主畫面");
        back.addActionListener(e -> app.showMainMenu());
        WireButton deck = new WireButton("前往隊伍整備");
        deck.addActionListener(e -> app.showDeckBuild(AppRoot.LEVELS));
        top.add(back);
        top.add(Box.label("選擇關卡", Font.BOLD, 22f));
        top.add(deck);
        add(top, BorderLayout.NORTH);

        JScrollPane tree = new JScrollPane(canvas);
        tree.setBorder(BorderFactory.createLineBorder(Theme.INK, 2));
        tree.getViewport().setBackground(Theme.BG);
        gui.view.FlatScrollBarUI.apply(tree);
        add(tree, BorderLayout.CENTER);

        JPanel right = new JPanel(new BorderLayout(0, 10));
        right.setOpaque(false);
        right.setPreferredSize(new Dimension(520, 0));

        Box info = new Box();
        info.setLayout(new BorderLayout(0, 8));
        info.add(levelName, BorderLayout.NORTH);
        infoBody.setOpaque(false);
        enemyPanel.setOpaque(false);
        enemyPanel.setLayout(new BoxLayout(enemyPanel, BoxLayout.Y_AXIS));
        JPanel enemyWrap = new JPanel(new BorderLayout());
        enemyWrap.setOpaque(false);
        enemyWrap.add(Box.label("敵方陣容", Font.PLAIN, 13f), BorderLayout.NORTH);
        enemyWrap.add(enemyPanel, BorderLayout.CENTER);
        infoBody.add(enemyWrap, BorderLayout.CENTER);
        rewardPanel.setOpaque(false);
        rewardWrap.setOpaque(false);
        rewardWrap.add(Box.label("首次通關獎勵", Font.PLAIN, 13f), BorderLayout.NORTH);
        rewardWrap.add(rewardPanel, BorderLayout.CENTER);
        infoBody.add(rewardWrap, BorderLayout.EAST);
        info.add(infoBody, BorderLayout.CENTER);
        right.add(info, BorderLayout.NORTH);

        Box board = new Box();
        board.setLayout(new BorderLayout(0, 6));
        JPanel boardHead = new JPanel(new BorderLayout(10, 0));
        boardHead.setOpaque(false);
        boardHead.add(boardTitle, BorderLayout.CENTER);
        JPanel tabs = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        tabs.setOpaque(false);
        tabs.add(globalTab);
        tabs.add(personalTab);
        boardHead.add(tabs, BorderLayout.EAST);
        board.add(boardHead, BorderLayout.NORTH);
        boardPanel.setOpaque(false);
        boardPanel.setLayout(new BoxLayout(boardPanel, BoxLayout.Y_AXIS));
        JScrollPane sp = new JScrollPane(boardPanel);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(Theme.BG);
        gui.view.FlatScrollBarUI.apply(sp);
        board.add(sp, BorderLayout.CENTER);
        meRow.setOpaque(false);
        meRow.setBorder(BorderFactory.createMatteBorder(2, 0, 0, 0, Theme.INK));
        board.add(meRow, BorderLayout.SOUTH);
        globalTab.addActionListener(e -> setMode(true));
        personalTab.addActionListener(e -> setMode(false));
        right.add(board, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.setOpaque(false);
        bottom.add(startNote, BorderLayout.NORTH);
        startButton.setPreferredSize(new Dimension(0, 64));
        bottom.add(startButton, BorderLayout.CENTER);
        right.add(bottom, BorderLayout.SOUTH);
        add(right, BorderLayout.EAST);

        canvas.onSelect(this::showLevel);
        startButton.addActionListener(e -> {
            if (selected != null) {
                app.showPartySetup(selected);
            }
        });
    }

    @Override
    public void onShow() {
        List<LevelDef> levels = app.data().levels();
        canvas.setLevels(levels);
        canvas.setStates(app.save().clearedLevels(), l -> app.data().isLevelUnlocked(l, app.save()));
        LevelDef pick = null;
        if (selected != null && app.data().level(selected.id()) != null) {
            pick = app.data().level(selected.id());
        }
        if (pick == null) {
            pick = levels.stream().filter(l -> app.data().isLevelUnlocked(l, app.save())
                    && !app.save().clearedLevels().contains(l.id())).findFirst()
                    .orElse(levels.isEmpty() ? null : levels.get(0));
        }
        if (pick != null) {
            canvas.select(pick.id(), false);
            showLevel(pick);
        }
        canvas.revalidate();
    }

    private void showLevel(LevelDef level) {
        selected = level;
        canvas.select(level.id(), false);
        levelName.setText(level.name());

        enemyPanel.removeAll();
        for (int w = 0; w < level.waves().size(); w++) {
          if (level.waves().size() > 1) {
            enemyPanel.add(line("第 " + (w + 1) + " 波", Font.BOLD, 13f));
          }
          for (LevelDef.EnemyEntry e : level.waves().get(w)) {
            CharacterDef c = app.data().character(e.characterId());
            if (c == null) {
                continue;
            }
            enemyPanel.add(line(e.name() + "　HP " + c.hp() + "　速度 " + c.speedMin() + "~" + c.speedMax() + " ×" + c.diceCount(),
                    Font.BOLD, 13f));
            enemyPanel.add(line("　抗性 斬" + c.slashRes() + " 突" + c.pierceRes() + " 打" + c.bluntRes(), Font.PLAIN, 12f));
          }
        }

        rewardPanel.removeAll();
        // 卡牌與角色獎勵合計一個以下時放在敵方陣容右邊；兩個以上改放到下方、每排兩個，免得把敵方陣容擠到被截斷
        boolean many = level.rewardCardIds().size() + level.rewardCharacterIds().size() > 1;
        rewardPanel.setLayout(many ? new GridLayout(0, 2, 8, 6) : new FlowLayout(FlowLayout.LEFT, 8, 0));
        infoBody.remove(rewardWrap);
        infoBody.add(rewardWrap, many ? BorderLayout.SOUTH : BorderLayout.EAST);
        for (String id : level.rewardCardIds()) {
            var card = app.data().card(id);
            if (card == null) {
                continue;
            }
            boolean owned = app.save().unlockedCardIds().contains(id);
            JPanel col = new JPanel();
            col.setOpaque(false);
            col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
            CardTile tile = new CardTile(card).dim(owned);
            tile.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel mark = owned ? Box.muted("（已解鎖）") : Box.label("（尚未取得）", Font.BOLD, 13f);
            mark.setAlignmentX(Component.LEFT_ALIGNMENT);
            col.add(tile);
            col.add(mark);
            rewardPanel.add(col);
        }
        for (String id : level.rewardCharacterIds()) {
            CharacterDef c = app.data().character(id);
            if (c == null) {
                continue;
            }
            boolean owned = app.save().isCharacterUnlocked(id);
            JPanel col = new JPanel();
            col.setOpaque(false);
            col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
            col.add(line("角色：" + c.name(), Font.BOLD, 14f));
            col.add(line("HP " + c.hp() + "　速度 " + c.speedMin() + "~" + c.speedMax() + " ×" + c.diceCount(), Font.PLAIN, 12f));
            JLabel mark = owned ? Box.muted("（已取得）") : Box.label("（尚未取得）", Font.BOLD, 13f);
            mark.setAlignmentX(Component.LEFT_ALIGNMENT);
            col.add(mark);
            rewardPanel.add(col);
        }
        if (rewardPanel.getComponentCount() == 0) {         // 沒有卡牌也沒有角色獎勵
            rewardPanel.add(Box.muted("無"));
        }

        refreshBoard();

        boolean open = app.data().isLevelUnlocked(level, app.save());
        startButton.setEnabled(open);
        startNote.setText(open ? (app.save().clearedLevels().contains(level.id()) ? "已通關，可重複挑戰" : " ")
                : "尚未解鎖：需先通關 " + prerequisiteNames(level));
        revalidate();
        repaint();
    }

    private String prerequisiteNames(LevelDef level) {
        return level.prerequisiteGroups().stream()
                .map(group -> group.stream().map(id -> app.data().level(id) == null ? id : app.data().level(id).name())
                        .collect(Collectors.joining(" 或 ")))
                .collect(Collectors.joining("，且 "));
    }

    private void setMode(boolean global) {
        globalMode = global;
        if (selected != null) {
            refreshBoard();
        }
    }

    /** 依目前分頁重畫右側榜單。全球排行在背景向 Server 查詢（連不上就讀本機快取並標示「離線快取」）。 */
    private void refreshBoard() {
        globalTab.setSelectedLook(globalMode);
        personalTab.setSelectedLook(!globalMode);
        viewButtons.clear();
        boardPanel.removeAll();
        meRow.removeAll();
        final LevelDef level = selected;
        if (level == null) {
            return;
        }
        if (!globalMode) {
            boardTitle.setText("個人紀錄　" + level.name());
            showPersonal(level);
            boardPanel.revalidate();
            boardPanel.repaint();
            meRow.setVisible(false);
            return;
        }
        meRow.setVisible(true);
        boardTitle.setText("全球排行　" + level.name());
        boardPanel.add(line("讀取中…", Font.PLAIN, 13f));
        final int token = ++boardToken;
        app.online().fetchBoardAsync(level.id(), app.save(), BOARD_ROWS, result -> javax.swing.SwingUtilities.invokeLater(() -> {
            if (token == boardToken && globalMode && selected == level) {
                showGlobal(level, result);
            }
        }));
        boardPanel.revalidate();
        boardPanel.repaint();
    }

    private void showGlobal(LevelDef level, OnlineService.BoardResult result) {
        offline = result.offline();
        stale = result.stale();
        boardTitle.setText("全球排行　" + level.name() + (offline ? "　（離線快取）" : stale ? "　（暫時無法更新，顯示快取）" : ""));
        boardPanel.removeAll();
        viewButtons.clear();
        LeaderboardService.Board board = result.board();
        if (board.top().isEmpty()) {
            boardPanel.add(line(offline ? "伺服器離線，沒有可用的快取"
                    : stale ? "伺服器暫時無法回應，沒有可用的快取" : "尚無紀錄", Font.PLAIN, 13f));
        }
        int rank = 1;
        String me = app.save().displayName();
        for (LeaderboardEntry entry : board.top()) {
            boardPanel.add(boardRow("#" + rank++, entry.displayName() + (entry.displayName().equals(me) ? "（你）" : ""),
                    entry.turns() + " 回合", entry.displayName().equals(me), entry.displayName() + " 的隊伍　" + entry.turns() + " 回合",
                    entry.party()));
            boardPanel.add(javax.swing.Box.createVerticalStrut(4));
        }
        // 分隔線（meRow 上緣的粗線）+ 固定在底部的「我的排名」
        meRow.removeAll();
        if (board.mine() != null) {
            LeaderboardEntry mine = board.mine();
            meRow.add(boardRow("#" + board.myRank(), mine.displayName(), mine.turns() + " 回合", true,
                    mine.displayName() + " 的隊伍　" + mine.turns() + " 回合", mine.party()), BorderLayout.CENTER);
        } else {
            JLabel none = Box.label("尚無通關紀錄", Font.PLAIN, 14f);
            none.setBorder(BorderFactory.createEmptyBorder(8, 4, 8, 4));
            meRow.add(none, BorderLayout.CENTER);
        }
        boardPanel.revalidate();
        boardPanel.repaint();
        meRow.revalidate();
        meRow.repaint();
    }

    private void showPersonal(LevelDef level) {
        List<PersonalHistory.Record> records = app.online().history().forLevel(app.save().transferCode(), level.id());
        if (records.isEmpty()) {
            boardPanel.add(line("尚無通關紀錄", Font.PLAIN, 13f));
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm");
        int rank = 1;
        for (PersonalHistory.Record r : records) {
            String when = fmt.format(new Date(r.timestamp())) + switch (r.uploadState()) {
                case SYNCED -> "";
                case PENDING -> "　待上傳";
                case REJECTED -> "　未被接受";
                case LOCAL_ONLY -> "　僅本機";
            };
            boardPanel.add(boardRow("#" + rank++, when, r.turns() + " 回合", false,
                    app.save().displayName() + " 的隊伍　" + r.turns() + " 回合", r.party()));
            boardPanel.add(javax.swing.Box.createVerticalStrut(4));
        }
    }

    private JPanel boardRow(String rankText, String name, String turnsText, boolean bold, String partyTitle,
                            List<PartyMember> party) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        row.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.GRAY_LIGHT));
        int style = bold ? Font.BOLD : Font.PLAIN;
        JLabel rk = Box.label(rankText, style, 14f);
        rk.setPreferredSize(new Dimension(40, 24));
        row.add(rk, BorderLayout.WEST);
        JPanel mid = new JPanel(new BorderLayout(8, 0));
        mid.setOpaque(false);
        mid.add(Box.label(name, style, 14f), BorderLayout.CENTER);
        mid.add(Box.label(turnsText, style, 14f), BorderLayout.EAST);
        row.add(mid, BorderLayout.CENTER);
        WireButton view = new WireButton("查看隊伍", WireButton.Kind.LINK);
        view.addActionListener(e -> app.root().pushOverlay(
                new PartyOverlay(app.data(), partyTitle, party, app.root()::popOverlay)));
        viewButtons.add(view);
        row.add(view, BorderLayout.EAST);
        return row;
    }

    private static JLabel line(String text, int style, float size) {
        JLabel l = Box.label(text, style, size);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    // 檢查用
    public NodeTreeCanvas canvas() { return canvas; }
    public LevelDef selected() { return selected; }
    public WireButton startButton() { return startButton; }
    public List<WireButton> viewButtons() { return viewButtons; }
    public JLabel levelNameLabel() { return levelName; }
    public JPanel rewardPanel() { return rewardPanel; }
    /** 獎勵區目前在關卡資訊中的位置：BorderLayout.EAST（敵方陣容右邊）或 BorderLayout.SOUTH（下方）。 */
    public Object rewardPlacement() { return ((BorderLayout) infoBody.getLayout()).getConstraints(rewardWrap); }
    public JPanel boardPanel() { return boardPanel; }
    public JPanel meRow() { return meRow; }
    public JLabel boardTitleLabel() { return boardTitle; }
    public WireButton globalTab() { return globalTab; }
    public WireButton personalTab() { return personalTab; }
    public boolean isGlobalMode() { return globalMode; }
    public boolean isOffline() { return offline; }
    public boolean isStale() { return stale; }
    public JLabel startNoteLabel() { return startNote; }
}
