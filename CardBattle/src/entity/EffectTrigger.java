package entity;

import java.util.EnumSet;
import java.util.Set;

import static entity.EffectPhase.POST_ROLL;
import static entity.EffectPhase.PRE_ROLL;
import static entity.EffectPhase.SETUP;
import static entity.EffectScope.CARD;
import static entity.EffectScope.DICE;

/** 效果的觸發時機。 */
public enum EffectTrigger {
    ON_COMBAT_START("戰鬥開始時", "戰鬥開始時", SETUP, EnumSet.of(CARD)),
    ON_USE("使用時", "使用時", PRE_ROLL, EnumSet.of(CARD, DICE)),
    ON_CLASH("拼點時", "拼點時", PRE_ROLL, EnumSet.of(CARD, DICE)),
    ON_UNOPPOSED("單方面時", "單方面攻擊時", PRE_ROLL, EnumSet.of(CARD, DICE)),
    ON_HIT("命中時", "命中後", POST_ROLL, EnumSet.of(CARD, DICE)),
    ON_KILL("擊殺時", "擊殺後", POST_ROLL, EnumSet.of(CARD, DICE)),
    ON_CLASH_WIN("拼點勝利時", "拼點勝利後", POST_ROLL, EnumSet.of(DICE)),
    ON_CLASH_LOSE("拼點落敗時", "拼點落敗後", POST_ROLL, EnumSet.of(DICE));

    private final String displayName;
    private final String afterPhrase;
    private final EffectPhase phase;
    private final Set<EffectScope> scopes;

    EffectTrigger(String displayName, String afterPhrase, EffectPhase phase, Set<EffectScope> scopes) {
        this.displayName = displayName;
        this.afterPhrase = afterPhrase;
        this.phase = phase;
        this.scopes = scopes;
    }

    public String displayName() { return displayName; }

    /** 戰鬥紀錄用的短語，例如「命中後」抽了 1 張牌。 */
    public String afterPhrase() { return afterPhrase; }

    public EffectPhase phase() { return phase; }

    public boolean allows(EffectScope scope) { return scopes.contains(scope); }

    public Set<EffectScope> scopes() { return scopes; }
}
