package gui.view;

import java.util.ArrayList;
import java.util.List;

/**
 * 手冊用的 Markdown 子集轉 HTML（給 JEditorPane 顯示）。不依賴 Swing，可以在無螢幕環境測試。
 *
 * <p>支援：{@code #}／{@code ##}／{@code ###} 標題、段落、{@code - } 條列、{@code 1. } 編號、
 * 含分隔列的 {@code | a | b |} 表格、{@code ```} 程式碼區塊，以及行內的 {@code `code`} 與 {@code **粗體**}。
 * 其他語法（連結、引用、斜體…）照原樣顯示成文字。所有文字都先做 HTML 跳脫，手冊裡的 {@code <}、{@code &} 不會變成標籤。
 * 只輸出結構，外觀（黑白灰、字型）由 {@link ManualViewer} 的樣式表決定。
 */
public final class MarkdownLite {

    /** 一個 {@code ##} 章節：標題與它底下的 Markdown 原文（不含標題行本身）。 */
    public record Section(String heading, String markdown) {
    }

    /** 分割後的文件：{@code #} 標題（沒有則為空字串）、第一個 {@code ##} 之前的內容、各章節。 */
    public record Document(String title, String preamble, List<Section> sections) {
    }

    private MarkdownLite() {
    }

    /** 依 {@code ##} 切成章節（程式碼區塊裡的 {@code ##} 不算）。 */
    public static List<Section> split(String markdown) {
        return parse(markdown).sections();
    }

    /** 切出 {@code #} 標題、前言與 {@code ##} 章節。 */
    public static Document parse(String markdown) {
        String title = "";
        StringBuilder preamble = new StringBuilder();
        List<Section> sections = new ArrayList<>();
        String heading = null;
        StringBuilder body = new StringBuilder();
        boolean fence = false;
        for (String line : lines(markdown)) {
            if (line.strip().startsWith("```")) {
                fence = !fence;
            }
            if (!fence && line.startsWith("## ")) {
                if (heading != null) {
                    sections.add(new Section(heading, body.toString()));
                }
                heading = line.substring(3).strip();
                body.setLength(0);
                continue;
            }
            if (!fence && heading == null && title.isEmpty() && line.startsWith("# ")) {
                title = line.substring(2).strip();
                continue;
            }
            (heading == null ? preamble : body).append(line).append('\n');
        }
        if (heading != null) {
            sections.add(new Section(heading, body.toString()));
        }
        return new Document(title, preamble.toString(), List.copyOf(sections));
    }

