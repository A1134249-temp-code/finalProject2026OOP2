package battle;

/**
 * 重播中的一筆配置：我方骰（角色名.標籤）、手牌編號（1 起算）、卡牌 id、敵方骰（角色名.標籤）。
 * JSON 形式是陣列 ["勇者.P1", 2, "charge_slash", "木偶A.E1"]（見 data.ReplayCodec）。
 */
public record ReplayStep(String die, int handIndex, String cardId, String target) {

    /** 送進 SelectionState 的指令，例如「set 勇者.P1 2 木偶A.E1」。 */
    public String command() {
        return "set " + die + " " + handIndex + " " + target;
    }
}
