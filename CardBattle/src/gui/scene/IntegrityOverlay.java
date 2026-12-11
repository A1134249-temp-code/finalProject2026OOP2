package gui.scene;

import gui.view.Theme;
import net.DataIntegrity;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

/**
 * 「檢查遊戲資料」的結果面板：灰階表格（每個檔案一列：檔案 / 狀態 / 說明），最下方是整體結論，
 * 按鈕「修復」（只在連線而且有問題時可以按）與「關閉」（不做任何變更）。
 * 檢查與修復都在背景執行，這裡只負責顯示；按鈕動作由 AppController 決定。
 */
public class IntegrityOverlay extends Overlay {

    private final JPanel table;
    private final JLabel conclusion;
    private final JLabel progress;
    private final WireButton repairButton;
    private final WireButton closeButton;
    private DataIntegrity.Report report;

    public IntegrityOverlay(Runnable onRepair, Runnable onClose) {
        this(new Parts(), onRepair, onClose);
    }

    private record Parts(JPanel table, JLabel conclusion, JLabel progress, WireButton repair, WireButton close) {
        Parts() {
            this(new JPanel(new GridBagLayout()), new JLabel(" "), Box.muted("檢查中…"), new WireButton("修復"), new WireButton("關閉"));
        }
    }

    private IntegrityOverlay(Parts p, Runnable onRepair, Runnable onClose) {
        super(build(p));
        this.table = p.table();
        this.conclusion = p.conclusion();
        this.progress = p.progress();
        this.repairButton = p.repair();
        this.closeButton = p.close();
        repairButton.setEnabled(false);
        repairButton.addActionListener(e -> onRepair.run());
        closeButton.addActionListener(e -> onClose.run());
        setDismiss(onClose);
    }

    private static Component build(Parts p) {
        Box box = new Box(2.5f, false, 24);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel t = Box.label("檢查遊戲資料", Font.BOLD, 20f);
        t.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(t);
        box.add(javax.swing.Box.createVerticalStrut(12));
        p.table().setOpaque(false);
        p.table().setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(p.table());
        box.add(javax.swing.Box.createVerticalStrut(12));
        p.conclusion().setFont(Theme.font(Font.BOLD, 14f));
        p.conclusion().setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(p.conclusion());
        box.add(javax.swing.Box.createVerticalStrut(6));
        p.progress().setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(p.progress());
        box.add(javax.swing.Box.createVerticalStrut(14));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        row.setOpaque(false);
        row.add(p.repair());
        row.add(p.close());
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(row);
        // 不固定高度：表格與結論的行數不一定，讓面板依內容長高
        return box;
    }

    /** 顯示檢查結果（EDT）。 */
    public void showReport(DataIntegrity.Report r) {
        this.report = r;
        table.removeAll();
        addRow(0, "檔案", "狀態", "說明", true);
        int y = 1;
        for (DataIntegrity.FileResult f : r.files()) {
            addRow(y++, f.name(), f.state().label(), f.detail(), false);
        }
        conclusion.setText("<html><div style='width:540px;text-align:center'>" + MessageOverlay.escape(r.conclusion()) + "</div></html>");
        progress.setText(r.online() ? "已和伺服器比對" : "離線：只比對本機檔案與上次同步的紀錄（「修復」需要連線）");
        repairButton.setEnabled(r.repairable());
        revalidate();
        repaint();
    }

    /** 修復進行中：鎖住按鈕（EDT）。 */
    public void showRepairing() {
        repairButton.setEnabled(false);
        closeButton.setEnabled(false);
        progress.setText("修復中：備份目前的檔案、下載並驗證官方資料…");
    }

    /** 修復失敗：顯示原因，本機檔案維持原樣（EDT）。 */
    public void showRepairFailed(String message) {
        closeButton.setEnabled(true);
        repairButton.setEnabled(report != null && report.repairable());
        progress.setText("<html><div style='width:540px;text-align:center'>修復失敗，本機檔案維持原樣：" + MessageOverlay.escape(message) + "</div></html>");
    }

    private void addRow(int y, String file, String state, String detail, boolean header) {
        int style = header ? Font.BOLD : Font.PLAIN;
        table.add(cell(file, style, 130), gbc(0, y));
        table.add(cell(state, style, 80), gbc(1, y));
        table.add(wrapCell(detail, style, 320), gbc(2, y));
    }

    /** 說明欄：中文長句沒有空白可斷行，HTML 標籤會超出格子，所以用自動換行的 JTextArea（逐字換行）。 */
    private static java.awt.Component wrapCell(String text, int style, int width) {
        javax.swing.JTextArea a = new javax.swing.JTextArea(text);
        a.setEditable(false);
        a.setFocusable(false);
        a.setLineWrap(true);
        a.setWrapStyleWord(false);
        a.setFont(Theme.font(style, 13f));
        a.setForeground(Theme.INK);
        a.setBackground(style == Font.BOLD ? Theme.GRAY_FAINT : Theme.BG);
        a.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.GRAY_LIGHT),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        a.setSize(width, Short.MAX_VALUE);                   // 先給寬度，才算得出換行後的高度
        a.setPreferredSize(new Dimension(width, a.getPreferredSize().height));
        return a;
    }

    private static JLabel cell(String text, int style, int width) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(style, 13f));
        l.setForeground(Theme.INK);
        l.setOpaque(true);
        l.setBackground(style == Font.BOLD ? Theme.GRAY_FAINT : Theme.BG);
        l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.GRAY_LIGHT),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        l.setPreferredSize(new Dimension(width, l.getPreferredSize().height + 2));
        return l;
    }

    private static GridBagConstraints gbc(int x, int y) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.fill = GridBagConstraints.BOTH;
        c.insets = new Insets(0, 0, 0, 0);
        return c;
    }

    // ---- 檢查用
    public DataIntegrity.Report report() { return report; }
    public WireButton repairButton() { return repairButton; }
    public WireButton closeButton() { return closeButton; }
    public String conclusionText() { return report == null ? "" : report.conclusion(); }
    public String progressText() { return progress.getText(); }
}
