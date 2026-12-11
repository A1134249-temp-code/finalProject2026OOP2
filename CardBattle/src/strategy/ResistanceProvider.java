package strategy;

/**
 * 「提供抗性」的最小介面。
 * 策略只依賴這個介面，而不依賴完整的角色類別，
 * 這樣 strategy 套件就不會反過來依賴 entity 套件（避免循環依賴）。
 */
public interface ResistanceProvider {
    /**
     * @return 該傷害類型的受傷倍率。1.0 = 正常、0.5 = 抗性（減半）、1.5 = 弱點、0 = 免疫
     */
    double getResistance(DamageType type);
}
