package gui.view;

import java.util.List;

/**
 * 一回合交鋒的「分鏡腳本」：由 Controller 從 Model 的戰鬥紀錄解析而來，交給 ClashAnimator 逐步演出。
 * 只有純資料，不含任何 Swing 元件，也不參照 Model 物件（所以動畫期間 Model 怎麼變都沒關係）。
 *
 * 結構：一個 Block 對應時間軸上的一列（一組拼點或一次單方面攻擊）；
 *       一個 Beat 是其中「一次擲骰與其結果」（一張卡有多顆戰鬥骰子時，會有多個 Beat）。
 */
public record ClashScript(List<Block> blocks) {

    public static final ClashScript EMPTY = new ClashScript(List.of());

    /**
     * @param clash true = 拼點、false = 單方面攻擊
     * @param key   用來對應時間軸的哪一列，格式："C|[勇者] P1|[木偶A] E1"（拼點）或 "S|[木偶A] E2|[勇者] P2"（單方面）
     */
    public record Block(boolean clash, String key, List<Beat> beats) {
    }

    /**
     * @param ownerA  第一個擲骰者（角色名稱）；拼點時是先被結算的那顆骰子的主人，單方面攻擊時是攻擊者
     * @param rollA   ownerA 擲出的點數
     * @param ownerB  拼點的另一方；單方面攻擊時為 null
     * @param rollB   ownerB 擲出的點數；沒有對手時為 -1
     * @param winner  拼點勝方角色名稱；平手或沒有對手時為 null
     * @param tie     是否平手
     * @param hitter  造成傷害的角色名稱；沒有傷害事件時為 null
     * @param victim  受傷的角色名稱
     * @param damage  實際扣除的血量
     * @param hpAfter 受傷後剩餘血量（直接取自紀錄，所以血條動畫的終點與 Model 一致）
     * @param hpMax   最大血量
     * @param diceA   ownerA 這次擲的戰鬥骰子，例如 "突刺2~5"（狀態 D 用來標出卡牌上正在使用的那一顆）
     * @param diceB   ownerB 這次擲的戰鬥骰子；沒有對手時為 null
     * @param tag     特殊事件標記：null（一般）/ BLEED（流血發作）/ DODGE（閃避成功）
     */
    public record Beat(String ownerA, int rollA, String ownerB, int rollB, String winner, boolean tie,
                       String hitter, String victim, int damage, int hpAfter, int hpMax,
                       String diceA, String diceB, String tag) {

        public static final String BLEED = "BLEED";     // 流血發作：擲骰者自己受傷，沒有擲骰與衝撞
        public static final String DODGE = "DODGE";     // 閃避成功：攻擊動畫照常，但 0 傷害

        public Beat(String ownerA, int rollA, String ownerB, int rollB, String winner, boolean tie,
                    String hitter, String victim, int damage, int hpAfter, int hpMax,
                    String diceA, String diceB) {
            this(ownerA, rollA, ownerB, rollB, winner, tie, hitter, victim, damage, hpAfter, hpMax, diceA, diceB, null);
        }

        public Beat(String ownerA, int rollA, String ownerB, int rollB, String winner, boolean tie,
                    String hitter, String victim, int damage, int hpAfter, int hpMax) {
            this(ownerA, rollA, ownerB, rollB, winner, tie, hitter, victim, damage, hpAfter, hpMax, null, null, null);
        }

        public boolean isBleed() {
            return BLEED.equals(tag);
        }

        public boolean isDodge() {
            return DODGE.equals(tag);
        }

        public boolean hasPair() {
            return ownerB != null;
        }

        public boolean hasHit() {
            return hitter != null;
        }
    }
}
