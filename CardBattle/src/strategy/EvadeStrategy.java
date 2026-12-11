package strategy;

/**
 * 閃避：本身不造成傷害。
 *  - 贏進攻骰 = DODGE（0 傷害、不觸發對方命中），並保留重用；贏防禦型 = BLOCK。
 *  - 落敗沒有減傷；與防禦型骰子相遇互不構成傷害；在反擊池中勝利時留在池頭；沒有對手可拼時進入反擊池。
 */
public class EvadeStrategy implements DiceStrategy {

    @Override
    public DamageType type() { return DamageType.EVADE; }

    @Override
    public String name() { return "閃避"; }

    @Override
    public int calculateDamage(int power, ResistanceProvider target) {
        return 0;
    }

    @Override
    public WinOutcome onWin(DiceStrategy loser) {
        return loser.type().isAttack() ? WinOutcome.DODGE : WinOutcome.BLOCK;
    }

    @Override
    public boolean retainedAfterWin(DiceStrategy loser) {
        return loser.type().isAttack();
    }

    @Override
    public boolean staysInPoolAfterWin() {
        return true;
    }

    @Override
    public boolean neutralWith(DiceStrategy other) {
        return other.type().isDefense();
    }

    @Override
    public boolean poolsWhenIdle() {
        return true;
    }
}
