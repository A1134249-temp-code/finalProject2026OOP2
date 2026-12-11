package data;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** JSON 檔案的原子寫入（先寫暫存檔再取代，避免寫到一半當機把檔案弄壞）與讀取。Client 與 Server 的儲存共用。 */
public final class JsonFiles {

    private JsonFiles() {
    }

    public static void write(Path file, Object json) {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(temp, Json.write(json), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new DataException("寫入檔案失敗：" + file.toAbsolutePath() + "（" + e.getMessage() + "）", e);
        }
    }

    /** 讀取並解析；檔案不存在回傳 null；內容壞掉丟 DataException。 */
    public static Object read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Json.parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new DataException("無法讀取檔案：" + file.toAbsolutePath() + "（" + e.getMessage() + "）", e);
        }
    }
}
