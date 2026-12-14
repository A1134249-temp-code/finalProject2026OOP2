package gui.view;

import battle.BattleContext;
import entity.Card;
import entity.CombatDice;
import entity.SpeedDice;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;

/**
 * 【狀態 B：卡牌配置模式】三層式版面
 *   上層：左 = 單次交鋒特寫（懸停預覽）、右 = 敵方資訊（可點選的敵方骰子）
 *   中層：TimelinePanel（目前全場的預期交鋒，並即時插入「假想配置」那一列）
 *   底層：被選中角色的手牌（橫向展開）
 *
 * 操作：① 點選手牌 → ② 點選敵方骰子 → 透過 Listener 通知 Controller 組出 set 指令。
 *       右鍵點擊任何位置 → 取消。
 * 本面板只讀取 Model、絕不修改 Model。
 */
public class StateBPanel extends JPanel {

    /** 狀態 B 對外發出的事件，由 Controller 實作。 */
    public interface Listener {
        /** 玩家選好「我方骰子 + 手牌 + 敵方目標骰子」。 */
        void onAssignRequested(SpeedDice mine, Card card, SpeedDice target);

        /** 玩家按右鍵取消。 */
        void onCancelRequested();

        /** 玩家選了一張手牌（再點一次取消選取時不通知）。預設不處理。 */
        default void onCardSelected(Card card) {
        }
    }

    private final JLabel header = new JLabel();
    private final CloseUpPanel closeUp = new CloseUpPanel();
    private final EnemyInfoPanel enemyInfo = new EnemyInfoPanel();
    private final TimelinePanel timeline = new TimelinePanel();
    private final HandPanel hand = new HandPanel();

    private Listener listener;
    private SpeedDice die;
    private Card selectedCard;

