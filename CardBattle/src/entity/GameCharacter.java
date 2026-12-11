package entity;

import strategy.DamageType;
import strategy.ResistanceProvider;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/**
 * 基礎角色（對應需求中的 Character，改名以避免與 java.lang.Character 混淆）。
 * 持有：名稱、HP、Cost、抗性、速度骰子清單，以及牌庫 / 手牌 / 棄牌堆。
 */
public abstract class GameCharacter implements ResistanceProvider {

    private static final int HAND_LIMIT = 7;

    private final String name;
    private final CharacterStats stats;
    private final String dicePrefix;
    private final List<SpeedDice> speedDice = new ArrayList<>();
    private final List<Card> drawPile = new ArrayList<>();
    private final List<Card> hand = new ArrayList<>();
    private final List<Card> discardPile = new ArrayList<>();
    private final Map<DamageType, Double> resistances = new EnumMap<>(DamageType.class);

    /** 反擊池（FIFO）：交鋒時迎擊來襲的進攻骰；回合結束或角色陣亡時清空。每顆都帶著來源卡與位置。 */
    private final Deque<PooledDice> counterPool = new ArrayDeque<>();

    /** 狀態（流血、強壯…）：active = 本回合、pending = 下回合才轉入。 */
    private final StatusSet statuses = new StatusSet();

    private Random random = new Random();
    private Consumer<String> eventLog = line -> { };
    private int hp;
    private int cost;

    protected GameCharacter(String name, CharacterStats stats, String dicePrefix) {
        this.name = name;
        this.stats = stats;
        this.dicePrefix = dicePrefix;
        this.hp = stats.maxHp();
        this.cost = Math.min(stats.startCost(), stats.maxCost());
        for (int i = 1; i <= stats.speedDiceCount(); i++) {
            speedDice.add(new SpeedDice(dicePrefix + i, this));
        }
    }

    /** 由 BattleContext 注入同一個 Random，讓整場戰鬥（含效果抽牌）可用 seed 重現。 */
    public void useRandom(Random random) {
        this.random = random;
    }

    /** 由 BattleContext 注入：讓特效能把訊息寫進戰鬥紀錄。 */
    public void useEventLog(Consumer<String> eventLog) {
        this.eventLog = eventLog == null ? line -> { } : eventLog;
    }

    /** 特效專用：寫一行戰鬥紀錄（縮排 4 格，不以 [ 開頭，GUI 解析時會略過）。 */
    public void logEvent(String message) {
        eventLog.accept("    * " + message);
    }

    protected Random rng() {
        return random;
    }

    /** 準備階段：產生攻擊意圖（只有 AI 角色需要覆寫）。 */
    public void planIntents(List<GameCharacter> opponents) {
        // 玩家控制的角色不需要
    }

    // ---- 牌組 ----
    public void setDeck(List<Card> cards) {
        drawPile.clear();
        hand.clear();
        discardPile.clear();
        drawPile.addAll(cards);
    }

    public void shuffleDeck() {
        Collections.shuffle(drawPile, random);
    }

    /** 抽牌；牌庫空了就把棄牌堆洗回去。手牌達上限就停止。 */
    public void draw(int count) {
        for (int i = 0; i < count && hand.size() < HAND_LIMIT; i++) {
            if (drawPile.isEmpty()) {
                if (discardPile.isEmpty()) {
                    return;
                }
                drawPile.addAll(discardPile);
                discardPile.clear();
                Collections.shuffle(drawPile, random);
            }
            hand.add(drawPile.remove(drawPile.size() - 1));
        }
    }

    public List<Card> getHand() {
        return Collections.unmodifiableList(hand);
    }

    /** 結束階段：把已使用的卡牌丟進棄牌堆，並清空所有速度骰子的配置。 */
    public void discardUsedCards() {
        for (SpeedDice die : speedDice) {
            Card card = die.getEquippedCard();
            if (card != null) {
                hand.remove(card);
                discardPile.add(card);
            }
            die.unassign();
        }
    }

    // ---- 速度骰子 ----
    /** 即時檢視（排序後這個清單的順序會跟著改變）。 */
    public List<SpeedDice> getSpeedDice() {
        return Collections.unmodifiableList(speedDice);
    }

    public void rollSpeedDice() {
        int range = stats.speedMax() - stats.speedMin() + 1;
        for (SpeedDice die : speedDice) {
            die.reset(stats.speedMin() + random.nextInt(range));
        }
    }

    /** 依速度由大到小排序（穩定排序），並依新順序重新編號：P1 永遠是最快的骰子。 */
    public void sortSpeedDice() {
        speedDice.sort(Comparator.comparingInt(SpeedDice::getSpeed).reversed());
        for (int i = 0; i < speedDice.size(); i++) {
            speedDice.get(i).setLabel(dicePrefix + (i + 1));
        }
    }

    public SpeedDice findDiceHolding(Card card) {
        for (SpeedDice die : speedDice) {
            if (die.getEquippedCard() == card) {
                return die;
            }
        }
        return null;
    }

