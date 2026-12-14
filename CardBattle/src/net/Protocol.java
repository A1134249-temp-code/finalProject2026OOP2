package net;

import data.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Client 與 Server 共用的通訊協定：一行 JSON 請求 → 一行 JSON 回應（UTF-8、以 '\n' 結尾，單行上限 1 MB）。
 *
 * <h2>指令</h2>
 * <pre>
 * op          請求                                                        成功回應
 * submit      {"op":"submit","pv":2,"code":"CB-..","entry":{..},"replay":{..}}  {"ok":true,"result":"ADDED","verified":true}
 * top         {"op":"top","levelId":"..","limit":10,"code":"CB-.."}          {"ok":true,"top":[..],"myRank":0,"mine":{..}}（每筆多 verified）
 * backup      {"op":"backup","code":"CB-..","save":{..}}                     {"ok":true}
 * restore     {"op":"restore","code":"CB-.."}                                {"ok":true,"save":{..}}
 * manifest    {"op":"manifest","pv":2}                                       {"ok":true,"pv":2,"rulesVersion":1,"version":"..",
 *                                                                              "files":[{"name":"cards.json","hash":"..","size":4155},..]}
 * fetch_file  {"op":"fetch_file","name":"cards.json"}                        {"ok":true,"name":"cards.json","hash":"..","content":"<全文>"}
 * </pre>
 * 失敗回應：{"ok":false,"error":"錯誤代碼","message":"給人看的說明"}
 * 每個回應（成功或失敗）都另外附上 "dataVersion"：伺服器目前的資料版本。Client 發現和自己知道的版本不同時，
 * 在背景觸發一次資料同步（線上的 Client 不必重開就能拿到新資料）。
 *
 * <h2>pv（protocol version）</h2>
 * 沒帶 pv 的請求視為 1。submit 在 pv &lt; 2 或缺少 replay 時回 replay_required（成績一律要經過重播驗證）。
 * replay 的格式見 data.ReplayCodec：{"v":1,"rules":1,"seed":..,"dataVersion":"<64 位十六進位>","turns":[[[我方骰,手牌編號,卡牌id,敵方骰],..],..]}。
 * manifest、fetch_file 不需要繼承碼，與 top 共用查詢限流器（每 IP 每分鐘 60 次）。
 *
 * <h2>錯誤碼（可重試 = 保留 PENDING，之後再送；見 {@link #RETRYABLE}）</h2>
 * <pre>
 * 錯誤碼                可重試  何時
 * bad_request           否      JSON 格式錯、欄位型別錯
 * bad_code              否      繼承碼格式不正確
 * code_mismatch         否      存檔內的繼承碼與請求不一致
 * not_found             否      找不到雲端存檔
 * invalid_level         否      不存在的關卡
 * invalid_score         否      格式檢查失敗（關卡、人數、牌組、回合數 1~200）
 * name_taken            否      名稱已被其他玩家使用
 * rate_limited          是      限流
 * replay_required       否      沒有重播或 pv &lt; 2
 * replay_invalid        否      重播格式錯、每回合超過 32 筆
 * replay_too_long       否      回合數超過 200
 * replay_illegal        否      手牌編號或卡牌 id 不符、指令不合法
 * replay_mismatch       否      重算結果不是我方勝、回合數不同、指令有剩
 * replay_timeout        否      重算超過 3 秒
 * data_version_unknown  否      dataVersion 不是現行或保留中的版本
 * progress_locked       否      前置關卡未通關，或用到還沒取得的角色 / 卡牌
 * client_outdated       否      重播的 rules 與伺服器的規則版本不同（請更新程式）
 * server_busy           是      同時驗證數已滿
 * forbidden_file        否      fetch_file 的名稱不在白名單
 * server_error          是      未預期的伺服器例外
 * </pre>
 */
public final class Protocol {

    public static final String OP_SUBMIT = "submit";
    public static final String OP_TOP = "top";
    public static final String OP_BACKUP = "backup";
    public static final String OP_RESTORE = "restore";
    public static final String OP_MANIFEST = "manifest";
    public static final String OP_FETCH_FILE = "fetch_file";

    /** 目前的通訊協定版本（2：submit 夾帶 replay，並提供 manifest / fetch_file）。 */
    public static final int PROTOCOL_VERSION = 2;

    /** 可重試的錯誤碼：Client 收到時保留 PENDING，之後再補傳（這些情況伺服器連得上，只是暫時不收，不能當成已同步或被拒絕）。 */
    public static final Set<String> RETRYABLE = Set.of("rate_limited", "server_busy", "server_error");

    /** 單行上限（位元組），避免有人送無限長的資料把 Server 記憶體吃光。 */
    public static final int MAX_LINE_BYTES = 1 << 20;

    private Protocol() {
    }

    /** 讀一行；連線已結束回傳 null；超過上限丟 IOException。逐 byte 讀取，呼叫端要傳入有緩衝的串流。 */
    public static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(256);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                return buf.toString(StandardCharsets.UTF_8);
            }
            if (buf.size() >= MAX_LINE_BYTES) {
                throw new IOException("單行資料超過上限 " + MAX_LINE_BYTES + " 位元組");
            }
            buf.write(b);
        }
        return buf.size() == 0 ? null : buf.toString(StandardCharsets.UTF_8);
    }

    public static void writeLine(OutputStream out, Object json) throws IOException {
        out.write((Json.writeCompact(json) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    public static Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    public static Map<String, Object> error(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", code);
        m.put("message", message);
        return m;
    }

    public static Map<String, Object> request(String op) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", op);
        return m;
    }
}
