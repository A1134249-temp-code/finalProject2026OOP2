package battle;

/** 戰鬥結果。沒有平手：我方全滅一律算敗北，只有「我方至少 1 人存活且敵方全滅」才算勝利。 */
public enum BattleResult {
    PLAYER_WIN, ENEMY_WIN
}