    // ---- Cost ----
    /** 目前所有已配置卡牌的 Cost 總和（尚未真正扣除）。 */
    public int equippedCost() {
        int total = 0;
        for (SpeedDice die : speedDice) {
            if (die.isLoaded()) {
                total += die.getEquippedCard().getCost();
            }
        }
        return total;
    }

    public void spendCost(int amount) {
        if (amount > cost) {
            throw new IllegalStateException(name + " 的 Cost 不足");
        }
        cost -= amount;
    }

    /** 每回合自然恢復。 */
    public void regenCost() {
        cost = Math.min(stats.maxCost(), cost + stats.costRegen());
    }

    // ---- 生命 ----
    /** @return 實際扣除的血量。HP 歸零（陣亡）時一併清空反擊池。 */
    public int takeDamage(int amount) {
        int actual = Math.min(hp, Math.max(0, amount));
        hp -= actual;
        if (hp <= 0) {
            counterPool.clear();
        }
        return actual;
    }

    /** 恢復 Cost（不超過上限）。 */
    public void restoreCost(int amount) {
        cost = Math.min(stats.maxCost(), cost + Math.max(0, amount));
    }

    // ---- 狀態（一般化）----
    public void addStatus(StatusType type, int layers, StatusTiming when) {
        statuses.add(type, layers, when);
    }

    public int getStatus(StatusType type) {
        return statuses.get(type);
    }

    public int getPendingStatus(StatusType type) {
        return statuses.getPending(type);
    }

    /** 擲這顆骰子時，所有狀態的點數加成總和（例如強壯只加進攻骰）。 */
    public int statusPowerBonus(CombatDice dice) {
        return statuses.powerBonus(dice);
    }

    /** 回合結束：active = decay(active) + pending；pending 清空（強壯清空後轉入下回合的量；流血保留）。 */
    public void advanceStatuses() {
        statuses.advance();
    }

    /** GUI 用：本回合生效中的狀態（只含非 0）。 */
    public Map<StatusType, Integer> statusSnapshot() {
        return statuses.activeSnapshot();
    }

    /** GUI 用：下回合才轉入的狀態（只含非 0）。 */
    public Map<StatusType, Integer> pendingStatusSnapshot() {
        return statuses.pendingSnapshot();
    }

    // ---- 相容包裝（保留舊 API）----
    public int getBleed() { return getStatus(StatusType.BLEED); }

    public void addBleed(int layers) {
        addStatus(StatusType.BLEED, layers, StatusTiming.NOW);
    }

    /**
     * 擲出進攻骰時的流血結算：受到等同層數的傷害，隨後層數減半（無條件捨去，歸零就是移除）。
     * @return 實際受到的傷害（沒有流血回傳 0）
     */
    public int triggerBleed() {
        int bleed = getBleed();
        if (bleed <= 0) {
            return 0;
        }
        int damage = takeDamage(bleed);
        statuses.setActive(StatusType.BLEED, bleed / 2);
        return damage;
    }

    public int getStrength() { return getStatus(StatusType.STRENGTH); }

    public int getNextTurnStrength() { return getPendingStatus(StatusType.STRENGTH); }

    /** 下一回合開始時才生效的強壯。 */
    public void addNextTurnStrength(int layers) {
        addStatus(StatusType.STRENGTH, layers, StatusTiming.NEXT_TURN);
    }

    // ---- 反擊池 ----
    /** 加入反擊池末尾（沒有來源卡：不套用修正、沒有卡牌層級效果）。陣亡的角色不再接受。 */
    public void addToCounterPool(CombatDice dice) {
        addToCounterPool(new PooledDice(dice, null, -1));
    }

    /** 加入反擊池末尾（帶來源卡與位置）。陣亡的角色不再接受。 */
    public void addToCounterPool(PooledDice pooled) {
        if (isAlive()) {
            counterPool.addLast(pooled);
        }
    }

    /** 池頭（下一顆要迎擊的骰子），空池回傳 null。不取出。 */
    public PooledDice peekCounter() {
        return counterPool.peekFirst();
    }

    /** 取出（移除）池頭，空池回傳 null。 */
    public PooledDice pollCounter() {
        return counterPool.pollFirst();
    }

    public void clearCounterPool() {
        counterPool.clear();
    }

    /** 反擊池內容快照（頭 → 尾）。 */
    public List<CombatDice> getCounterPool() {
        return counterPool.stream().map(PooledDice::dice).toList();
    }

    public boolean isAlive() {
        return hp > 0;
    }

    // ---- 抗性 ----
    public void setResistance(DamageType type, double multiplier) {
        resistances.put(type, multiplier);
    }

    @Override
    public double getResistance(DamageType type) {
        return resistances.getOrDefault(type, 1.0);
    }

    // ---- getters ----
    public String getName() { return name; }
    public String getDicePrefix() { return dicePrefix; }
    public int getHp() { return hp; }
    public int getMaxHp() { return stats.maxHp(); }
    public int getCost() { return cost; }
    public int getMaxCost() { return stats.maxCost(); }
    public int getDrawPileSize() { return drawPile.size(); }
    public int getDiscardPileSize() { return discardPile.size(); }
}
