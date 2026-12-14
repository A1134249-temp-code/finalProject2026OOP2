package gui.scene;

import data.PlayerSave;
import gui.view.Theme;
import net.OnlineService;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;

/** 主畫面：正中央標題與三顆主選單按鈕；左上玩家名稱#Tag；左下固定繼承碼（可複製 / 輸入）與雲端備份狀態；右下木偶訓練場。 */
public class MainMenuScene extends JPanel implements Scene {

    private final AppController app;
    private final JLabel playerLabel = Box.label("", Font.PLAIN, 16f);
    private final JLabel feedback = Box.muted(" ");
    private final JLabel codeLabel = Box.label("", Font.BOLD, 15f);
    private final JLabel cloudLabel = Box.muted(" ");
    private final JLabel dataLabel = Box.muted(" ");
    private final WireButton startButton = new WireButton("開始遊戲", WireButton.Kind.BIG);
    private final WireButton tutorialButton = new WireButton("新手教學", WireButton.Kind.BIG);
    private final JLabel tutorialHint = Box.muted("第一次玩？建議先從「新手教學」開始");
    private final WireButton deckButton = new WireButton("隊伍整備", WireButton.Kind.BIG);
    private final WireButton exitButton = new WireButton("離開遊戲", WireButton.Kind.BIG);
    private final WireButton renameButton = new WireButton("修改名稱", WireButton.Kind.LINK);
    private final WireButton copyButton = new WireButton("複製繼承碼", WireButton.Kind.LINK);
    private final WireButton inputButton = new WireButton("輸入繼承碼", WireButton.Kind.LINK);
    private final WireButton sandboxButton = new WireButton("木偶訓練場", WireButton.Kind.LINK);
    private final WireButton integrityButton = new WireButton("檢查遊戲資料", WireButton.Kind.LINK);
    private final WireButton helpButton = new WireButton("說明", WireButton.Kind.LINK);
    private Timer feedbackTimer;

    public MainMenuScene(AppController app) {
        this.app = app;
        setBackground(Theme.BG);
        setLayout(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(18, 24, 18, 24));

        // 左上：玩家
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.setOpaque(false);
        top.add(Box.label("玩家：", Font.PLAIN, 16f));
        top.add(playerLabel);
        top.add(renameButton);
        add(top, BorderLayout.NORTH);

        // 中央：標題 + 按鈕
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        JLabel title = Box.label("骰子交鋒", Font.BOLD, 64f);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel sub = Box.muted("DICE CLASH");
        sub.setAlignmentX(Component.CENTER_ALIGNMENT);
        center.add(javax.swing.Box.createVerticalGlue());
        center.add(title);
        center.add(sub);
        center.add(javax.swing.Box.createVerticalStrut(32));
        tutorialHint.setAlignmentX(Component.CENTER_ALIGNMENT);
        center.add(tutorialHint);
        center.add(javax.swing.Box.createVerticalStrut(12));
        for (WireButton b : new WireButton[]{startButton, tutorialButton, deckButton, exitButton}) {
            b.setPreferredSize(new Dimension(280, 58));
            b.setMaximumSize(new Dimension(280, 58));
            b.setAlignmentX(Component.CENTER_ALIGNMENT);
            center.add(b);
            center.add(javax.swing.Box.createVerticalStrut(16));
        }
        center.add(javax.swing.Box.createVerticalGlue());
        add(center, BorderLayout.CENTER);

        // 底部：左 繼承碼，右 木偶訓練場
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        JPanel code = new JPanel();
        code.setOpaque(false);
        code.setLayout(new BoxLayout(code, BoxLayout.Y_AXIS));
        JPanel codeTitle = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        codeTitle.setOpaque(false);
        codeTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        codeTitle.add(Box.muted("繼承碼"));
        codeTitle.add(codeLabel);
        JPanel codeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        codeRow.setOpaque(false);
        codeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        codeRow.add(copyButton);
        codeRow.add(inputButton);
        feedback.setAlignmentX(Component.LEFT_ALIGNMENT);
        code.add(codeTitle);
        code.add(codeRow);
        code.add(cloudLabel);
        code.add(dataLabel);
        code.add(feedback);
        cloudLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        dataLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        bottom.add(code, BorderLayout.WEST);
        JPanel sb = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        sb.setOpaque(false);
        sb.add(helpButton);
        sb.add(javax.swing.Box.createHorizontalStrut(16));
        sb.add(integrityButton);
        sb.add(javax.swing.Box.createHorizontalStrut(16));
        sb.add(sandboxButton);
        bottom.add(sb, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);

        startButton.addActionListener(e -> app.showLevelSelect());
        tutorialButton.addActionListener(e -> app.startTutorial());
        deckButton.addActionListener(e -> app.showDeckBuild());
        exitButton.addActionListener(e -> app.exitGame());
        sandboxButton.addActionListener(e -> app.showSandboxSetup());
        integrityButton.addActionListener(e -> app.showIntegrityCheck());
        helpButton.addActionListener(e -> app.showManual());
        renameButton.addActionListener(e -> openRename());
        copyButton.addActionListener(e -> flash(app.copyTransferCode()));
        inputButton.addActionListener(e -> openImport());
    }

