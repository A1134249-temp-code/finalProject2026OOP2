package entity;

/** 效果的合法性規則（數值範圍由各動作的 validate 負責）。資料載入與建構子共用。 */
public final class EffectRules {

    private EffectRules() {
    }

    /** 合法回傳 null；否則回傳 {欄位, 原因}。 */
    public static String[] check(EffectScope scope, EffectSpec spec) {
        EffectTrigger t = spec.trigger();
        EffectTarget target = spec.target();
        String layer = scope == EffectScope.CARD ? "卡牌" : "骰子";
        if (!t.allows(scope)) {
            return new String[]{"trigger", "時機 " + t + "（" + t.displayName() + "）不能用在" + layer + "層級"};
        }
        String bad = spec.action().validate(spec.value());
        if (bad != null) {
            String reason = bad.startsWith("value ") ? bad.substring(6) : bad;       // 欄位名已在路徑裡，不重複
            return new String[]{"value", reason + "（動作 " + spec.action().id() + "，實際 " + spec.value() + "）"};
        }
        if (target.kind() != spec.action().targetKind()) {
            return new String[]{"target", "動作 " + spec.action().id() + " 只接受"
                    + (spec.action().targetKind() == TargetKind.DICE ? "骰子" : "角色") + "領域的對象，不能用 " + target};
        }
        if (!target.legalFor(scope, t)) {
            return new String[]{"target", "對象 " + target + "（" + target.displayName() + "）不能用在" + layer + "層級的 " + t};
        }
        if (spec.filter() != DiceFilter.ANY && target.kind() != TargetKind.DICE) {
            return new String[]{"filter", "filter 只能搭配骰子領域的對象（目前對象 " + target + "）"};
        }
        if (t == EffectTrigger.ON_COMBAT_START) {
            if (target == EffectTarget.OPPONENT) {
                return new String[]{"target", "ON_COMBAT_START 沒有對手，角色對象不可為 OPPONENT（動作 "
                        + spec.action().id() + " 的預設對象就是 OPPONENT 時，請改填 ALL_ENEMIES）"};
            }
            if (target.kind() == TargetKind.DICE && target != EffectTarget.CARD_DICE) {
                return new String[]{"target", "ON_COMBAT_START 的骰子對象只能是 CARD_DICE"};
            }
        }
        return null;
    }

    /** 給建構子用的第二道防線：不合法就拋 IllegalArgumentException。 */
    public static void require(EffectScope scope, Iterable<EffectSpec> specs) {
        for (EffectSpec spec : specs) {
            String[] err = check(scope, spec);
            if (err != null) {
                throw new IllegalArgumentException(err[0] + "：" + err[1]);
            }
        }
    }
}
