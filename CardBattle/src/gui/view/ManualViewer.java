package gui.view;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 手冊檢視元件：左側是 {@code ##} 章節目錄，右側以唯讀的 JEditorPane 顯示選中的章節。
 * Client 的主畫面「說明」與 Server 管理介面的「說明」頁籤共用（server 只能借用本類別與 {@link MarkdownLite}）。
 *
 * <p>Markdown 在建構時解析一次；切換章節只重新產生該章節的 HTML。只用黑、白、灰與 {@link Theme} 的字型。
 * 說明檔讀不到時由 {@link #load(Path)} 顯示「找不到說明檔：路徑」，不丟例外。必須在 EDT 上使用。
 */
public final class ManualViewer extends JPanel {

    private final MarkdownLite.Document doc;
    private final List<MarkdownLite.Section> sectionList;
    private final DefaultListModel<String> tocModel = new DefaultListModel<>();
    private final JList<String> toc = new JList<>(tocModel);
    private final JEditorPane page = new JEditorPane();
    private final JScrollPane pageScroll = new JScrollPane(page);
    private String current;

    /** 以 Markdown 全文建立；沒有任何 {@code ##} 章節時整份內容直接顯示。 */
    public ManualViewer(String markdown) {
        super(new BorderLayout(8, 0));
        this.doc = MarkdownLite.parse(markdown);
        this.sectionList = doc.sections();
        build();
        for (MarkdownLite.Section s : sectionList) {
            tocModel.addElement(s.heading());
        }
        toc.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && toc.getSelectedIndex() >= 0) {
                render(toc.getSelectedIndex());
            }
        });
        if (sectionList.isEmpty()) {
            setPage(MarkdownLite.toHtml(markdown));
        } else {
            toc.setSelectedIndex(0);
        }
    }

    /** 讀取說明檔；讀不到時回傳只顯示「找不到說明檔：路徑」的檢視元件。 */
    public static ManualViewer load(Path file) {
        try {
            return new ManualViewer(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return new ManualViewer(missingMessage(file));
        }
    }

    /** 說明檔不存在時顯示的文字。 */
    public static String missingMessage(Path file) {
        return "找不到說明檔：" + file.toString().replace('\\', '/');
    }

    /** 跳到指定的 {@code ##} 章節（標題完全相同）；找不到就不動，回傳 false。 */
    public boolean showSection(String heading) {
        for (int i = 0; i < sectionList.size(); i++) {
            if (sectionList.get(i).heading().equals(heading)) {
                toc.setSelectedIndex(i);
                toc.ensureIndexIsVisible(i);
                render(i);
                return true;
            }
        }
        return false;
    }

    /** 章節目錄（{@code ##} 標題，依出現順序）。 */
    public List<String> sections() {
        return sectionList.stream().map(MarkdownLite.Section::heading).toList();
    }

    /** 目前顯示的章節標題；沒有章節時為 null。 */
    public String currentSection() {
        return current;
    }

    /** 目前顯示的文字內容（測試用）。 */
    public String pageText() {
        try {
            return page.getDocument().getText(0, page.getDocument().getLength());
        } catch (javax.swing.text.BadLocationException e) {
            return "";
        }
    }

    JList<String> toc() {
        return toc;
    }

    // ----------------------------------------------------------------

    private void build() {
        setOpaque(true);
        setBackground(Theme.BG);
        JPanel left = new JPanel(new BorderLayout(0, 4));
        left.setOpaque(false);
        JLabel title = new JLabel("目錄");
        title.setFont(Theme.font(Font.BOLD, 13f));
        left.add(title, BorderLayout.NORTH);
        toc.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        toc.setFont(Theme.font(Font.PLAIN, 13f));
        toc.setBackground(Theme.BG);
        toc.setForeground(Theme.TEXT);
        toc.setSelectionBackground(Theme.GRAY_LIGHT);
        toc.setSelectionForeground(Theme.TEXT);
        JScrollPane tocScroll = new JScrollPane(toc);
        tocScroll.setBorder(BorderFactory.createLineBorder(Theme.GRAY_MID));
        tocScroll.setPreferredSize(new Dimension(190, 200));
        FlatScrollBarUI.apply(tocScroll);
        left.add(tocScroll, BorderLayout.CENTER);
        add(left, BorderLayout.WEST);

        HTMLEditorKit kit = new HTMLEditorKit();
        page.setEditorKit(kit);
        HTMLDocument html = (HTMLDocument) kit.createDefaultDocument();
        StyleSheet css = html.getStyleSheet();             // 只加在這份文件上，不影響其他 JEditorPane
        String family = Theme.fontFamily();
        css.addRule("body { font-family: '" + family + "'; font-size: 13pt; color: #000000; background: #FFFFFF; margin: 8px; }");
        css.addRule("h1 { font-size: 20pt; font-weight: bold; margin-top: 4px; margin-bottom: 6px; }");
        css.addRule("h2 { font-size: 16pt; font-weight: bold; margin-top: 10px; margin-bottom: 6px; }");
        css.addRule("h3 { font-size: 14pt; font-weight: bold; margin-top: 8px; margin-bottom: 4px; }");
        css.addRule("p { margin-top: 4px; margin-bottom: 6px; }");
        css.addRule("code { font-family: Monospaced; font-size: 12pt; background: #F2F2F2; }");
        css.addRule("pre { font-family: Monospaced; font-size: 12pt; background: #F2F2F2; margin: 4px; padding: 6px; }");
        css.addRule("table { border-collapse: collapse; margin-top: 4px; margin-bottom: 8px; }");
        css.addRule("th { border: 1px solid #A9A9A9; padding: 3px 6px; background: #F2F2F2; font-weight: bold; text-align: left; }");
        css.addRule("td { border: 1px solid #A9A9A9; padding: 3px 6px; }");
        css.addRule("ul { margin-top: 2px; margin-bottom: 6px; margin-left: 22px; }");
        css.addRule("ol { margin-top: 2px; margin-bottom: 6px; margin-left: 22px; }");
        page.setDocument(html);
        page.setEditable(false);
        page.setBackground(Theme.BG);
        pageScroll.setBorder(BorderFactory.createLineBorder(Theme.GRAY_MID));
        pageScroll.getVerticalScrollBar().setUnitIncrement(16);
        FlatScrollBarUI.apply(pageScroll);                  // 灰階捲軸，不用外觀主題的彩色樣式
        add(pageScroll, BorderLayout.CENTER);
    }

    private void render(int index) {
        MarkdownLite.Section s = sectionList.get(index);
        StringBuilder body = new StringBuilder();
        if (!doc.title().isEmpty()) {
            body.append("<h1>").append(MarkdownLite.escape(doc.title())).append("</h1>\n");
        }
        if (index == 0 && !doc.preamble().isBlank()) {
            body.append(MarkdownLite.toHtml(doc.preamble()));
        }
        body.append("<h2>").append(MarkdownLite.escape(s.heading())).append("</h2>\n");
        body.append(MarkdownLite.toHtml(s.markdown()));
        current = s.heading();
        setPage(body.toString());
    }

    private void setPage(String bodyHtml) {
        page.setText("<html><body>" + bodyHtml + "</body></html>");
        page.setCaretPosition(0);
    }
}
