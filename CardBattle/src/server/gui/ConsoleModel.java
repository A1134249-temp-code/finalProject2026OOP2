package server.gui;

import data.CardDef;
import data.GameData;
import data.GameVersion;
import data.LeaderboardEntry;
import data.PartyMember;
import data.DataFingerprint;
import server.CloudSaveStore;
import server.GameDataRepository;
import server.GameServer;
import server.ServerEvent;
import server.ServerStats;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理介面的模型層：把 GameServer 的公開 API 轉成表格的列與摘要文字。
 * 不依賴 Swing，所以 ServerAdminCheck 可以在無螢幕環境下測試；ServerConsole 只負責把這些資料放進元件。
 */
public final class ConsoleModel {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private ConsoleModel() {
    }

    public static String time(long epochMs) {
        return TIME.format(Instant.ofEpochMilli(epochMs));
    }

    // ------------------------------------------------------------------ 總覽
    /** 總覽頁的「名稱 / 值」列。server 為 null = 已停止。 */
    public static List<String[]> overview(GameServer server) {
        List<String[]> rows = new ArrayList<>();
        if (server == null || !server.isRunning()) {
            rows.add(new String[]{"狀態", "已停止"});
            return rows;
        }
        ServerStats st = server.stats();
        rows.add(new String[]{"狀態", "執行中"});
        rows.add(new String[]{"監聽位址", server.options().bindHost() + ":" + server.getPort()});
        rows.add(new String[]{"啟動時間", time(st.startedAt().toEpochMilli())});
        rows.add(new String[]{"連線數", "目前 " + st.currentConnections() + "／累計 " + st.totalConnections()});
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<ServerEvent.Kind, Long> e : st.snapshot().entrySet()) {
            if (e.getKey() == ServerEvent.Kind.LIFECYCLE) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("　");
            }
            sb.append(e.getKey().label()).append(' ').append(e.getValue());
        }
        rows.add(new String[]{"各類請求累計", sb.toString()});
        rows.add(new String[]{"榜單筆數", server.leaderboard().size() + "（全部關卡）"});
        rows.add(new String[]{"雲端存檔數", String.valueOf(server.cloudSaves().size())});
        // 指紋只是輔助：前 8 碼放最後，灰色小字（表格的儲存格是 JLabel，支援 HTML）
        String fp = DataFingerprint.shortOf(server.repository().current().version()).substring(0, 8);
        rows.add(new String[]{"資料版本", "<html>" + server.repository().currentLine().replace("&", "&amp;").replace("<", "&lt;")
                + "　<font color='#A9A9A9' size='-2'>" + fp + "</font></html>"});
        return rows;
    }

    // ------------------------------------------------------------------ 遊戲資料
    /** 檔名 / 指紋前 16 碼 / 大小（位元組）。 */
    public static List<String[]> dataFiles(GameDataRepository.Snapshot snap) {
        List<String[]> rows = new ArrayList<>();
        for (String f : DataFingerprint.FILES) {
            rows.add(new String[]{f, DataFingerprint.shortOf(snap.fileHashes().get(f)),
                    snap.fileTexts().get(f).getBytes(StandardCharsets.UTF_8).length + " B"});
        }
        return rows;
    }

    /** 卡牌 N 張（其中敵方專用 N 張）、我方角色 N 名（初始 N 名）、敵方角色 N 名、關卡 N 關。 */
    public static String dataSummary(GameData d) {
        long enemyOnly = d.cards().stream().filter(CardDef::enemyOnly).count();
        return "規則版本 " + GameVersion.RULES_VERSION + "；卡牌 " + d.cards().size() + " 張（其中敵方專用 " + enemyOnly + " 張）、"
                + "我方角色 " + d.playerCharacters().size() + " 名（初始 " + d.initialCharacterIds().size() + " 名）、"
                + "敵方角色 " + d.enemyCharacters().size() + " 名、關卡 " + d.levels().size() + " 關";
    }

    // ------------------------------------------------------------------ 排行榜
    /** 左側清單：資料中的關卡 ∪ 榜單上有紀錄的關卡。 */
    public static List<String> levelIds(GameServer server) {
        Set<String> ids = new LinkedHashSet<>();
        server.repository().current().data().levels().forEach(l -> ids.add(l.id()));
        ids.addAll(server.leaderboard().levels());
        return new ArrayList<>(ids);
    }

    public static final String[] BOARD_COLUMNS = {"名次", "玩家", "回合", "時間", "已驗證", "資料版本"};

    public static List<String[]> boardRows(List<LeaderboardEntry> entries) {
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            LeaderboardEntry e = entries.get(i);
            rows.add(new String[]{String.valueOf(i + 1), e.displayName(), String.valueOf(e.turns()), time(e.timestamp()),
                    e.verified() ? "是" : "未驗證", e.dataVersion().isEmpty() ? "—" : DataFingerprint.shortOf(e.dataVersion())});
        }
        return rows;
    }

    /** 選取紀錄後下方顯示的隊伍配置（角色與 12 張牌）。 */
    public static String partyText(LeaderboardEntry e, GameData d) {
        StringBuilder sb = new StringBuilder();
        sb.append(e.displayName()).append("　").append(e.levelId()).append("　").append(e.turns()).append(" 回合")
                .append(e.ownerId().isEmpty() ? "（範例紀錄）" : "").append('\n');
        for (PartyMember m : e.party()) {
            var c = d.character(m.characterId());
            sb.append(c == null ? m.characterId() : c.name() + "（" + m.characterId() + "）").append("：");
            List<String> names = new ArrayList<>();
            for (String id : m.deckCardIds()) {
                CardDef card = d.card(id);
                names.add(card == null ? id : card.name());
            }
            sb.append(String.join("、", names)).append('\n');
        }
        return sb.toString();
    }

    public static final String REMOVE_WARNING = "刪除後，該玩家需要重新通關此關，才能上傳依賴此關的成績。";

    // ------------------------------------------------------------------ 雲端存檔
    public static final String[] CLOUD_COLUMNS = {"繼承碼", "玩家名稱", "通關數", "最後備份時間"};

    public static List<String[]> cloudRows(List<CloudSaveStore.Summary> summaries, boolean showFullCode) {
        List<String[]> rows = new ArrayList<>();
        for (CloudSaveStore.Summary s : summaries) {
            rows.add(new String[]{showFullCode ? s.code() : s.maskedCode(), s.displayName(), String.valueOf(s.clearedCount()),
                    s.savedAt() == null ? "未知" : time(s.savedAt())});
        }
        return rows;
    }

    // ------------------------------------------------------------------ 資料編輯
    /** 驗證結果的文字：錯誤（帶完整路徑）、警告、差異摘要。 */
    public static String validationText(server.DataEditor.Validation v) {
        StringBuilder sb = new StringBuilder();
        sb.append(v.ok() ? "驗證通過，可以按「套用」。" : "驗證失敗，不能套用。").append('\n');
        if (!v.errors().isEmpty()) {
            sb.append("\n錯誤：\n");
            v.errors().forEach(e -> sb.append("- ").append(e).append('\n'));
        }
        if (!v.warnings().isEmpty()) {
            sb.append("\n警告：\n");
            v.warnings().forEach(w -> sb.append("- ").append(w).append('\n'));
        }
        if (!v.diff().isEmpty()) {
            sb.append("\n差異摘要：\n");
            v.diff().forEach(d -> sb.append("- ").append(d).append('\n'));
        }
        return sb.toString();
    }

    public static String applyText(server.DataEditor.ApplyResult r) {
        String head = (r.ok() ? "套用成功：" : "套用失敗（線上版本不變）：") + r.message();
        return r.validation() == null ? head : head + "\n\n" + validationText(r.validation());
    }

    /** 重新載入失敗的對話框文字：原因、磁碟上和線上版本不同的檔案、可以怎麼處理。 */
    public static String reloadFailureText(String error, List<server.DataEditor.DiskDiff> diffs, String onlineShort) {
        StringBuilder sb = new StringBuilder();
        sb.append("重新載入失敗，線上版本維持 ").append(onlineShort).append("（Client 不受影響）。\n原因：").append(error).append('\n');
        if (diffs.isEmpty()) {
            sb.append("\n磁碟上的三個檔案和線上版本相同。");
            return sb.toString();
        }
        sb.append("\n磁碟上和線上版本不同的檔案：\n");
        for (server.DataEditor.DiskDiff d : diffs) {
            sb.append("- ").append(d.file()).append("（").append(d.state()).append("）\n");
        }
        sb.append("\n可以：\n")
                .append("- 在編輯器開啟磁碟版本：把這些檔案的磁碟內容放進編輯區，修正後「驗證」「套用」（三個檔案一起處理）。\n")
                .append("- 以線上版本覆寫磁碟：放棄磁碟上的修改，讓磁碟回到線上版本（會再確認一次）。");
        return sb.toString();
    }

    /** 開啟磁碟版本之後，結果區的說明。 */
    public static String diskOpenedText(List<String> opened, String reloadError) {
        return "已在編輯器開啟磁碟版本：" + String.join("、", opened) + "。\n"
                + "重新載入失敗的原因：" + reloadError + "\n"
                + "修正後按「驗證」（三個檔案一起）再按「套用」；套用會以編輯區的內容取代磁碟上的檔案並上線。"
                + "如果在套用之前磁碟上的檔案又被改了，套用會被拒絕。";
    }

    /** 重新載入成功、但編輯區還有和新線上版本不同的修改時，結果區的提示。 */
    public static String rebaseText(server.EditSession.Rebase rb, String newLabel) {
        return "線上版本已換成 " + newLabel + "。" + String.join("、", rb.kept())
                + " 的修改是以舊版本為基礎，套用會被拒絕，請先複製保存後按「放棄修改」。"
                + (rb.updated().isEmpty() ? "" : "\n（" + String.join("、", rb.updated()) + " 已換成新的線上內容。）");
    }
}
