package data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * JSON 以外的檔案系統操作：刪除整個資料夾、把讀不出來的檔案另存備份。
 * Client（存檔、資料同步）與 Server（榜單、雲端存檔、資料版本）共用；JSON 檔案的讀寫在 {@link JsonFiles}。
 */
public final class FileUtil {

    private FileUtil() {
    }

    /** 讀不出來的檔案另存成「檔名.broken」（覆蓋舊的 .broken），回傳備份路徑；搬移失敗回傳 null，呼叫端照常運作。 */
    public static Path moveAside(Path file) {
        Path backup = file.resolveSibling(file.getFileName() + ".broken");
        try {
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            return backup;
        } catch (IOException e) {
            return null;
        }
    }

    /** 刪除整個資料夾（含子資料夾）；不存在就什麼都不做。 */
    public static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> s = Files.walk(dir)) {
            paths = s.sorted(Comparator.reverseOrder()).toList();      // 先刪最深的檔案，資料夾最後刪
        }
        for (Path p : paths) {
            Files.deleteIfExists(p);
        }
    }
}
