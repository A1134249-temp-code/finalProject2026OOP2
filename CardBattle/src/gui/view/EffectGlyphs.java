package gui.view;

import entity.Card;
import entity.CombatDice;

import java.util.ArrayList;
import java.util.List;

/**
 * GUI 上的效果標記。只用 ASCII 與 Big5 內的 ◆（卡牌效果）、★（骰子效果），
 * 避免 Windows 字型缺字變成方框（↩、▶ 這類不在 Big5 的符號一律不用）。
 */
public final class EffectGlyphs {

    public static final String CARD_MARK = "◆";
    public static final String DICE_MARK = "★";

    private EffectGlyphs() {
    }

    /** 空間不足時的骰子行，例如「斬擊3~6 ★」「防禦2~5 反擊」。 */
    public static String diceLine(CombatDice cd) {
        return cd.label() + (cd.isCounter() ? " 反擊" : "") + (cd.effects().isEmpty() ? "" : " " + DICE_MARK);
    }

    /** 標題：有卡牌效果時前面加 ◆。 */
    public static String title(Card card) {
        return (card.getEffects().isEmpty() ? "" : CARD_MARK + " ") + card.getName();
    }

    /** 提示框全文：卡名（花費）+ Card.describeLines()。 */
    public static List<String> fullText(Card card) {
        List<String> lines = new ArrayList<>();
        lines.add(card.getName() + "（花費 " + card.getCost() + "）");
        lines.addAll(card.describeLines());
        return lines;
    }
}
