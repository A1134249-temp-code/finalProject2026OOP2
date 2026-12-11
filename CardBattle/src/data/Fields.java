package data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * JSON 物件的「有型別、有路徑」讀取器：欄位缺漏 / 型別錯誤時，錯誤訊息會帶上
 * 檔案與欄位路徑（例如 cards.json: cards[3].dice[0].min），讓人一眼就知道改哪裡。
 */
final class Fields {

    private final Map<?, ?> map;
    private final String path;

    Fields(Object raw, String path) {
        if (!(raw instanceof Map<?, ?> m)) {
            throw new DataException(path + " 必須是 JSON 物件 { ... }");
        }
        this.map = m;
        this.path = path;
    }

    String path() {
        return path;
    }

    boolean has(String key) {
        return map.containsKey(key) && map.get(key) != null;
    }

    private Object require(String key) {
        if (!has(key)) {
            throw new DataException(path + " 缺少必要欄位 \"" + key + "\"");
        }
        return map.get(key);
    }

    String str(String key) {
        Object v = require(key);
        if (!(v instanceof String s)) {
            throw new DataException(path + "." + key + " 必須是字串");
        }
        return s;
    }

    String str(String key, String fallback) {
        return has(key) ? str(key) : fallback;
    }

    boolean bool(String key, boolean fallback) {
        if (!has(key)) {
            return fallback;
        }
        if (!(map.get(key) instanceof Boolean b)) {
            throw new DataException(path + "." + key + " 必須是 true / false");
        }
        return b;
    }

    int integer(String key) {
        Object v = require(key);
        if (!(v instanceof Long l) || l > Integer.MAX_VALUE || l < Integer.MIN_VALUE) {
            throw new DataException(path + "." + key + " 必須是整數");
        }
        return l.intValue();
    }

    int integer(String key, int fallback) {
        return has(key) ? integer(key) : fallback;
    }

    double number(String key, double fallback) {
        if (!has(key)) {
            return fallback;
        }
        Object v = map.get(key);
        if (v instanceof Long l) {
            return l;
        }
        if (v instanceof Double d) {
            return d;
        }
        throw new DataException(path + "." + key + " 必須是數字");
    }

    List<Object> list(String key) {
        Object v = require(key);
        if (!(v instanceof List<?> l)) {
            throw new DataException(path + "." + key + " 必須是陣列 [ ... ]");
        }
        return new ArrayList<>(l);
    }

    List<Object> list(String key, List<Object> fallback) {
        return has(key) ? list(key) : fallback;
    }

    List<String> strings(String key) {
        return strings(key, null);
    }

    List<String> strings(String key, List<String> fallback) {
        if (!has(key)) {
            if (fallback == null) {
                require(key);
            }
            return fallback;
        }
        List<String> out = new ArrayList<>();
        List<Object> raw = list(key);
        for (int i = 0; i < raw.size(); i++) {
            if (!(raw.get(i) instanceof String s)) {
                throw new DataException(path + "." + key + "[" + i + "] 必須是字串");
            }
            out.add(s);
        }
        return out;
    }

    List<Fields> objects(String key) {
        List<Object> raw = list(key);
        List<Fields> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            out.add(new Fields(raw.get(i), path + "." + key + "[" + i + "]"));
        }
        return out;
    }

    Fields object(String key) {
        return new Fields(require(key), path + "." + key);
    }

    Object raw(String key) {
        return require(key);
    }
}