    @Override
    public void onShow() {
        playerLabel.setText(app.save().displayName());
        codeLabel.setText(app.save().transferCode());
        // 還沒通關任何關卡 = 新玩家：提示先玩教學（保留空白高度，按鈕位置不跳動）
        tutorialHint.setText(app.save().clearedLevels().isEmpty() ? "第一次玩？建議先從「新手教學」開始" : " ");
        updateCloud(app.online().status());
        updateData(app.online().dataStatus());
        feedback.setText(" ");
    }

    /** 遊戲資料狀態（可從背景執行緒呼叫）。 */
    public void updateData(net.DataSyncStatus status) {
        javax.swing.SwingUtilities.invokeLater(() -> dataLabel.setText(status.label()));
    }

    /** 雲端備份狀態（可從背景執行緒呼叫）。 */
    public void updateCloud(OnlineService.CloudStatus status) {
        String text = switch (status) {
            case SYNCED -> "雲端備份：已同步";
            case PENDING -> "雲端備份：同步中…";
            case OFFLINE -> "雲端備份：尚未同步（伺服器離線，稍後自動補上）";
            case UNKNOWN -> " ";
        };
        javax.swing.SwingUtilities.invokeLater(() -> cloudLabel.setText(text));
    }

    /** 簡短文字回饋，幾秒後自動消失。 */
    private void flash(String text) {
        feedback.setText(text);
        if (feedbackTimer != null) {
            feedbackTimer.stop();
        }
        feedbackTimer = new Timer(2500, e -> feedback.setText(" "));
        feedbackTimer.setRepeats(false);
        feedbackTimer.start();
    }

    private void openRename() {
        PlayerSave s = app.save();
        TextPanel panel = TextPanel.sync("修改名稱", s.playerName(), false, text -> {
            String problem = app.rename(text);
            if (problem == null) {
                playerLabel.setText(app.save().displayName());
            }
            return problem;
        }, app.root()::popOverlay);
        app.root().pushOverlay(panel);
        panel.focusInput();
    }

    private void openImport() {
        TextPanel panel = new TextPanel("輸入繼承碼", "", false, (text, done) ->
                app.importTransferCode(text, problem -> {
                    if (problem == null) {
                        onShow();
                        flash("繼承成功：" + app.save().displayName());
                    }
                    done.accept(problem);
                }), app.root()::popOverlay);
        app.root().pushOverlay(panel);
        panel.focusInput();
    }

    // 檢查用
    public JLabel playerLabel() { return playerLabel; }
    public JLabel feedbackLabel() { return feedback; }
    public JLabel codeLabel() { return codeLabel; }
    public JLabel cloudLabel() { return cloudLabel; }
    public JLabel dataLabel() { return dataLabel; }
    public WireButton startButton() { return startButton; }
    public WireButton tutorialButton() { return tutorialButton; }
    public JLabel tutorialHint() { return tutorialHint; }
    public WireButton deckButton() { return deckButton; }
    public WireButton exitButton() { return exitButton; }
    public WireButton renameButton() { return renameButton; }
    public WireButton copyButton() { return copyButton; }
    public WireButton inputButton() { return inputButton; }
    public WireButton sandboxButton() { return sandboxButton; }
    public WireButton integrityButton() { return integrityButton; }

    public WireButton helpButton() { return helpButton; }
}
