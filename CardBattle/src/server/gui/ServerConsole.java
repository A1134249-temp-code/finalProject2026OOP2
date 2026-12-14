package server.gui;

import data.DataException;
import data.LeaderboardEntry;
import gui.scene.WireButton;
import gui.view.Theme;
import data.DataFingerprint;
import server.DataEditor;
import server.EditSession;
import server.VersionInfo;
import server.GameDataRepository;
import server.GameServer;
import server.ServerEvent;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JSplitPane;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Server 管理介面：單一視窗、上方頁籤、白底黑框灰階。
 * 只依賴 GameServer 的公開 API ＋ gui.view.Theme ＋ gui.scene.WireButton，不讀寫 Client 的 resources/。
 * 表格資料的轉換在 {@link ConsoleModel}（無螢幕可測）。
 *
 * 執行緒：事件由連線執行緒送出，監聽器一律 SwingUtilities.invokeLater；總覽每秒用 javax.swing.Timer 刷新；
 * 表格在切換頁籤或按「重新整理」時讀取。GameServer 一個實例只啟動一次：「停止」= close()，「啟動」= 建立新的實例
 * （榜單與存檔都在檔案裡，新實例會重新讀入）。關閉視窗時停止伺服器並結束程式。
 */
public final class ServerConsole {

    /** 啟動參數：資料夾、遊戲資料夾、伺服器參數、初始埠號。 */
    public record Launch(Path store, Path dataDir, GameServer.Options options, int port) {
    }

    private final Launch launch;
    private final EventLog log = new EventLog();
    // 事件很多時（多個 Client 同時連線）不要每筆都重組整個日誌：先標記，最多每 200 ms 刷新一次
    private final java.util.concurrent.atomic.AtomicBoolean logDirty = new java.util.concurrent.atomic.AtomicBoolean();
    private final javax.swing.Timer logTimer = new javax.swing.Timer(200, e -> {
        if (logDirty.getAndSet(false)) {
            refreshLog();
        }
    });
    private final Consumer<ServerEvent> listener = e -> {
        log.add(e);
        logDirty.set(true);
    };
    private GameServer server;

    private final JFrame frame = new JFrame("骰子交鋒 Server 管理介面");
    private final JTabbedPane tabs = new JTabbedPane();
    // 總覽
    private final DefaultTableModel overviewModel = table(new String[]{"項目", "內容"});
    private final JTextField portField = new JTextField(6);
    private final WireButton startButton = new WireButton("啟動");
    private final WireButton stopButton = new WireButton("停止");
    // 事件日誌
    private final JTextArea logArea = new JTextArea();
    private final Map<ServerEvent.Kind, JCheckBox> filters = new EnumMap<>(ServerEvent.Kind.class);
    // 遊戲資料
    private final DefaultTableModel filesModel = table(new String[]{"檔名", "指紋（前 16 碼）", "大小"});
    private final JLabel dataSummary = new JLabel(" ");
    private final JTextArea dataWarnings = readOnlyArea();
    private final JPanel versionsPanel = new JPanel();
    // 遊戲資料 → 編輯（文字編輯器 + 驗證後才套用；模型在 server.DataEditor）
    private DataEditor editor;
    private final JComboBox<String> fileChoice = new JComboBox<>(DataFingerprint.FILES.toArray(new String[0]));
    private final JTextArea editArea = new JTextArea();
    private final JTextArea resultArea = readOnlyArea();
    private final WireButton templateButton = new WireButton("插入範本");
    private final WireButton formatHelpButton = new WireButton("格式說明");
    private HelpPanel helpPanel;
    private final WireButton validateButton = new WireButton("驗證");
    private final WireButton applyButton = new WireButton("套用");
    private final WireButton discardButton = new WireButton("放棄修改");
    private final JTextField refField = new JTextField(14);
    private final WireButton refButton = new WireButton("檢查引用");
    private String loadedFile;               // 編輯區目前載入的檔案
    private EditSession session;             // 三個檔案的編輯內容（驗證 / 套用都三個一起處理）
    private boolean loadingText;             // 程式正在把內容放進編輯區（不要當成使用者的修改）
    private boolean busy;                    // 套用 / 還原 / 重新載入進行中：鎖住編輯區與所有會改資料的按鈕
    private String shownVersion;             // 「遊戲資料」頁目前顯示的線上版本（還原時的基準）
    private final WireButton reloadButton = new WireButton("重新載入資料");
    // 排行榜
    private final DefaultListModel<String> levelModel = new DefaultListModel<>();
    private final JList<String> levelList = new JList<>(levelModel);
    private final DefaultTableModel boardModel = table(ConsoleModel.BOARD_COLUMNS);
    private final JTable boardTable = new JTable(boardModel);
    private final JTextArea partyArea = readOnlyArea();
    private List<LeaderboardEntry> boardEntries = List.of();
    // 雲端存檔
    private final DefaultTableModel cloudModel = table(ConsoleModel.CLOUD_COLUMNS);
    private final JCheckBox showFullCode = new JCheckBox("顯示完整繼承碼");

