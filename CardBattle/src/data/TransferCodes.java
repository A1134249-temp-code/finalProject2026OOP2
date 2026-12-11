package data;

import java.util.Random;

/**
 * 固定繼承碼：建立存檔時產生、之後永不改變，格式「CB-XXXX-XXXX」（大寫英數，去除 0/O/1/I 等易混淆字元）。
 * 它同時是雲端存檔的 key；Server 端只保存它的雜湊（見 {@link #ownerId(String)}）作為排行榜身分。
 */
public final class TransferCodes {

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private TransferCodes() {
    }

    public static String generate(Random random) {
        StringBuilder sb = new StringBuilder("CB-");
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                sb.append('-');
            }
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    public static boolean isValid(String code) {
        return code != null && code.matches("CB-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}");
    }

    /** 使用者輸入的容錯處理：去空白、轉大寫。 */
    public static String normalize(String input) {
        return input == null ? "" : input.trim().toUpperCase();
    }

    /** 繼承碼的單向雜湊（取前 16 個十六進位字元）。排行榜以此辨識「同一位玩家」，不外流繼承碼本身。 */
    public static String ownerId(String code) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", h[i]));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
