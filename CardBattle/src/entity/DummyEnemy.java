package entity;

import strategy.DamageType;

import java.util.ArrayList;
import java.util.List;

/** 測試木偶：抗斬擊、怕突刺。AI 隨機為每顆速度骰子挑一張付得起的牌，並隨機指向對方存活角色的某顆骰子。 */
public class DummyEnemy extends GameCharacter {

    public DummyEnemy(String name, CharacterStats stats) {
        super(name, stats, "E");
        setResistance(DamageType.SLASH, 0.5);
        setResistance(DamageType.PIERCE, 1.5);
    }

    @Override
    public void planIntents(List<GameCharacter> opponents) {
        List<SpeedDice> targets = opponents.stream()
                .filter(GameCharacter::isAlive)
                .flatMap(c -> c.getSpeedDice().stream())
                .toList();
        if (targets.isEmpty()) {
            return;
        }

        List<Card> pool = new ArrayList<>(getHand());
        int budget = getCost();

        for (SpeedDice die : getSpeedDice()) {
            final int remaining = budget;
            List<Card> affordable = pool.stream().filter(c -> c.getCost() <= remaining).toList();
            if (affordable.isEmpty()) {
                continue;   // 這顆骰子空載
            }
            Card card = affordable.get(rng().nextInt(affordable.size()));
            pool.remove(card);
            budget -= card.getCost();
            die.assign(card, targets.get(rng().nextInt(targets.size())), 0);
        }
    }
}