    public StateBPanel() {
        setOpaque(true);
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 16, 12, 16));
        setLayout(new GridBagLayout());

        header.setFont(Theme.font(java.awt.Font.BOLD, 15f));
        header.setForeground(Theme.TEXT);
        header.setBorder(BorderFactory.createEmptyBorder(0, 4, 8, 0));

        JPanel top = new JPanel(new GridBagLayout());
        top.setOpaque(false);
        top.setPreferredSize(new Dimension(0, 250));
        GridBagConstraints t = new GridBagConstraints();
        t.fill = GridBagConstraints.BOTH;
        t.weighty = 1;
        t.gridx = 0;
        t.weightx = 0.56;
        t.insets = new Insets(0, 0, 0, 8);
        top.add(closeUp, t);
        t.gridx = 1;
        t.weightx = 0.44;
        t.insets = new Insets(0, 8, 0, 0);
        top.add(enemyInfo, t);

        timeline.setTitle("交鋒預覽（即時）");
        timeline.setPreferredSize(new Dimension(0, 200));
        hand.setPreferredSize(new Dimension(0, 206));

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.gridy = 0;
        c.weighty = 0;
        add(header, c);
        c.gridy = 1;
        c.weighty = 0.40;
        add(top, c);
        c.gridy = 2;
        c.weighty = 0.30;
        c.insets = new Insets(10, 0, 10, 0);
        add(timeline, c);
        c.gridy = 3;
        c.weighty = 0.30;
        c.insets = new Insets(0, 0, 0, 0);
        add(hand, c);

        enemyInfo.setHandler(new EnemyInfoPanel.Handler() {
            @Override
            public void onDiceClicked(SpeedDice d) {
                clickEnemy(d);
            }

            @Override
            public void onDiceHover(SpeedDice d, boolean entered) {
                hoverEnemy(d, entered);
            }
        });
        hand.setOnCardClicked(this::selectCard);

        // 右鍵點擊「任何位置」＝ 取消（含按鈕、捲動區等所有子元件）
        RightClickSupport.install(this, () -> {
            if (listener != null) {
                listener.onCancelRequested();
            }
        });
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /**
     * 進入狀態 B：針對 die 這顆我方骰子配置卡牌。
     * 必須在 EDT、且戰鬥執行緒正在等待玩家輸入時呼叫（Model 此刻不會被改動）。
     */
    public void open(BattleContext context, SpeedDice die) {
        this.die = die;
        this.selectedCard = null;

        header.setText("配置卡牌：" + die.describe());
        enemyInfo.rebuild(context.getEnemies());
        hand.rebuild(die.getOwner(), die);
        hand.setSelected(null);

        timeline.setAllyTester(context::isAlly);
        timeline.setGhost(null, null, null);
        timeline.setFocusDice(die);
        timeline.updateTimeline(context.globalDiceList());
        showIdleCloseUp();
    }

    // ------------------------------------------------------------------
    // 互動（套件可見，方便測試）
    // ------------------------------------------------------------------
    // ---- 檢查用 ----
    /** 每張手牌：{卡名, 按鈕標題（有卡牌效果時以 ◆ 開頭）, 提示框全文}。 */
    public List<String[]> handButtons() {
        return hand.describeButtons();
    }

    /** 特寫左側（我方卡牌）目前顯示的行。 */
    public List<String> closeUpMineLines() {
        return closeUp.leftLines();
    }

    /** 等同在手牌上點一下這張牌。 */
    public void selectCardForTest(Card card) {
        selectCard(card);
    }

    void selectCard(Card card) {
        selectedCard = (card == selectedCard) ? null : card;     // 再點一次同一張 = 取消選取
        hand.setSelected(selectedCard);
        timeline.setGhost(null, null, null);
        showIdleCloseUp();
        if (selectedCard != null && listener != null) {
            listener.onCardSelected(selectedCard);
        }
    }

    void hoverEnemy(SpeedDice enemy, boolean entered) {
        // 純灰階預覽（不需要先選牌）：將會拼點 = 深黑色粗實線；單方面 = 淺灰色虛線
        enemyInfo.setPreview(entered && die != null ? enemy : null,
                entered && die != null ? ClashPredictor.predict(die, enemy).clash() : false);
        if (selectedCard == null) {
            return;
        }
        if (!entered) {
            timeline.setGhost(null, null, null);
            showIdleCloseUp();
            return;
        }
        ClashPredictor.Prediction p = ClashPredictor.predict(die, enemy);
        closeUp.showPreview(
                die.getFullLabel(), die.getSpeed(), cardLines(selectedCard),
                enemy.getFullLabel(), enemy.getSpeed(), enemyLines(enemy),
                p.clash(), p.pill(), p.pillColor(), p.message());
        timeline.setGhost(die, enemy, selectedCard);
    }

    /** 檢查用：敵方資訊中某顆骰子目前的預覽外框。 */
    public SpeedDiceButton.Hint enemyHintOf(SpeedDice enemy) {
        return enemyInfo.hintOf(enemy);
    }

    /** 新手教學要框起來提示的區塊。 */
    java.awt.Component handArea() { return hand; }
    java.awt.Component enemyInfoArea() { return enemyInfo; }
    /** 新手教學：說明框盡量不要蓋住的區塊（懸停預覽、交鋒預覽）。 */
    List<java.awt.Component> guideAvoidAreas() { return List.of(closeUp, timeline); }

    /** 檢查用：每個敵方角色顯示的抗性文字。 */
    public List<String> enemyResistanceTexts() {
        return enemyInfo.resistanceTexts();
    }

    void clickEnemy(SpeedDice enemy) {
        if (selectedCard == null) {
            return;                                   // 還沒選牌：不動作
        }
        if (listener != null) {
            listener.onAssignRequested(die, selectedCard, enemy);
        }
    }

    // ------------------------------------------------------------------
    // 特寫內容
    // ------------------------------------------------------------------
    private void showIdleCloseUp() {
        if (selectedCard == null) {
            closeUp.showIdle();
        } else {
            closeUp.showMine(die.getFullLabel(), die.getSpeed(), cardLines(selectedCard));
        }
    }

    /** 卡名（花費）+ Card.describeLines()（◆ 卡牌效果 / 骰子 / 「  - 」骰子效果）。 */
    static List<String> cardLines(Card card) {
        return EffectGlyphs.fullText(card);
    }

    private List<String> enemyLines(SpeedDice enemy) {
        List<String> lines = new ArrayList<>();
        if (!enemy.isLoaded()) {
            lines.add("空載");
            return lines;
        }
        lines.addAll(EffectGlyphs.fullText(enemy.getEquippedCard()));
        SpeedDice target = enemy.getTargetDice();
        lines.add("目前指向：" + (target == null ? "無" : target.getFullLabel()));
        return lines;
    }
}
