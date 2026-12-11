package data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 極簡 JSON 解析 / 輸出（只用 Java 標準庫，符合 RFC 8259 的標準語法，不支援註解與尾端逗號）。
 *
 * 解析結果的型別：
 *   物件 -> {@code LinkedHashMap<String,Object>}（保留欄位順序）　陣列 -> {@code ArrayList<Object>}
 *   字串 -> String　整數 -> Long　含小數 / 指數 -> Double　true/false -> Boolean　null -> null
 */
public final class Json {

    private Json() {
    }

    // ------------------------------------------------------------------
    // 解析
    // ------------------------------------------------------------------
    public static Object parse(String text) {
        Parser p = new Parser(text);
        p.skipWhitespace();
        Object value = p.readValue();
        p.skipWhitespace();
        if (!p.atEnd()) {
            throw p.error("JSON 結尾有多餘的內容");
        }
        return value;
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s.startsWith("﻿") ? s.substring(1) : s;     // 允許 UTF-8 BOM
        }

        boolean atEnd() {
            return pos >= s.length();
        }

        DataException error(String message) {
            int line = 1;
            int col = 1;
            for (int i = 0; i < Math.min(pos, s.length()); i++) {
                if (s.charAt(i) == '\n') {
                    line++;
                    col = 1;
                } else {
                    col++;
                }
            }
            return new DataException("JSON 語法錯誤（第 " + line + " 行第 " + col + " 欄）：" + message);
        }

        void skipWhitespace() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue() {
            if (atEnd()) {
                throw error("意外的結尾");
            }
            char c = s.charAt(pos);
            switch (c) {
                case '{':
                    return readObject();
                case '[':
                    return readArray();
                case '"':
                    return readString();
                case 't':
                    return readLiteral("true", Boolean.TRUE);
                case 'f':
                    return readLiteral("false", Boolean.FALSE);
                case 'n':
                    return readLiteral("null", null);
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return readNumber();
                    }
                    throw error("無法辨識的字元 '" + c + "'");
            }
        }

        Object readLiteral(String word, Object value) {
            if (!s.startsWith(word, pos)) {
                throw error("無法辨識的內容，是否想寫 " + word + "？");
            }
            pos += word.length();
            return value;
        }

        Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++;                                    // {
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw error("物件的欄位名稱必須是以雙引號包住的字串");
                }
                String key = readString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                if (map.containsKey(key)) {
                    throw error("欄位 \"" + key + "\" 重複出現");
                }
                map.put(key, readValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    return map;
                } else {
                    throw error("物件中預期 ',' 或 '}'");
                }
            }
        }

        List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++;                                    // [
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(readValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    return list;
                } else {
                    throw error("陣列中預期 ',' 或 ']'（是不是多寫了尾端逗號？）");
                }
            }
        }

        String readString() {
            pos++;                                    // 開頭的 "
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw error("字串沒有結尾的雙引號");
                }
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    pos--;
                    throw error("字串中不可直接換行或使用控制字元");
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw error("跳脫字元不完整");
                }
                char e = s.charAt(pos++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > s.length()) {
                            throw error("\\u 後面需要 4 位十六進位數字");
                        }
                        try {
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException ex) {
                            throw error("\\u 後面需要 4 位十六進位數字");
                        }
                        pos += 4;
                    }
                    default -> {
                        pos--;
                        throw error("不合法的跳脫序列 \\" + e);
                    }
                }
            }
        }

        Object readNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (atEnd() || !Character.isDigit(s.charAt(pos))) {
                throw error("負號後面需要數字");
            }
            if (s.charAt(pos) == '0' && pos + 1 < s.length() && Character.isDigit(s.charAt(pos + 1))) {
                throw error("數字不可以用 0 開頭");
            }
            while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                pos++;
            }
            boolean fractional = false;
            if (peek('.')) {
                fractional = true;
                pos++;
                if (atEnd() || !Character.isDigit(s.charAt(pos))) {
                    throw error("小數點後面需要數字");
                }
                while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            }
            if (peek('e') || peek('E')) {
                fractional = true;
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                if (atEnd() || !Character.isDigit(s.charAt(pos))) {
                    throw error("指數後面需要數字");
                }
                while (!atEnd() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            }
            String token = s.substring(start, pos);
            try {
                return fractional ? (Object) Double.valueOf(token) : (Object) Long.valueOf(token);
            } catch (NumberFormatException e) {
                throw error("數字超出範圍：" + token);
            }
        }

        boolean peek(char c) {
            return pos < s.length() && s.charAt(pos) == c;
        }

        void expect(char c) {
            if (!peek(c)) {
                throw error("預期 '" + c + "'");
            }
            pos++;
        }
    }

    // ------------------------------------------------------------------
    // 輸出
    // ------------------------------------------------------------------
    /** 轉成排版過的 JSON 文字（2 格縮排；純數字 / 字串的陣列排成一行，方便人類閱讀與 diff）。 */
    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        write(sb, value, 0);
        sb.append('\n');
        return sb.toString();
    }

    /** 不含空白與換行的精簡輸出（用於繼承碼，越短越好）。 */
    public static String writeCompact(Object value) {
        String pretty = write(value);
        // 以重新解析再輸出的方式壓縮，避免誤動字串內容
        StringBuilder sb = new StringBuilder();
        writeCompact(sb, parse(pretty));
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeCompact(StringBuilder sb, Object v) {
        if (v instanceof Map<?, ?> map) {
            sb.append('{');
            int i = 0;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
                if (i++ > 0) {
                    sb.append(',');
                }
                writeString(sb, e.getKey());
                sb.append(':');
                writeCompact(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                writeCompact(sb, list.get(i));
            }
            sb.append(']');
        } else {
            write(sb, v, 0);
        }
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder sb, Object v, int indent) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String str) {
            writeString(sb, str);
        } else if (v instanceof Boolean || v instanceof Integer || v instanceof Long) {
            sb.append(v);
        } else if (v instanceof Double d) {
            if (d.isNaN() || d.isInfinite()) {
                throw new DataException("JSON 不能表示 NaN / Infinity");
            }
            sb.append(d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf(d.longValue()) + ".0" : d.toString());
        } else if (v instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append("{\n");
            int i = 0;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
                pad(sb, indent + 1);
                writeString(sb, e.getKey());
                sb.append(": ");
                write(sb, e.getValue(), indent + 1);
                sb.append(++i < map.size() ? ",\n" : "\n");
            }
            pad(sb, indent);
            sb.append('}');
        } else if (v instanceof List<?> list) {
            if (list.isEmpty()) {
                sb.append("[]");
                return;
            }
            boolean simple = list.stream().allMatch(x -> !(x instanceof Map) && !(x instanceof List));
            if (simple) {
                sb.append('[');
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    write(sb, list.get(i), indent);
                }
                sb.append(']');
                return;
            }
            sb.append("[\n");
            for (int i = 0; i < list.size(); i++) {
                pad(sb, indent + 1);
                write(sb, list.get(i), indent + 1);
                sb.append(i + 1 < list.size() ? ",\n" : "\n");
            }
            pad(sb, indent);
            sb.append(']');
        } else {
            throw new DataException("不支援輸出的型別：" + v.getClass().getName());
        }
    }

    private static void pad(StringBuilder sb, int level) {
        sb.append("  ".repeat(level));
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);                  // 中文等字元直接輸出（檔案以 UTF-8 儲存）
                    }
                }
            }
        }
        sb.append('"');
    }
}
