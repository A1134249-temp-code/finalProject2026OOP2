package gui.view;

import javax.swing.JPanel;

/**
 * 交鋒動畫的專用圖層：鋪滿整個畫面、完全透明，動畫產生的 JLabel 都放在這裡（座標與畫面一致）。
 * contains() 回傳 false，所以滑鼠事件與提示框會直接穿透到底下的元件。
 */
class AnimationLayer extends JPanel {

    AnimationLayer() {
        setOpaque(false);
        setLayout(null);
    }

    @Override
    public boolean contains(int x, int y) {
        return false;
    }
}
