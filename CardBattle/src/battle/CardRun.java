package battle;

import entity.Card;
import entity.CardRef;
import entity.CombatDice;
import entity.DiceSlot;
import entity.EffectTrigger;
import entity.GameCharacter;
import entity.SpeedDice;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * 一張已配置的卡在「這一次交鋒結算」中的執行紀錄。ClashState.handle() 開頭建立、結束即丟棄，
 * 只存在戰鬥執行緒上。骰子身分一律是 (CardRun, index) = {@link Slot}，修正值與觸發旗標都記在這裡，
 * 不寫回 Card / CombatDice（兩者不可變、而且同名卡的副本共用 CombatDice 實例）。
 */
final class CardRun implements CardRef {

    final SpeedDice die;
    final Card card;
    final GameCharacter owner;
    final List<CombatDice> dice;
    final List<Slot> slots;

    /** 卡牌層級觸發旗標：每種時機至多 1 次。 */
    boolean used;
    boolean clashFired;
    boolean unopposedFired;
    boolean hitFired;
    boolean killFired;

    CardRun(SpeedDice die) {
        this.die = die;
        this.card = die.getEquippedCard();
        this.owner = die.getOwner();
        this.dice = card.getDice();
        List<Slot> list = new ArrayList<>();
        for (int i = 0; i < dice.size(); i++) {
            list.add(new Slot(i));
        }
        this.slots = List.copyOf(list);
    }

    /** 會主動參與拼點 / 攻擊的槽位（不含反擊骰）。 */
    List<Slot> activeSlots() {
        List<Slot> out = new ArrayList<>();
        for (Slot s : slots) {
            if (!s.dice().isCounter()) {
                out.add(s);
            }
        }
        return out;
    }

    @Override
    public GameCharacter owner() { return owner; }

    @Override
    public Card card() { return card; }

    @Override
    public String dieLabel() { return die.getLabel(); }

    @Override
    public List<Slot> slots() { return slots; }

    /** 一顆骰子的身分與執行期狀態。 */
    final class Slot implements DiceSlot {
        final int index;
        /** PRE_ROLL 類觸發（ON_USE / ON_CLASH / ON_UNOPPOSED）每槽位每回合只觸發一次。 */
        final EnumSet<EffectTrigger> preRollFired = EnumSet.noneOf(EffectTrigger.class);
        int rollCount;

        Slot(int index) {
            this.index = index;
        }

        @Override
        public CardRun card() { return CardRun.this; }

        @Override
        public int index() { return index; }

        @Override
        public CombatDice dice() { return dice.get(index); }

        CardRun run() { return CardRun.this; }

        @Override
        public String toString() {
            return describe();
        }
    }
}