    /** 整份 Markdown 轉成 HTML 片段（不含 html／body 標籤）。 */
    public static String toHtml(String markdown) {
        StringBuilder out = new StringBuilder();
        List<String> lines = lines(markdown);
        List<String> paragraph = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            String t = line.strip();
            if (t.startsWith("```")) {
                flushParagraph(out, paragraph);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.size() && !lines.get(i).strip().equals("```")) {
                    code.append(escape(lines.get(i))).append('\n');
                    i++;
                }
                out.append("<pre>").append(code).append("</pre>\n");
                i++;
            } else if (t.isEmpty()) {
                flushParagraph(out, paragraph);
                i++;
            } else if (headingLevel(line) > 0) {
                flushParagraph(out, paragraph);
                int level = headingLevel(line);
                out.append("<h").append(level).append('>').append(inline(line.substring(level + 1).strip()))
                        .append("</h").append(level).append(">\n");
                i++;
            } else if (t.startsWith("|") && i + 1 < lines.size() && isSeparator(lines.get(i + 1))) {
                flushParagraph(out, paragraph);
                out.append("<table>\n");
                appendRow(out, cells(t), "th");
                i += 2;
                while (i < lines.size() && lines.get(i).strip().startsWith("|")) {
                    appendRow(out, cells(lines.get(i).strip()), "td");
                    i++;
                }
                out.append("</table>\n");
            } else if (bullet(line) != null || number(line) != null) {
                flushParagraph(out, paragraph);
                boolean ordered = bullet(line) == null;
                out.append(ordered ? "<ol>\n" : "<ul>\n");
                while (i < lines.size()) {
                    String item = ordered ? number(lines.get(i)) : bullet(lines.get(i));
                    if (item == null) {
                        break;
                    }
                    StringBuilder text = new StringBuilder(item);
                    i++;
                    while (i < lines.size() && lines.get(i).startsWith("  ") && !lines.get(i).isBlank()
                            && bullet(lines.get(i)) == null && number(lines.get(i)) == null) {
                        join(text, lines.get(i).strip());          // 縮排的續行屬於同一個項目
                        i++;
                    }
                    out.append("<li>").append(inline(text.toString())).append("</li>\n");
                }
                out.append(ordered ? "</ol>\n" : "</ul>\n");
            } else {
                paragraph.add(t);
                i++;
            }
        }
        flushParagraph(out, paragraph);
        return out.toString();
    }

    /** HTML 跳脫：&amp;、&lt;、&gt;、雙引號。 */
    public static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- 行內

    /** 行內語法：先依反引號切開（程式碼內不再處理粗體），其餘部分跳脫後處理 **粗體**。 */
    static String inline(String text) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf('`', i);
            int close = open < 0 ? -1 : text.indexOf('`', open + 1);
            if (open < 0 || close < 0) {
                out.append(bold(escape(text.substring(i))));
                break;
            }
            out.append(bold(escape(text.substring(i, open))));
            out.append("<code>").append(escape(text.substring(open + 1, close))).append("</code>");
            i = close + 1;
        }
        return out.toString();
    }

    private static String bold(String escaped) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < escaped.length()) {
            int open = escaped.indexOf("**", i);
            int close = open < 0 ? -1 : escaped.indexOf("**", open + 2);
            if (open < 0 || close < 0 || close == open + 2) {
                out.append(escaped.substring(i));
                break;
            }
            out.append(escaped, i, open).append("<b>").append(escaped, open + 2, close).append("</b>");
            i = close + 2;
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- 區塊

    private static List<String> lines(String markdown) {
        return List.of(markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1));
    }

    private static int headingLevel(String line) {
        for (int level = 3; level >= 1; level--) {
            if (line.startsWith("#".repeat(level) + " ")) {
                return level;
            }
        }
        return 0;
    }

    private static String bullet(String line) {
        return line.startsWith("- ") ? line.substring(2).strip() : null;
    }

    private static String number(String line) {
        int i = 0;
        while (i < line.length() && Character.isDigit(line.charAt(i))) {
            i++;
        }
        return i > 0 && line.startsWith(". ", i) ? line.substring(i + 2).strip() : null;
    }

    private static boolean isSeparator(String line) {
        String t = line.strip();
        return t.startsWith("|") && t.contains("-") && t.replaceAll("[|:\\-\\s]", "").isEmpty();
    }

    private static List<String> cells(String row) {
        String t = row.strip();
        if (t.startsWith("|")) {
            t = t.substring(1);
        }
        if (t.endsWith("|")) {
            t = t.substring(0, t.length() - 1);
        }
        List<String> out = new ArrayList<>();
        for (String c : t.split("\\|", -1)) {
            out.add(c.strip());
        }
        return out;
    }

    private static void appendRow(StringBuilder out, List<String> cells, String tag) {
        out.append("<tr>");
        for (String c : cells) {
            out.append('<').append(tag).append('>').append(inline(c)).append("</").append(tag).append('>');
        }
        out.append("</tr>\n");
    }

    private static void flushParagraph(StringBuilder out, List<String> paragraph) {
        if (paragraph.isEmpty()) {
            return;
        }
        StringBuilder text = new StringBuilder();
        for (String p : paragraph) {
            join(text, p);
        }
        out.append("<p>").append(inline(text.toString())).append("</p>\n");
        paragraph.clear();
    }

    /** 接上續行：中文之間不加空白，英數之間補一個空白。 */
    private static void join(StringBuilder text, String next) {
        if (text.length() > 0 && !next.isEmpty()) {
            char last = text.charAt(text.length() - 1);
            if (last < 128 && next.charAt(0) < 128) {
                text.append(' ');
            }
        }
        text.append(next);
    }
}
