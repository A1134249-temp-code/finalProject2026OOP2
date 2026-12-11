package gui.resource;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import java.awt.RenderingHints;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 統一的圖片資源管理器（享元 / Flyweight 快取）。
 *
 *  - 圖片以「相對於 resources/images/ 的路徑」取得，例如 "characters/hero.png"、"cards/light_slash.png"。
 *  - 同一張圖、同一個尺寸只會讀檔與縮放一次，之後都從 HashMap 快取取出同一個 ImageIcon 物件。
 *  - 優雅降級：路徑空白、檔案不存在、格式無法解讀、路徑想跑出圖片資料夾…通通回傳 Optional.empty()，
 *    絕不丟出例外；呼叫端（例如 CharacterIcon）看到 empty 就繼續畫原本的線框「[圖示]」佔位。
 *    所以開發時可以隨時把圖檔放進資料夾、或修改 JSON 裡的 iconPath 來替換圖示。
 *  - 快取會記住檔案的修改時間：同名檔案被換掉後，下一次取用就會自動重新載入。
 */
public final class ResourceManager {

    private record Entry(long lastModified, ImageIcon icon) {
    }

    private static ResourceManager shared;

    private final Path root;
    private final Map<String, Entry> cache = new HashMap<>();
    private final Set<String> warned = new HashSet<>();

    public ResourceManager(Path imageRoot) {
        this.root = imageRoot.toAbsolutePath().normalize();
    }

    /** 全遊戲共用的實例（圖片資料夾 = {@link #defaultImageRoot()}）。 */
    public static synchronized ResourceManager getInstance() {
        if (shared == null) {
            shared = new ResourceManager(defaultImageRoot());
        }
        return shared;
    }

    /** 檢查程式可以換成自己的暫存資料夾；傳 null 還原成預設。 */
    public static synchronized void setInstance(ResourceManager manager) {
        shared = manager;
    }

    /** 預設圖片資料夾：系統屬性 cardbattle.images > ./resources/images > ../resources/images。 */
    public static Path defaultImageRoot() {
        String override = System.getProperty("cardbattle.images");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        Path here = Path.of("resources", "images");
        if (Files.isDirectory(here)) {
            return here;
        }
        Path parent = Path.of("..", "resources", "images");
        return Files.isDirectory(parent) ? parent : here;
    }

    public Path getRoot() {
        return root;
    }

    /**
     * 取得縮放後的圖示：等比例縮放到「放得進 width x height」，並置中放在這個大小的透明畫布上。
     * 找不到 / 讀不了就回傳 empty（不丟例外）。
     */
    public synchronized Optional<ImageIcon> getIcon(String relativePath, int width, int height) {
        if (relativePath == null || relativePath.isBlank() || width < 1 || height < 1) {
            return Optional.empty();
        }
        Path file;
        try {
            file = root.resolve(relativePath.trim()).normalize();
        } catch (RuntimeException e) {                  // 路徑含有非法字元
            return Optional.empty();
        }
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {     // 不允許用 .. 跑出圖片資料夾
            cache.remove(key(relativePath, width, height));
            return Optional.empty();
        }

        String key = key(relativePath, width, height);
        long modified = lastModified(file);
        Entry hit = cache.get(key);
        if (hit != null && hit.lastModified() == modified) {
            return Optional.of(hit.icon());
        }

        try {
            BufferedImage source = ImageIO.read(file.toFile());
            if (source == null) {
                warnOnce(relativePath, "不是可讀取的圖片格式（支援 png / jpg / gif / bmp）");
                return Optional.empty();
            }
            ImageIcon icon = new ImageIcon(fit(source, width, height));
            cache.put(key, new Entry(modified, icon));
            return Optional.of(icon);
        } catch (IOException | RuntimeException e) {
            warnOnce(relativePath, "讀取失敗（" + e.getMessage() + "）");
            return Optional.empty();
        }
    }

    /** 目前快取了幾個（路徑 + 尺寸）組合；檢查用。 */
    public synchronized int cacheSize() {
        return cache.size();
    }

    public synchronized void clearCache() {
        cache.clear();
    }

    // ------------------------------------------------------------------
    private static String key(String path, int w, int h) {
        return path.trim().replace('\\', '/') + "@" + w + "x" + h;
    }

    private static long lastModified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return -1;
        }
    }

    private void warnOnce(String path, String reason) {
        if (warned.add(path)) {
            System.err.println("[ResourceManager] 圖片 \"" + path + "\" " + reason + "，改用線框佔位圖示。");
        }
    }

    /** 等比例縮放並置中。縮小幅度大時先逐次減半，避免鋸齒。 */
    private static BufferedImage fit(BufferedImage src, int boxW, int boxH) {
        double scale = Math.min(boxW / (double) src.getWidth(), boxH / (double) src.getHeight());
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(src.getHeight() * scale));

        BufferedImage current = toArgb(src);
        while (current.getWidth() / 2 >= w && current.getHeight() / 2 >= h) {
            current = resize(current, current.getWidth() / 2, current.getHeight() / 2);
        }
        BufferedImage scaled = resize(current, w, h);

        BufferedImage canvas = new BufferedImage(boxW, boxH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        g.drawImage(scaled, (boxW - w) / 2, (boxH - h) / 2, null);
        g.dispose();
        return canvas;
    }

    private static BufferedImage toArgb(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_INT_ARGB) {
            return src;
        }
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static BufferedImage resize(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