    public ServerConsole(Launch launch) {
        this.launch = launch;
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopServer();
                frame.dispose();
                System.exit(0);
            }
        });
        logTimer.start();
        tabs.setBackground(Theme.BG);
        tabs.addTab("總覽", overviewTab());
        tabs.addTab("事件日誌", logTab());
        tabs.addTab("遊戲資料", dataTab());
        tabs.addTab("排行榜", boardTab());
        tabs.addTab("雲端存檔", cloudTab());
        helpPanel = new HelpPanel(manualDir(launch.store()));
        tabs.addTab("說明", helpPanel);
        tabs.addChangeListener(e -> refreshSelectedTab());
        frame.getContentPane().setBackground(Theme.BG);
        frame.add(tabs);
        frame.setSize(new Dimension(1180, 760));
        frame.setLocationByPlatform(true);
        portField.setText(String.valueOf(launch.port()));
        new Timer(1000, e -> refreshOverview()).start();
    }

    /** 手冊放在 Server 的資料夾底下（store/manual/），和 Client 的 resources/ 分開。 */
    public static Path manualDir(Path store) {
        return store.resolve("manual");
    }

    /**
     * 由 GameServer --gui 透過反射呼叫（server 套件不直接依賴 server.gui，無頭模式不會載入 Swing）。
     * 若 GraphicsEnvironment.isHeadless() 為 true，印出警告並回傳 false（呼叫端改用無頭模式）。
     */
    public static boolean tryLaunch(Path store, Path dataDir, GameServer.Options options, int port) {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("[Server] 目前環境沒有螢幕（headless），--gui 改用無頭模式");
            return false;
        }
        launch(store, dataDir, options, port);
        return true;
    }

    public static void launch(Path store, Path dataDir, GameServer.Options options, int port) {
        SwingUtilities.invokeLater(() -> {
            ServerConsole c = new ServerConsole(new Launch(store, dataDir, options, port));
            c.frame.setVisible(true);
            c.startServer();
        });
    }

    // ------------------------------------------------------------------ 啟動 / 停止
    void startServer() {
        if (server != null && server.isRunning()) {
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(frame, "埠號必須是整數", "無法啟動", JOptionPane.ERROR_MESSAGE);
            return;
        }
        try {
            GameDataRepository repo = new GameDataRepository(launch.dataDir(), launch.store().resolve("gamedata_versions"));
            GameServer s = new GameServer(port, launch.store(), repo, launch.options(), null);
            s.setLogger(line -> System.out.println("[Server] " + line));
            s.addEventListener(listener);
            s.start();
            server = s;
            editor = new DataEditor(s);
            session = new EditSession(editor);
            loadedFile = null;
        } catch (DataException | IOException e) {
            JOptionPane.showMessageDialog(frame, e.getMessage(), "無法啟動", JOptionPane.ERROR_MESSAGE);
        }
        refreshOverview();
        refreshSelectedTab();
    }

    void stopServer() {
        if (server != null) {
            server.close();
            server.removeEventListener(listener);
        }
        refreshOverview();
    }

    // ------------------------------------------------------------------ 頁籤
    private JComponent overviewTab() {
        JPanel p = panel();
        JTable t = new JTable(overviewModel);
        style(t);
        t.getColumnModel().getColumn(0).setMaxWidth(160);
        p.add(scroll(t), BorderLayout.CENTER);
        JPanel bar = bar();
        bar.add(new JLabel("埠號"));
        bar.add(portField);
        bar.add(startButton);
        bar.add(stopButton);
        startButton.addActionListener(e -> startServer());
        stopButton.addActionListener(e -> stopServer());
        p.add(bar, BorderLayout.SOUTH);
        return p;
    }

    private JComponent logTab() {
        JPanel p = panel();
        JPanel bar = bar();
        for (ServerEvent.Kind k : ServerEvent.Kind.values()) {
            JCheckBox box = new JCheckBox("[" + k.label() + "]", true);
            box.setOpaque(false);
            box.addActionListener(e -> refreshLog());
            filters.put(k, box);
            bar.add(box);
        }
        WireButton clear = new WireButton("清除畫面");
        clear.addActionListener(e -> {
            log.clear();
            refreshLog();
        });
        bar.add(clear);
        p.add(bar, BorderLayout.NORTH);
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        p.add(scroll(logArea), BorderLayout.CENTER);
        return p;
    }

    private JComponent dataTab() {
        JPanel left = new JPanel(new BorderLayout(0, 8));
        left.setOpaque(false);
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        dataSummary.setVerticalAlignment(JLabel.TOP);
        top.add(dataSummary, BorderLayout.NORTH);
        JTable t = new JTable(filesModel);
        style(t);
        JScrollPane files = scroll(t);
        files.setPreferredSize(new Dimension(400, 100));
        top.add(files, BorderLayout.CENTER);
        left.add(top, BorderLayout.NORTH);
        JPanel lists = new JPanel(new GridLayout(2, 1, 0, 8));
        lists.setOpaque(false);
        lists.add(titled("載入警告", dataWarnings));
        versionsPanel.setLayout(new javax.swing.BoxLayout(versionsPanel, javax.swing.BoxLayout.Y_AXIS));
        versionsPanel.setBackground(Theme.BG);
        lists.add(titled("保留的歷史版本", versionsPanel));
        left.add(lists, BorderLayout.CENTER);
        JPanel bar = bar();
        reloadButton.addActionListener(e -> reloadData());
        bar.add(reloadButton);
        left.add(bar, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, editorPanel());
        split.setResizeWeight(0.4);
        split.setDividerLocation(470);
        split.setBorder(null);
        split.setOpaque(false);
        JPanel p = panel();
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    /** 編輯區塊：檔案選擇 / 等寬編輯區 / 插入範本 / 驗證 / 套用 / 放棄修改 / 結果 / 檢查引用。 */
    private JComponent editorPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setOpaque(false);
        JPanel bar = new JPanel(new GridLayout(2, 1, 0, 2));
        bar.setOpaque(false);
        JPanel row1 = bar();
        row1.add(new JLabel("編輯"));
        row1.add(fileChoice);
        row1.add(templateButton);
        row1.add(formatHelpButton);
        JPanel row2 = bar();
        row2.add(validateButton);
        row2.add(applyButton);
        row2.add(discardButton);
        bar.add(row1);
        bar.add(row2);
        p.add(bar, BorderLayout.NORTH);
        editArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        editArea.setTabSize(2);
        p.add(scroll(editArea), BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.setOpaque(false);
        JScrollPane result = scroll(resultArea);
        result.setPreferredSize(new Dimension(500, 150));
        bottom.add(result, BorderLayout.CENTER);
        JPanel refs = bar();
        refs.add(new JLabel("id"));
        refs.add(refField);
        refs.add(refButton);
        bottom.add(refs, BorderLayout.SOUTH);
        p.add(bottom, BorderLayout.SOUTH);

        // 下拉選單在有修改的檔案後面標「（已修改）」：切換檔案不會丟掉其他檔案的修改
        fileChoice.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                   boolean selected, boolean focus) {
                String name = String.valueOf(value);
                String text = session != null && value != null && session.isDirty(name) ? name + "（已修改）" : name;
                return super.getListCellRendererComponent(list, text, index, selected, focus);
            }
        });
        fileChoice.setPrototypeDisplayValue("characters.json（已修改）");   // 寬度留給「（已修改）」標記
        applyButton.setEnabled(false);
        fileChoice.addActionListener(e -> switchFile());
        templateButton.addActionListener(e -> {
            editArea.insert(DataEditor.template((String) fileChoice.getSelectedItem()), editArea.getCaretPosition());
            editArea.requestFocusInWindow();
        });
        formatHelpButton.addActionListener(e -> {
            helpPanel.showFormatFor((String) fileChoice.getSelectedItem());
            tabs.setSelectedComponent(helpPanel);
        });
        validateButton.addActionListener(e -> validateEdit());
        applyButton.addActionListener(e -> applyEdit());
        discardButton.addActionListener(e -> discardEdits());
        refButton.addActionListener(e -> showReferences());
        refField.addActionListener(e -> showReferences());
        editArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void changed() {
                if (loadingText || session == null || loadedFile == null) {
                    return;
                }
                session.setText(loadedFile, editArea.getText());       // 每個檔案的修改都留在 session 裡
                updateEditorState();
            }

            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                changed();
            }
        });
        return p;
    }

    /** 驗證之後又改了任何一個檔案，就要重新驗證才能套用。 */
    private void updateEditorState() {
        applyButton.setEnabled(!busy && session != null && session.canApply());
        fileChoice.repaint();
    }

    private void switchFile() {
        String file = (String) fileChoice.getSelectedItem();
        if (session == null || file == null || file.equals(loadedFile)) {
            return;
        }
        showFile(file);
    }

    /** 把 session 中某個檔案的編輯內容放進編輯區。 */
    private void showFile(String file) {
        loadedFile = file;
        loadingText = true;
        try {
            if (!file.equals(fileChoice.getSelectedItem())) {
                fileChoice.setSelectedItem(file);
            }
            editArea.setText(session.text(file));
            editArea.setCaretPosition(0);
        } finally {
            loadingText = false;
        }
        updateEditorState();
    }

    /** 開始一個新的編輯工作：三個檔案都載入目前的線上版本。 */
    private void resetSession(String message) {
        session.reset();
        showFile(loadedFile == null ? (String) fileChoice.getSelectedItem() : loadedFile);
        resultArea.setText(message != null ? message : "已載入線上版本 " + editor.currentShortVersion()
                + " 的三個檔案。可以切換檔案分別修改，「驗證」與「套用」會三個檔案一起處理。");
    }

    /** 放棄修改：三個檔案的修改全部放棄（不只目前顯示的檔案）。 */
    private void discardEdits() {
        if (session == null || busy) {
            return;
        }
        List<String> dirty = session.dirtyFiles();
        if (!dirty.isEmpty() && JOptionPane.showConfirmDialog(frame, "放棄 " + String.join("、", dirty)
                        + " 的所有修改，重新載入線上版本？", "放棄修改", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        resetSession(null);
    }

    private void validateEdit() {
        if (session == null || busy) {
            return;
        }
        Map<String, String> texts = session.drafts();
        List<String> dirty = session.dirtyFiles();
        resultArea.setText("驗證中（三個檔案一起）…");
        runInBackground(() -> editor.validateAll(texts), v -> {
            session.recordValidation(texts, v);
            resultArea.setText("驗證範圍：cards.json、characters.json、levels.json（有修改："
                    + (dirty.isEmpty() ? "無" : String.join("、", dirty)) + "）\n" + ConsoleModel.validationText(v));
            resultArea.setCaretPosition(0);
            updateEditorState();
        });
    }

    private void applyEdit() {
        if (session == null || busy || !session.canApply()) {
            return;
        }
        // 選填備註：寫進新版本的 meta.json，版本清單顯示成「v12 … （備註）」。取消 = 不套用
        String note = JOptionPane.showInputDialog(frame, "這次修改的備註（選填，可以留空）：\n例如「粉碎打擊上限 9 → 8」",
                "套用 " + String.join("、", session.dirtyFiles()), JOptionPane.PLAIN_MESSAGE);
        if (note == null) {
            return;
        }
        Map<String, String> texts = session.drafts();
        String base = session.baseVersion();
        Map<String, String> accepted = session.acceptedDiskCopy();
        String reason = session.reason();
        setBusy(true, "套用中：三個檔案寫入暫存資料夾、完整驗證、替換檔案、重新載入…");
        runInBackground(() -> editor.applyAll(texts, reason, base, accepted, note.trim()), r -> {
            setBusy(false, null);
            session.afterApply(r);
            if (r.ok()) {
                showFile(loadedFile);
            }
            resultArea.setText(ConsoleModel.applyText(r));
            resultArea.setCaretPosition(0);
            refreshData();
        });
    }

    private void restoreVersion(VersionInfo v) {
        if (editor == null || busy) {
            return;
        }
        if (JOptionPane.showConfirmDialog(frame, "以 " + v.line() + "\n取代目前的線上版本 "
                        + server.repository().labelOf(server.repository().current().version()) + "？\n"
                        + "還原後 " + v.label() + " 會再次上線（不會產生新的版本號），Client 會照常同步；編輯區三個檔案尚未套用的修改都會被放棄。",
                "還原此版本", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        setBusy(true, "還原中：" + v.label() + "…");
        String base = shownVersion;
        runInBackground(() -> editor.restore(v.name(), base), r -> {
            setBusy(false, null);
            if (r.ok()) {
                resetSession(null);
            }
            resultArea.setText(ConsoleModel.applyText(r));
            refreshData();
        });
    }

    private void showReferences() {
        if (editor == null) {
            return;
        }
        String id = refField.getText().trim();
        List<String> refs = editor.references(id);
        resultArea.setText(refs.isEmpty() ? "沒有任何地方引用「" + id + "」（可以安全刪除）"
                : "引用「" + id + "」的地方（" + refs.size() + " 處，刪除前請先清掉）：\n- " + String.join("\n- ", refs));
        resultArea.setCaretPosition(0);
    }

    /** 套用 / 還原期間鎖住編輯區與所有會改資料的按鈕，避免重複送出。 */
    private void setBusy(boolean on, String message) {
        busy = on;
        editArea.setEditable(!on);
        fileChoice.setEnabled(!on);
        templateButton.setEnabled(!on);
        validateButton.setEnabled(!on);
        discardButton.setEnabled(!on);
        applyButton.setEnabled(false);
        reloadButton.setEnabled(!on);
        for (java.awt.Component c : versionsPanel.getComponents()) {
            setEnabledDeep(c, !on);
        }
        if (message != null) {
            resultArea.setText(message);
        }
    }

    private static void setEnabledDeep(java.awt.Component c, boolean on) {
        if (c instanceof WireButton b) {
            b.setEnabled(on && !Boolean.TRUE.equals(b.getClientProperty("current")));
        }
        if (c instanceof java.awt.Container ct) {
            for (java.awt.Component child : ct.getComponents()) {
                setEnabledDeep(child, on);
            }
        }
    }

    /** 寫檔與載入在背景執行緒，結果回到 EDT。 */
    private static <T> void runInBackground(java.util.function.Supplier<T> work, Consumer<T> done) {
        Thread t = new Thread(() -> {
            T result = work.get();
            SwingUtilities.invokeLater(() -> done.accept(result));
        }, "console-data");
        t.setDaemon(true);
        t.start();
    }

    private JComponent boardTab() {
        JPanel p = panel();
        levelList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        levelList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                refreshBoard();
            }
        });
        JScrollPane left = scroll(levelList);
        left.setPreferredSize(new Dimension(160, 300));
        p.add(left, BorderLayout.WEST);
        style(boardTable);
        boardTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        boardTable.getSelectionModel().addListSelectionListener(e -> showParty());
        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.setOpaque(false);
        center.add(scroll(boardTable), BorderLayout.CENTER);
        JScrollPane party = scroll(partyArea);
        party.setPreferredSize(new Dimension(500, 120));
        center.add(party, BorderLayout.SOUTH);
        p.add(center, BorderLayout.CENTER);
        JPanel bar = bar();
        WireButton refresh = new WireButton("重新整理");
        refresh.addActionListener(e -> refreshLevels());
        WireButton remove = new WireButton("刪除選取紀錄");
        remove.addActionListener(e -> removeSelected());
        bar.add(refresh);
        bar.add(remove);
        p.add(bar, BorderLayout.SOUTH);
        return p;
    }

    private JComponent cloudTab() {
        JPanel p = panel();
        JTable t = new JTable(cloudModel);
        style(t);
        p.add(scroll(t), BorderLayout.CENTER);
        JPanel bar = bar();
        showFullCode.setOpaque(false);
        showFullCode.addActionListener(e -> refreshCloud());
        WireButton refresh = new WireButton("重新整理");
        refresh.addActionListener(e -> refreshCloud());
        bar.add(showFullCode);
        bar.add(refresh);
        p.add(bar, BorderLayout.SOUTH);
        return p;
    }

    // ------------------------------------------------------------------ 刷新
    private boolean running() {
        return server != null && server.isRunning();
    }

    private void refreshSelectedTab() {
        switch (tabs.getSelectedIndex()) {
            case 2 -> refreshData();
            case 3 -> refreshLevels();
            case 4 -> refreshCloud();
            default -> refreshOverview();
        }
    }

    private void refreshOverview() {
        fill(overviewModel, ConsoleModel.overview(server));
        boolean on = running();
        portField.setEditable(!on);
        startButton.setEnabled(!on);
        stopButton.setEnabled(on);
    }

    private void refreshLog() {
        Set<ServerEvent.Kind> shown = EnumSet.noneOf(ServerEvent.Kind.class);
        filters.forEach((k, box) -> {
            if (box.isSelected()) {
                shown.add(k);
            }
        });
        logArea.setText(String.join("\n", log.lines(shown)));
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private void refreshData() {
        if (server == null) {
            return;
        }
        GameDataRepository.Snapshot snap = server.repository().current();
        shownVersion = snap.version();
        dataSummary.setText(ConsoleModel.dataSummary(snap.data()) + "　現行版本 " + server.repository().describe(snap.version()));
        fill(filesModel, ConsoleModel.dataFiles(snap));
        List<String> warnings = snap.data().loadWarnings();
        dataWarnings.setText(warnings.isEmpty() ? "（沒有警告）" : String.join("\n", warnings));
        versionsPanel.removeAll();
        for (VersionInfo v : server.repository().versions()) {
            // 兩行：「v12（…再次上線）　時間　來源」/「差異摘要　（備註）　指紋前 8 碼（灰色小字）」
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
            row.setOpaque(false);
            row.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
            boolean isCurrent = v.version().equals(snap.version());
            String detail = v.detail().isEmpty() ? "—" : v.detail();
            JLabel label = new JLabel("<html>" + (isCurrent ? "<b>［線上］" : "") + esc(v.head()) + (isCurrent ? "</b>" : "")
                    + "<br>" + esc(detail) + "　<font color='#A9A9A9' size='-2'>" + v.fp8() + "</font></html>");
            label.setFont(label.getFont().deriveFont(Font.PLAIN, 12f));
            WireButton restore = new WireButton("還原此版本");
            restore.putClientProperty("current", isCurrent);
            restore.setEnabled(!isCurrent && !busy);
            restore.addActionListener(e -> restoreVersion(v));
            row.add(restore);
            row.add(label);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));   // 不要被 BoxLayout 拉高
            versionsPanel.add(row);
        }
        versionsPanel.revalidate();
        versionsPanel.repaint();
        if (editor == null || editor.isApplying() || busy) {
            return;
        }
        if (loadedFile == null && session != null) {
            resetSession(null);
        }
    }

    /** 重新載入 gamedata/：在背景執行（與套用共用資料倉儲的鎖），期間鎖住編輯區與所有會改資料的按鈕。 */
    private void reloadData() {
        if (server == null || busy) {
            return;
        }
        setBusy(true, "重新載入資料中…");
        GameServer s = server;
        runInBackground(s::reloadData, r -> {
            setBusy(false, null);
            refreshData();
            if (!r.ok()) {
                showReloadFailure(r);
                return;
            }
            if (session != null) {
                // 逐檔整理：沒修改 / 修改後和新線上版本相同 -> 換成新內容；和新版本不同的修改才保留並提示
                EditSession.Rebase rb = session.rebase();
                showFile(loadedFile);
                if (!rb.kept().isEmpty()) {
                    resultArea.setText(ConsoleModel.rebaseText(rb, s.repository().labelOf(s.repository().current().version())));
                }
            }
            JOptionPane.showMessageDialog(frame, r.message(), "重新載入資料", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /**
     * 重新載入失敗：列出磁碟上和線上版本不同的檔案，提供「在編輯器開啟磁碟版本」與「以線上版本覆寫磁碟」（先確認）。
     */
    private void showReloadFailure(GameDataRepository.ReloadResult r) {
        List<DataEditor.DiskDiff> diffs = editor.diskDifferences();
        String text = ConsoleModel.reloadFailureText(r.message(), diffs, editor.currentShortVersion());
        if (diffs.isEmpty()) {
            JOptionPane.showMessageDialog(frame, text, "重新載入失敗", JOptionPane.ERROR_MESSAGE);
            return;
        }
        Object[] options = {"在編輯器開啟磁碟版本", "以線上版本覆寫磁碟", "關閉"};
        int choice = JOptionPane.showOptionDialog(frame, text, "重新載入失敗", JOptionPane.DEFAULT_OPTION,
                JOptionPane.ERROR_MESSAGE, null, options, options[0]);
        if (choice == 0) {
            openDiskInEditor(r.message());
        } else if (choice == 1) {
            overwriteDisk(diffs);
        }
    }

    private void openDiskInEditor(String reloadError) {
        List<String> willReplace = new ArrayList<>();
        for (DataEditor.DiskDiff d : editor.diskDifferences()) {
            if (d.rawText() != null && session.isDirty(d.file())) {
                willReplace.add(d.file());
            }
        }
        if (!willReplace.isEmpty() && JOptionPane.showConfirmDialog(frame, "編輯區中 " + String.join("、", willReplace)
                        + " 尚未套用的修改，會被磁碟上的內容取代。要繼續嗎？", "在編輯器開啟磁碟版本",
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        List<String> opened = session.openDiskVersions();
        tabs.setSelectedIndex(2);
        String first = session.diskFiles().stream().filter(f -> session.isDirty(f)).findFirst().orElse(loadedFile);
        showFile(first);
        resultArea.setText(ConsoleModel.diskOpenedText(opened, reloadError));
        resultArea.setCaretPosition(0);
    }

    private void overwriteDisk(List<DataEditor.DiskDiff> diffs) {
        List<String> names = diffs.stream().map(d -> d.file() + "（" + d.state() + "）").toList();
        if (JOptionPane.showConfirmDialog(frame, "以線上版本 " + editor.currentShortVersion() + " 覆寫磁碟上的\n"
                        + String.join("\n", names) + "\n\n磁碟上這些檔案的修改會永久消失（線上版本不變，Client 不受影響）。確定要覆寫嗎？",
                "以線上版本覆寫磁碟", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        setBusy(true, "以線上版本覆寫磁碟中…");
        runInBackground(editor::overwriteDiskWithOnline, r -> {
            setBusy(false, null);
            resultArea.setText((r.ok() ? "" : "覆寫失敗：") + r.message());
            refreshData();
        });
    }

    private void refreshLevels() {
        if (server == null) {
            return;
        }
        String selected = levelList.getSelectedValue();
        levelModel.clear();
        ConsoleModel.levelIds(server).forEach(levelModel::addElement);
        if (selected != null && levelModel.contains(selected)) {
            levelList.setSelectedValue(selected, true);
        } else if (!levelModel.isEmpty()) {
            levelList.setSelectedIndex(0);
        }
        refreshBoard();
    }

    private void refreshBoard() {
        String level = levelList.getSelectedValue();
        boardEntries = server == null || level == null ? List.of() : server.leaderboard().entries(level);
        fill(boardModel, ConsoleModel.boardRows(boardEntries));
        partyArea.setText("");
    }

    private void showParty() {
        int row = boardTable.getSelectedRow();
        if (server != null && row >= 0 && row < boardEntries.size()) {
            partyArea.setText(ConsoleModel.partyText(boardEntries.get(row), server.repository().current().data()));
        }
    }

    private void removeSelected() {
        int row = boardTable.getSelectedRow();
        if (server == null || row < 0 || row >= boardEntries.size()) {
            return;
        }
        LeaderboardEntry e = boardEntries.get(row);
        int ok = JOptionPane.showConfirmDialog(frame, "刪除 " + e.displayName() + " 在 " + e.levelId() + " 的紀錄？\n"
                + ConsoleModel.REMOVE_WARNING, "刪除紀錄", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ok == JOptionPane.OK_OPTION) {
            server.leaderboard().remove(e.levelId(), e.ownerId());
            refreshBoard();
        }
    }

    private void refreshCloud() {
        if (server == null) {
            return;
        }
        fill(cloudModel, ConsoleModel.cloudRows(server.cloudSaves().summaries(), showFullCode.isSelected()));
    }

    // ------------------------------------------------------------------ 元件樣式（白底黑框灰階）
    private static DefaultTableModel table(String[] columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private static void fill(DefaultTableModel model, List<String[]> rows) {
        model.setRowCount(0);
        for (String[] r : rows) {
            model.addRow(r);
        }
    }

    private static void style(JTable t) {
        t.setBackground(Theme.BG);
        t.setGridColor(Theme.GRAY_LIGHT);
        t.setSelectionBackground(Theme.GRAY_LIGHT);
        t.setSelectionForeground(Theme.INK);
        t.setRowHeight(22);
        t.getTableHeader().setBackground(Theme.GRAY_FAINT);
    }

    private static JPanel panel() {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        return p;
    }

    private static JPanel bar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        bar.setOpaque(false);
        return bar;
    }

    private static JScrollPane scroll(JComponent c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(BorderFactory.createLineBorder(Theme.INK));
        s.getViewport().setBackground(Theme.BG);
        return s;
    }

    private static JTextArea readOnlyArea() {
        JTextArea a = new JTextArea();
        a.setEditable(false);
        a.setLineWrap(true);
        a.setBackground(Theme.BG);
        return a;
    }

    private static JComponent titled(String title, JComponent c) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        p.add(new JLabel(title), BorderLayout.NORTH);
        p.add(scroll(c), BorderLayout.CENTER);
        return p;
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
