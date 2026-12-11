package gui.scene;

import battle.BattleContext;
import entity.SpeedDice;
import gui.controller.GameController;
import gui.controller.GameController.GuideEvent;
import gui.view.GameScreen;
import gui.view.GameScreen.GuideTarget;
import gui.view.TutorialLayer;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 新手教學的流程：跟著玩家真正的操作一步步提示（點速度骰 → 選牌 → 點敵人的骰子 → 開始交鋒 → 看紀錄），
 * 第 2 回合講完戰鬥紀錄後就交給玩家自己打完。任何時候都可以按「結束教學」關掉提示，戰鬥照常進行。
 * 只讀取畫面與盤面（輪到玩家輸入時），不會替玩家送出任何指令。
 */
public class TutorialGuide {

    /** 等待中的下一則提示（有些提示要等 Model 處理完、畫面刷新後才顯示）。 */
    private enum Pending { NONE, INTRO, AFTER_ASSIGN, START, AFTER_CLASH }

    private final GameController battle;
    private final GameScreen screen;
    private final TutorialLayer layer;
    private Pending pending = Pending.INTRO;
    private boolean assignedOnce;
    private boolean clashSeen;                     // 第一次交鋒之後只剩「戰鬥紀錄 → 換你了」兩則
    private boolean finished;                      // 講完或被關掉：之後不再提示
    private List<SpeedDice> allyDice = List.of();
    private List<SpeedDice> enemyDice = List.of();
    private SpeedDice focusDie;

    public TutorialGuide(GameController battle, GameScreen screen) {
        this.battle = battle;
        this.screen = screen;
        this.layer = screen.guideLayer();
        layer.setAvoid(screen::guideAvoid);
        battle.setGuideListener(this::onEvent);
    }

    void onEvent(GuideEvent e) {
        if (finished) {
            return;
        }
        if (e == GuideEvent.FINISHED) {
            stop();
            return;
        }
        if (e == GuideEvent.SELECTION_READY) {
            capture();
            Pending p = pending;
            pending = Pending.NONE;
            switch (p) {
                case INTRO -> intro();
                case AFTER_ASSIGN -> afterAssign();
                case START -> startClash();
                case AFTER_CLASH -> combatLog();
                case NONE -> layer.refresh();               // 盤面重畫了（例如取消配置），框跟著更新
            }
            return;
        }
        if (e == GuideEvent.CLASH_STARTED) {
            clashSeen = true;
            pending = Pending.AFTER_CLASH;
            watchClash();
            return;
        }
        if (clashSeen) {
            return;                                         // 第 2 回合起不再逐步帶出牌
        }
        switch (e) {
            case STATE_B_OPENED -> pickCard();
            case CARD_SELECTED -> pickTarget();
            case ASSIGNED -> {
                layer.hideGuide();                          // 等 Model 處理完、畫面刷新後再提示下一步
                pending = assignedOnce ? Pending.START : Pending.AFTER_ASSIGN;
                assignedOnce = true;
            }
            case CANCELLED -> pickDie();
            default -> { }
        }
    }

    /** 輪到玩家輸入時記下雙方的骰子（之後每次重畫都用這些骰子去找畫面上的按鈕）。 */
    private void capture() {
        BattleContext ctx = battle.contextWhileAwaiting();
        if (ctx == null) {
            return;
        }
        allyDice = ctx.aliveDice(ctx.getAllies());
        enemyDice = ctx.aliveDice(ctx.getEnemies());
        focusDie = null;
        for (SpeedDice e : enemyDice) {
            SpeedDice t = e.getDeclaredTarget();
            if (e.isLoaded() && t != null && allyDice.contains(t) && !t.isLoaded()) {
                focusDie = t;                       // 被敵人瞄準、還沒出牌的骰子最值得先處理
                break;
            }
        }
        if (focusDie == null) {
            focusDie = allyDice.stream().filter(d -> !d.isLoaded()).findFirst()
                    .orElse(allyDice.isEmpty() ? null : allyDice.get(0));
        }
    }

    // ------------------------------------------------------------------
    // 每一則提示
    // ------------------------------------------------------------------
    private void intro() {
        show("<b>新手教學</b><br>這是一場練習戰鬥，不會存檔，也不會上傳排行榜。<br>"
                        + "上方是敵人（木偶），下方是你的勇者。把敵人的 HP 打到 0 就贏了。",
                List::of, next(this::speedDice));
    }

    private void speedDice() {
        show("<b>速度骰</b><br>框起來的方框是勇者的「速度骰」，裡面的數字是這回合的速度。<br>"
                        + "每顆速度骰可以出一張牌；速度越快，越先行動。",
                () -> screen.diceButtons(allyDice), next(this::enemyIntent));
    }

    private void enemyIntent() {
        show("<b>敵人的意圖</b><br>木偶的速度骰也擲好了。<b>實線框</b>代表它已經出牌、正瞄準你的某顆速度骰；"
                        + "<b>虛線框</b>代表空著、這回合不行動。<br>滑鼠停在骰子上可以看到詳細資訊。",
                () -> screen.diceButtons(enemyDice), next(this::pickDie));
    }

