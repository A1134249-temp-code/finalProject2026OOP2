package net;

import data.GameData;
import data.PlayerSave;
import data.SaveCodec;

import java.io.IOException;
import java.util.Map;

/** 雲端存檔：備份最新存檔、以繼承碼還原。 */
public class CloudSaveClient {

    private final SocketClient client;

    public CloudSaveClient(SocketClient client) {
        this.client = client;
    }

    public void backup(PlayerSave save) throws IOException {
        Map<String, Object> req = Protocol.request(Protocol.OP_BACKUP);
        req.put("code", save.transferCode());
        req.put("save", SaveCodec.toJson(save));
        client.request(req);
    }

    /** 向 Server 取回這組繼承碼對應的最新存檔。 */
    public PlayerSave restore(String code, GameData data) throws IOException {
        Map<String, Object> req = Protocol.request(Protocol.OP_RESTORE);
        req.put("code", code);
        Map<String, Object> res = client.request(req);
        try {
            PlayerSave save = SaveCodec.fromJson(data, res.get("save"));
            if (!save.transferCode().equals(code)) {
                throw new IOException("Server 回傳的存檔與繼承碼不符");
            }
            return save;
        } catch (RuntimeException e) {
            throw new IOException("Server 回傳的存檔無法使用：" + e.getMessage(), e);
        }
    }
}
