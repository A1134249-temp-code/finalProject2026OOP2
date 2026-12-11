package data;

import battle.Replay;
import battle.ReplayStep;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * battle.Replay ↔ JSON。每筆配置用陣列 [我方骰, 手牌編號(1 起算), 卡牌 id, 敵方骰] 縮小體積：
 * <pre>
 * {"v":1,"rules":1,"seed":1234567890123,"dataVersion":"9f2c…","turns":[[["勇者.P1",2,"charge_slash","木偶A.E1"]],[]]}
 * </pre>
 * 格式不對一律丟 DataException（Server 轉成 replay_invalid）。上限（回合數、每回合筆數）由 Server 的驗證器檢查，
 * 這裡只保證「解析得出來」；單行 1 MB 的上限已經限制了最大的大小。
 */
public final class ReplayCodec {

    private ReplayCodec() {
    }

    public static Map<String, Object> toJson(Replay r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", (long) r.v());
        m.put("rules", (long) r.rules());
        m.put("seed", r.seed());
        m.put("dataVersion", r.dataVersion());
        List<Object> turns = new ArrayList<>();
        for (List<ReplayStep> turn : r.turns()) {
            List<Object> steps = new ArrayList<>();
            for (ReplayStep s : turn) {
                steps.add(new ArrayList<Object>(List.of(s.die(), (long) s.handIndex(), s.cardId(), s.target())));
            }
            turns.add(steps);
        }
        m.put("turns", turns);
        return m;
    }

    /** path 只用於錯誤訊息。 */
    public static Replay fromJson(Object json, String path) {
        if (!(json instanceof Map<?, ?> m)) {
            throw new DataException(path + " 必須是 JSON 物件");
        }
        int v = (int) integer(m.get("v"), path + ".v");
        int rules = (int) integer(m.get("rules"), path + ".rules");
        long seed = integer(m.get("seed"), path + ".seed");
        Object dv = m.get("dataVersion");
        if (!(dv instanceof String dataVersion)) {
            throw new DataException(path + ".dataVersion 必須是字串");
        }
        if (!(m.get("turns") instanceof List<?> rawTurns)) {
            throw new DataException(path + ".turns 必須是陣列");
        }
        List<List<ReplayStep>> turns = new ArrayList<>();
        for (int i = 0; i < rawTurns.size(); i++) {
            String tp = path + ".turns[" + i + "]";
            if (!(rawTurns.get(i) instanceof List<?> rawSteps)) {
                throw new DataException(tp + " 必須是陣列");
            }
            List<ReplayStep> steps = new ArrayList<>();
            for (int j = 0; j < rawSteps.size(); j++) {
                String sp = tp + "[" + j + "]";
                if (!(rawSteps.get(j) instanceof List<?> a) || a.size() != 4) {
                    throw new DataException(sp + " 必須是 [我方骰, 手牌編號, 卡牌 id, 敵方骰]");
                }
                long hand = integer(a.get(1), sp + "[1]");
                if (hand < 1 || hand > 999) {
                    throw new DataException(sp + "[1] 手牌編號必須是 1 以上的整數");
                }
                steps.add(new ReplayStep(text(a.get(0), sp + "[0]"), (int) hand, text(a.get(2), sp + "[2]"),
                        text(a.get(3), sp + "[3]")));
            }
            turns.add(steps);
        }
        return new Replay(v, rules, seed, dataVersion, turns);
    }

    private static long integer(Object o, String path) {
        if (o instanceof Long l) {
            return l;
        }
        throw new DataException(path + " 必須是整數");
    }

    private static String text(Object o, String path) {
        if (o instanceof String s && !s.isBlank() && s.length() <= 64) {
            return s;
        }
        throw new DataException(path + " 必須是 1~64 字的字串");
    }
}
