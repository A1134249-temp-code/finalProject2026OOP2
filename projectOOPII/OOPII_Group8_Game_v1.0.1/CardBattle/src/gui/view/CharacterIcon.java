package gui.view;

import gui.resource.ResourceManager;

import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * 角色圖示佔位符（正方形黑色線框，裡面寫「[圖示]」）。仍然是一個 JLabel。
 *
 * 元件本身比方框寬（左右各留 room 像素），這樣交鋒動畫時方框可以在元件內部左右位移（衝撞），
 * 不會被元件邊界裁掉，也完全不需要動到外層的版面配置。
 *  - setOffsetX：方框水平位移（衝撞）
 * 受擊閃爍不在這裡處理：狀態 D 直接用 setVisible(false -> true)，完全不碰任何顏色。
 */
public class CharacterIcon extends JLabel {

    public static final int BOX = 88;
    public static final int ROOM = 26;
    public static final int WIDTH = BOX + 2 * ROOM;

    private final int box;
    private final int room;
    private int offsetX;
    private String iconPath = "";
    private ImageIcon image;               // null = 找不到圖檔，維持線框「[圖示]」佔位

    public CharacterIcon() {
        this(BOX, ROOM);
    }

    /** @param box 方框邊長　@param room 方框左右兩側預留的位移空間 */
    public CharacterIcon(int box, int room) {
        super("[圖示]", SwingConstants.CENTER);
        this.box = box;
        this.room = room;
        setOpaque(false);
        setPreferredSize(new Dimension(box + 2 * room, box));
    }

    /** 方框不可被版面壓縮：被壓縮時方框會置中裁切，只剩圖片中央一小塊。 */
    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    /**
     * 指定圖示的相對路徑（相對於 resources/images/，例如 "characters/hero.png"）。
     * 由 ResourceManager 載入並縮放；找不到檔案時不會出錯，繼續顯示「[圖示]」佔位。
     */
    public void setIconPath(String path) {
        this.iconPath = path == null ? "" : path;
        reloadImage();
    }

    public String getIconPath() {
        return iconPath;
    }

    /** 圖檔後來才放進資料夾、或被換掉時，可呼叫這個重新載入。 */
    public void reloadImage() {
        int inner = box - 4;
        this.image = ResourceManager.getInstance().getIcon(iconPath, inner, inner).orElse(null);
        repaint();
    }

    /** 目前是否顯示的是真正的圖片（false = 佔位）。 */
    public boolean hasImage() {
        return image != null;
    }

    int getBoxSize() {
        return box;
    }

    int getRoom() {
        return room;
    }

    public void setOffsetX(int offsetX) {
        this.offsetX = offsetX;
        repaint();
    }

    public int getOffsetX() {
        return offsetX;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Theme.aa(g2);
        int x = (getWidth() - box) / 2 + offsetX;
        int y = (getHeight() - box) / 2;

        if (image != null) {
            g2.drawImage(image.getImage(), x + 2, y + 2, null);
        }
        g2.setColor(Theme.INK);
        g2.setStroke(Theme.solid(2f));
        g2.drawRect(x + 1, y + 1, box - 2, box - 2);

        if (image == null) {                                    // 優雅降級：沒有圖就畫佔位文字
            g2.setFont(Theme.font(java.awt.Font.PLAIN, box >= 120 ? 16f : 13f));
            FontMetrics fm = g2.getFontMetrics();
            String text = getText();
            g2.setColor(Theme.GRAY_DARK);
            g2.drawString(text, x + (box - fm.stringWidth(text)) / 2, y + (box - fm.getHeight()) / 2 + fm.getAscent());
        }
        g2.dispose();
    }
}
