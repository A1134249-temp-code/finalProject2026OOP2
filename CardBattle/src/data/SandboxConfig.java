package data;

import java.util.ArrayList;
import java.util.List;

/**
 * 木偶訓練場的自訂設定（不寫入正式存檔）。
 * 範圍：木偶 1~4 隻、HP 10~100、速度 1~12（min <= max）、速度骰 1~3 顆、抗性 0.5 / 1.0 / 1.5、牌組 1~20 張（可從全部卡牌挑）。
 */
public record SandboxConfig(int puppetCount, int hp, int speedMin, int speedMax, int diceCount,
                            double slashRes, double pierceRes, double bluntRes, List<String> deckCardIds) {

    public static final int MIN_COUNT = 1, MAX_COUNT = 4;
    public static final int MIN_HP = 10, MAX_HP = 100;
    public static final int MIN_SPEED = 1, MAX_SPEED = 12;
    public static final int MIN_DICE = 1, MAX_DICE = 3;
    public static final int MIN_DECK = 1, MAX_DECK = 20;
    public static final List<Double> RESISTANCE_CHOICES = List.of(0.5, 1.0, 1.5);

    public SandboxConfig {
        deckCardIds = List.copyOf(deckCardIds);
    }

    public List<String> validate(GameData data) {
        List<String> problems = new ArrayList<>();
        if (puppetCount < MIN_COUNT || puppetCount > MAX_COUNT) {
            problems.add("木偶數量需為 " + MIN_COUNT + "~" + MAX_COUNT);
        }
        if (hp < MIN_HP || hp > MAX_HP) {
            problems.add("HP 需為 " + MIN_HP + "~" + MAX_HP);
        }
        if (speedMin < MIN_SPEED || speedMax > MAX_SPEED || speedMin > speedMax) {
            problems.add("速度範圍需為 " + MIN_SPEED + "~" + MAX_SPEED + " 且 min <= max");
        }
        if (diceCount < MIN_DICE || diceCount > MAX_DICE) {
            problems.add("速度骰子數需為 " + MIN_DICE + "~" + MAX_DICE);
        }
        for (double r : new double[]{slashRes, pierceRes, bluntRes}) {
            boolean ok = false;
            for (double c : RESISTANCE_CHOICES) {
                ok |= c == r;
            }
            if (!ok) {
                problems.add("抗性倍率只能是 0.5 / 1.0 / 1.5");
                break;
            }
        }
        if (deckCardIds.size() < MIN_DECK || deckCardIds.size() > MAX_DECK) {
            problems.add("木偶牌組需為 " + MIN_DECK + "~" + MAX_DECK + " 張");
        }
        for (String id : deckCardIds) {
            if (data.card(id) == null) {
                problems.add("不存在的卡牌 id：" + id);
                break;
            }
        }
        return problems;
    }
}
