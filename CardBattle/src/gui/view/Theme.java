package gui.view;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全 GUI 共用的「Wireframe（線框）極簡風」配色與字型。
 * 原則：純白底、黑色線條與文字、灰階分隔；只有進度條、時間軸三種指定色與少數高亮才使用彩色。
 */
public final class Theme {

    private Theme() {
    }

    // ---- 線框基本色：白 / 黑 / 灰階 ----
    public static final Color BG = Color.WHITE;
    public static final Color INK = Color.BLACK;
    public static final Color TEXT = Color.BLACK;
    public static final Color GRAY_DARK = new Color(0x808080);
    public static final Color GRAY_MID = new Color(0xA9A9A9);
    public static final Color GRAY_LIGHT = new Color(0xD3D3D3);
    public static final Color GRAY_FAINT = new Color(0xF2F2F2);
    public static final Color MUTED = GRAY_DARK;

    // ---- 交鋒預覽 / 紀錄的指定色碼 ----
    public static final Color TL_ALLY = new Color(0x46A3FF);     // 我方單方面攻擊：藍
    public static final Color TL_ENEMY = new Color(0xFF0000);    // 敵方單方面攻擊：紅
    public static final Color TL_CLASH = new Color(0xFFFF37);    // 雙方拼點：黃

    /** 選取 / 聚焦的高亮色。 */
    public static final Color HIGHLIGHT = TL_ALLY;

    // ---- 進度條（唯一允許的大面積彩色） ----
    public static final Color HP_GOOD = new Color(0x5CB85C);
    public static final Color HP_MID = new Color(0xF0AD4E);
    public static final Color HP_LOW = new Color(0xD9534F);

    private static final String FAMILY = pickFamily();

    /** 依序尋找可用的中文字型（Windows 11 通常會用到微軟正黑體）。 */
    private static String pickFamily() {
        String[] candidates = {
                "Microsoft JhengHei UI", "Microsoft JhengHei", "PingFang TC",
                "Noto Sans CJK TC", "Noto Sans TC", "Noto Sans CJK SC", "WenQuanYi Zen Hei", "WenQuanYi Micro Hei"
        };
        Set<String> available = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String name : candidates) {
            if (available.contains(name)) {
                return name;
            }
        }
        return Font.SANS_SERIF;
    }

    public static String fontFamily() {
        return FAMILY;
    }

    // Font、BasicStroke 都是不可變物件，大量在 paintComponent 裡取用（動畫每 16 ms 一次），所以快取起來共用
    private static final Map<Long, Font> FONTS = new ConcurrentHashMap<>();
    private static final Map<Float, BasicStroke> STROKES = new ConcurrentHashMap<>();
    private static final Map<Float, BasicStroke> DASHED = new ConcurrentHashMap<>();

    public static Font font(int style, float size) {
        long key = ((long) style << 32) | Float.floatToIntBits(size);
        return FONTS.computeIfAbsent(key, k -> new Font(FAMILY, style, 12).deriveFont(style, size));
    }

    public static void aa(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    public static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    }

    /** 在指定底色上，文字該用黑還是白才看得清楚。 */
    public static Color readableOn(Color background) {
        double luminance = 0.299 * background.getRed() + 0.587 * background.getGreen() + 0.114 * background.getBlue();
        return luminance > 150 ? Color.BLACK : Color.WHITE;
    }

    public static BasicStroke solid(float width) {
        return STROKES.computeIfAbsent(width, BasicStroke::new);
    }

    public static BasicStroke dashed(float width) {
        return DASHED.computeIfAbsent(width,
                w -> new BasicStroke(w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 3f}, 0f));
    }

    /** 文字太長時以「…」截斷。 */
    public static String ellipsize(String text, FontMetrics fm, int maxWidth) {
        if (maxWidth <= 0) {
            return "";
        }
        if (fm.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int lo = 0;                     // 二分搜尋「加上…之後放得下」的最長前綴（寬度隨長度遞增），結果和逐字縮短相同
        int hi = text.length() - 1;     // 整段放不下，所以最多保留 length-1 個字
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (fm.stringWidth(text.substring(0, mid) + ellipsis) <= maxWidth) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return text.substring(0, lo) + ellipsis;
    }

    /** 依寬度自動換行（中文逐字斷行，並保留 \n）。 */
    public static List<String> wrap(String text, FontMetrics fm, int maxWidth) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n", -1)) {
            StringBuilder current = new StringBuilder();
            for (char ch : paragraph.toCharArray()) {
                if (current.length() > 0 && fm.stringWidth(current.toString() + ch) > maxWidth) {
                    lines.add(current.toString());
                    current.setLength(0);
                }
                current.append(ch);
            }
            lines.add(current.toString());
        }
        return lines;
    }
}
