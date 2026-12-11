package entity;

/**
 * 狀態效果。新增 buff / debuff 只要：在這裡加一個列舉值（覆寫 powerBonus / decayAtTurnEnd），
 * 再到 data.EffectRegistry 註冊一行 StatusAction。
 * 列舉順序 = 戰鬥紀錄「[狀態]」行與 GUI 的列出順序（流血在前，與基準戰鬥紀錄的順序一致）。
 */
public enum StatusType {
    BLEED("流血", Polarity.DEBUFF) {
        @Override
        public int decayAtTurnEnd(int layers) {
            return layers;             // 不隨回合消退，擲進攻骰時才減半（GameCharacter.triggerBleed）
        }

        @Override
        public String describe(int layers) {
            return "擲進攻骰時受傷，之後減半";
        }
    },
    STRENGTH("強壯", Polarity.BUFF) {
        @Override
        public int powerBonus(CombatDice dice, int layers) {
            return dice.isAttack() ? layers : 0;
        }

        @Override
        public String describe(int layers) {
            return "進攻骰點數 +" + layers;
        }
    };

    public enum Polarity { BUFF, DEBUFF }

    private final String displayName;
    private final Polarity polarity;

    StatusType(String displayName, Polarity polarity) {
        this.displayName = displayName;
        this.polarity = polarity;
    }

    public String displayName() { return displayName; }

    public Polarity polarity() { return polarity; }

    /** 給玩家看的效果說明（狀態 C 用）。 */
    public String describe(int layers) {
        return displayName + " " + layers + " 層";
    }

    /** 擲這顆骰子時的點數加成（依骰種決定），預設 0。 */
    public int powerBonus(CombatDice dice, int layers) {
        return 0;
    }

    /** 回合結束時剩下的層數，預設 0（只持續一回合）。 */
    public int decayAtTurnEnd(int layers) {
        return 0;
    }
}
