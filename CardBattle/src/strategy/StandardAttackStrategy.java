package strategy;

/**
 * 標準攻擊策略：斬 / 突 / 打三種攻擊共用同一套算法——
 *     最終傷害 = 骰子點數 × 目標對應該屬性的抗性倍率（四捨五入，不小於 0）
 * 沒有任何穿透、保底之類的額外公式；屬性之間的差異只來自「目標的抗性倍率」。
 * （防禦骰不造成傷害，請使用 {@link GuardStrategy}。）
 */
public class StandardAttackStrategy implements DiceStrategy {

    private final DamageType type;

    public StandardAttackStrategy(DamageType type) {
        if (type.isDefense()) {
            throw new IllegalArgumentException("防禦屬性不造成傷害，請使用 GuardStrategy: " + type);
        }
        this.type = type;
    }

    @Override
    public DamageType type() {
        return type;
    }

    @Override
    public String name() {
        return type.getDisplayName();
    }

    @Override
    public int calculateDamage(int power, ResistanceProvider target) {
        double multiplier = target.getResistance(type);
        return Math.max(0, (int) Math.round(power * multiplier));
    }

    @Override
    public WinOutcome onWin(DiceStrategy loser) {
        return WinOutcome.HIT;
    }
}