    private void pickDie() {
        boolean targeted = enemyDice.stream().anyMatch(e -> e.isLoaded() && e.getDeclaredTarget() == focusDie);
        show("<b>出牌（1/3）</b><br>" + (targeted
                        ? "木偶正瞄準你框起來的這顆速度骰。點一下它，幫它出牌應戰。"
                        : "點一下框起來的這顆速度骰，幫它出牌。"),
                () -> focusDie == null ? List.of() : screen.diceButtons(List.of(focusDie)), skipOnly());
    }

    private void pickCard() {
        show("<b>出牌（2/3）</b><br>下方是勇者的手牌。卡牌左上的數字是費用；右上角「Cost 3/5」是你目前剩下的費用。<br>"
                        + "卡上寫的是這張牌的戰鬥骰：「斬擊 2~4」會擲出 2~4 點斬擊傷害，「防禦」可以抵銷對方的傷害。<br>"
                        + "點一張牌選它。按右鍵可以取消、回到上一頁。",
                () -> List.of(screen.guideTarget(GuideTarget.HAND)), skipOnly());
    }

    private void pickTarget() {
        show("<b>出牌（3/3）</b><br>上方是敵人的資訊。「抗性倍率」是受到各種傷害的倍率："
                        + "×1.5 是<b>弱點</b>（多打五成），低於 ×1.0 是<b>抗性</b>（打折扣）。"
                        + "這隻木偶怕突刺（×1.5），斬擊只吃 ×0.5，所以放血刺比輕斬痛得多。<br>"
                        + "把滑鼠移到敵人的速度骰上，左上角會預覽結果：<br>"
                        + "・<b>拼點</b>：雙方互相瞄準，比戰鬥骰點數，輸的一方被破壞。你的速度比它快時，還能搶下它的攻擊改成拼點。<br>"
                        + "・<b>單方面</b>：沒有形成拼點，直接造成傷害，但也擋不住對方打你。<br>"
                        + "點敵人的速度骰完成出牌。",
                () -> List.of(screen.guideTarget(GuideTarget.ENEMY_INFO)), skipOnly());
    }

    private void afterAssign() {
        show("<b>出牌完成</b><br>出好牌的速度骰會變成實線框；對它按右鍵可以取消重出。<br>"
                        + "其他還是虛線框的速度骰也可以照樣出牌，只要費用夠。",
                () -> screen.diceButtons(allyDice), next(this::startClash));
    }

    private void startClash() {
        show("<b>開始交鋒</b><br>想出的牌都配置好後，按「開始交鋒」或空白鍵。<br>沒有出牌的速度骰這回合不行動。",
                () -> List.of(screen.guideTarget(GuideTarget.START_BUTTON)), skipOnly());
    }

    private void watchClash() {
        show("<b>交鋒演出</b><br>系統依速度由快到慢，一組一組結算。<br>"
                        + "全局畫面左側的「模式」可以切換自動 / 手動播放，「速度」可以加快演出；手動模式下點滑鼠或按空白鍵繼續。",
                List::of, List.of());
    }

    private void combatLog() {
        show("<b>戰鬥紀錄</b><br>中間是上一回合的紀錄：每次擲骰、拼點勝負、造成多少傷害都寫在這裡，可以用「上一回合 / 下一回合」翻看。<br>"
                        + "每回合開始會回復費用、抽 1 張牌，速度骰也會重擲。",
                () -> List.of(screen.guideTarget(GuideTarget.COMBAT_LOG)), next(this::freePlay));
    }

    private void freePlay() {
        show("<b>換你了</b><br>接下來請自己打完這場。小提示：<br>"
                        + "・敵人瞄準你時，用速度骰應戰，就能把它的攻擊變成拼點。<br>"
                        + "・攻擊敵人的弱點（倍率 ×1.5）比較痛；之後的敵人弱點各不相同，可以到「隊伍整備」換牌。<br>"
                        + "・點角色頭像可以看詳細資料。",
                List::of, List.of(new TutorialLayer.Action("開始自己打", this::stop)));
    }

    // ------------------------------------------------------------------
    private void show(String html, Supplier<List<Component>> targets, List<TutorialLayer.Action> actions) {
        if (!finished) {
            layer.show(html, targets, actions);
        }
    }

    private List<TutorialLayer.Action> next(Runnable step) {
        List<TutorialLayer.Action> out = new ArrayList<>();
        out.add(new TutorialLayer.Action("下一步", step));
        out.addAll(skipOnly());
        return out;
    }

    private List<TutorialLayer.Action> skipOnly() {
        return List.of(new TutorialLayer.Action("結束教學", this::stop));
    }

    /** 關掉提示，戰鬥照常進行。 */
    void stop() {
        finished = true;
        layer.hideGuide();
    }

    /** 檢查用：教學是否已結束（講完或被關掉）。 */
    public boolean isFinished() {
        return finished;
    }
}
