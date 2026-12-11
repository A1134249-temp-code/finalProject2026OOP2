package data;

import java.util.ArrayList;
import java.util.List;

/** PlayerSave ↔ JSON 物件（Socket 傳輸與雲端存檔共用）。解析時走與本機存檔相同的檢查與正規化。 */
public final class SaveCodec {

    private SaveCodec() {
    }

    public static Object toJson(PlayerSave save) {
        return DataLoader.toMap(save);
    }

    /** 必須帶有合法的繼承碼；不合法的部分以預設值取代並記入 warnings，結構性錯誤丟 DataException。 */
    public static PlayerSave fromJson(GameData data, Object json, List<String> warnings) {
        Fields root = new Fields(json, "雲端存檔");
        if (!root.has("playerName") || !root.has("playerTag")) {
            throw new DataException("雲端存檔缺少玩家識別資料");
        }
        if (!TransferCodes.isValid(root.str("transferCode", ""))) {
            throw new DataException("雲端存檔缺少合法的繼承碼");
        }
        return DataLoader.normalize(data, root, warnings);
    }

    public static PlayerSave fromJson(GameData data, Object json) {
        return fromJson(data, json, new ArrayList<>());
    }
}
