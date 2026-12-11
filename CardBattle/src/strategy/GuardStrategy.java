package strategy;

/** 防禦：本身不造成傷害；勝利 = 擋下，落敗時以自己的點數抵銷傷害；沒有對手可拼時進入反擊池。 */
public class GuardStrategy implements DiceStrategy {

    @Override
    public DamageType type() { return DamageType.GUARD; }

    @Override
    public String name() { return "防禦"; }

    @Override
    public int calculateDamage(int power, ResistanceProvider target) {
        return 0;
    }

    @Override
    public WinOutcome onWin(DiceStrategy loser) {
        return WinOutcome.BLOCK;
    }

    @Override
    public int reductionWhenLosing(int ownPower) {
        return ownPower;
    }

    @Override
    public boolean poolsWhenIdle() {
        return true;
    }
}
