package data;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 遊戲資料指紋：
 * <pre>
 * 檔案指紋 = SHA-256( UTF-8( Json.writeCompact( Json.parse(檔案內容) ) ) )      正規化 JSON
 * 整體指紋 = SHA-256( "cards.json=&lt;h&gt;\ncharacters.json=&lt;h&gt;\nlevels.json=&lt;h&gt;\n" )   檔名固定排序
 * </pre>
 * 先正規化再雜湊：CRLF / LF、縮排、空白都不影響指紋（Windows 的 git 常把換行轉成 CRLF）。
 * Json 使用 LinkedHashMap，序列化順序固定，指紋是穩定的。
 */
public final class DataFingerprint {

    /** 參與同步與指紋的 3 個核心檔案（固定順序；也是 Client / Server 的檔名白名單）。 */
    public static final List<String> FILES = List.of("cards.json", "characters.json", "levels.json");

    private DataFingerprint() {
    }

    /** 已解析的 JSON 的指紋。 */
    public static String ofParsed(Object root) {
        return sha256(Json.writeCompact(root));
    }

    /** 檔案全文的指紋（先解析再正規化）；不是合法 JSON 時丟 DataException。 */
    public static String ofText(String text) {
        return ofParsed(Json.parse(text));
    }

    /** 整體指紋：fileHashes 必須包含 FILES 的每一個檔案。 */
    public static String overall(Map<String, String> fileHashes) {
        StringBuilder sb = new StringBuilder();
        for (String f : FILES) {
            String h = fileHashes.get(f);
            if (h == null) {
                throw new IllegalArgumentException("缺少 " + f + " 的指紋");
            }
            sb.append(f).append('=').append(h).append('\n');
        }
        return sha256(sb.toString());
    }

    /** 依 FILES 順序排好的副本。 */
    public static Map<String, String> ordered(Map<String, String> fileHashes) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : FILES) {
            out.put(f, fileHashes.get(f));
        }
        return out;
    }

    public static String sha256(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支援 SHA-256", e);
        }
    }

    /** 顯示用：前 16 碼。 */
    public static String shortOf(String version) {
        return version == null ? "" : version.length() <= 16 ? version : version.substring(0, 16);
    }
}
