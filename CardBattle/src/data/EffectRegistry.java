package data;

import effect.DrawAction;
import effect.PowerAction;
import effect.RestoreCostAction;
import effect.StatusAction;
import entity.EffectAction;
import entity.EffectScope;
import entity.EffectSpec;
import entity.EffectTarget;
import entity.EffectText;
import entity.EffectTrigger;
import entity.StatusTiming;
import entity.StatusType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 動作 id（寫在 cards.json 的 "action"）與動作單例的對照表，以及舊格式 effectIds 的轉換表。
 * 新增動作：寫一個 EffectAction 類別後在這裡註冊一行；新增狀態：StatusType 加一個值後註冊一行 StatusAction。
 */
public final class EffectRegistry {

    /**
     * 共用套件不可有可變的靜態狀態（Client 與 Server 在同一個 JVM 時會互相影響），
     * 所以對照表在類別載入時一次建好、之後不可修改。新增動作請在這裡的清單加一行。
     */
    private static final Map<String, EffectAction> ACTIONS = build(
            new PowerAction(),
            new StatusAction("strength", StatusType.STRENGTH, StatusTiming.NEXT_TURN),
            new StatusAction("bleed", StatusType.BLEED, StatusTiming.NOW),
            new RestoreCostAction(),
            new DrawAction());

    private static Map<String, EffectAction> build(EffectAction... actions) {
        Map<String, EffectAction> m = new LinkedHashMap<>();
        for (EffectAction a : actions) {
            if (m.putIfAbsent(a.id(), a) != null) {
                throw new IllegalStateException("動作 id 重複：" + a.id());
            }
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    /** 舊格式 effectIds（掛在骰子上）的轉換結果：要放在哪個層級 + 新的效果定義。 */
    public record Legacy(EffectScope scope, EffectTrigger trigger, String actionId, int value) {
    }

    /** 舊 onUse 是「卡牌確定執行時，卡上每顆骰子各觸發一次」，不論骰子有沒有擲出 -> restore_cost 提升為卡牌層級 ON_USE。 */
    private static final Map<String, Legacy> LEGACY = mapOf(
            "draw_on_hit", new Legacy(EffectScope.DICE, EffectTrigger.ON_HIT, "draw", 1),
            "bleed_on_hit", new Legacy(EffectScope.DICE, EffectTrigger.ON_HIT, "bleed", 2),
            "strength_on_clash_win", new Legacy(EffectScope.DICE, EffectTrigger.ON_CLASH_WIN, "strength", 1),
            "restore_cost", new Legacy(EffectScope.CARD, EffectTrigger.ON_USE, "restore_cost", 1));

    private static Map<String, Legacy> mapOf(Object... kv) {
        Map<String, Legacy> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], (Legacy) kv[i + 1]);
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    private EffectRegistry() {
    }

    public static boolean exists(String id) {
        return ACTIONS.containsKey(id);
    }

    public static Set<String> ids() {
        return ACTIONS.keySet();
    }

    /** 取得共用單例；不存在時拋 DataException。 */
    public static EffectAction action(String id) {
        EffectAction a = ACTIONS.get(id);
        if (a == null) {
            throw new DataException("未知的動作 id：\"" + id + "\"（可用：" + ACTIONS.keySet() + "）");
        }
        return a;
    }

    public static Legacy legacy(String effectId) {
        return LEGACY.get(effectId);
    }

    public static Set<String> legacyIds() {
        return LEGACY.keySet();
    }

    /** 由資料定義建立 EffectSpec（action 取自共用單例）。 */
    public static EffectSpec toSpec(CardDef.EffectDef def) {
        return new EffectSpec(def.trigger(), action(def.actionId()), def.value(), def.target(), def.filter());
    }

    /** 給玩家看的說明，例如「命中時：下一顆骰子 骰點 +2」。與 Card.describeLines 共用 EffectText。 */
    public static String describe(CardDef.EffectDef def) {
        return EffectText.describe(def.trigger(), action(def.actionId()), def.target(), def.filter(), def.value());
    }

    /** 預設對象（載入時補值用）。 */
    static EffectTarget defaultTarget(String actionId) {
        return action(actionId).defaultTarget();
    }
}
