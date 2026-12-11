package entity;

/** 速度骰子：掛載卡牌、宣告目標，並在結算時以 isResolved 避免重複行動。 */
public class SpeedDice {

    private final GameCharacter owner;   // 這顆骰子屬於場上的哪個角色

    private String label;                // P1、E2...（每回合排序後由角色重新編號）
    private int speed;
    private Card equippedCard;
    private SpeedDice declaredTarget;    // 擁有者「宣告」的目標（玩家指令 / 敵方意圖）
    private SpeedDice targetDice;        // 經過攔截判定後「實際」的目標
    private boolean isResolved;
    private int assignSeq;               // 配置順序，用於「以最後操作者為準」

    public SpeedDice(String label, GameCharacter owner) {
        this.label = label;
        this.owner = owner;
    }

    public boolean isLoaded() {
        return equippedCard != null;
    }

    public void assign(Card card, SpeedDice target, int seq) {
        this.equippedCard = card;
        this.declaredTarget = target;
        this.assignSeq = seq;
    }

    public void unassign() {
        this.equippedCard = null;
        this.declaredTarget = null;
        this.targetDice = null;
        this.assignSeq = 0;
    }

    /** 新回合重置：設定新的速度，並清空一切配置與結算標記。 */
    public void reset(int newSpeed) {
        unassign();
        this.speed = newSpeed;
        this.isResolved = false;
    }

    /** 例如「[勇者] P2」：用於指出目標。 */
    public String getFullLabel() {
        return "[" + owner.getName() + "] " + label;
    }

    /** 例如「[勇者] P2(速5)」：用於紀錄與預覽。 */
    public String describe() {
        return getFullLabel() + "(速" + speed + ")";
    }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public GameCharacter getOwner() { return owner; }
    public int getSpeed() { return speed; }
    public void setSpeed(int speed) { this.speed = speed; }
    public Card getEquippedCard() { return equippedCard; }
    public SpeedDice getDeclaredTarget() { return declaredTarget; }
    public SpeedDice getTargetDice() { return targetDice; }
    public void setTargetDice(SpeedDice targetDice) { this.targetDice = targetDice; }
    public boolean isResolved() { return isResolved; }
    public void setResolved(boolean resolved) { this.isResolved = resolved; }
    public int getAssignSeq() { return assignSeq; }

    /** 簡短形式，例如「P1(速5)」：盤面依角色分組列出時使用。 */
    @Override
    public String toString() {
        return label + "(速" + speed + ")";
    }
}
