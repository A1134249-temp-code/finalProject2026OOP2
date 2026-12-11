package check;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 程式碼邊界檢查（掃描 src/ 的原始碼，去掉註解與字串後比對 import 與呼叫）。
 *  1. 只有 gui、app（Client 端程式）可以呼叫 DataLoader.defaultClientDataDir()。
 *  2. gui、net、battle、entity、effect、strategy、data、app 不可依賴 server.*。
 *  3. server.* 只能借用 gui.view.Theme、gui.scene.WireButton。
 *  4. server（不含 server.gui）不可使用 javax.swing、java.awt，也不可依賴 server.gui（無頭模式不載入 Swing）。
 *  5. data、battle、entity、effect、strategy、net、server 的 static 欄位必須是 final 且為不可變物件。
 *  6. 程式碼中不可有秘密（金鑰、密碼、私鑰）。
 *  7. server 不讀 Client 的 resources/（沒有指向 resources 的路徑字串）。
 * 每條規則先用幾段「故意違規」的程式碼自我測試，確認檢查真的抓得到，再掃描真正的原始碼。
 * 執行: java -cp out check.DependencyCheck
 */
public class DependencyCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    /** 一個原始碼檔案：套件名稱（例如 server.gui）、相對路徑、原文、去掉註解後的程式碼、再去掉字串內容後的程式碼。 */
    record Source(String pkg, String path, String raw, String code, String bare) {
        static Source of(String path, String raw) {
            String code = stripComments(raw);
            String bare = stripStrings(code);
            Matcher m = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE).matcher(bare);
            return new Source(m.find() ? m.group(1) : "", path, raw, code, bare);
        }

        boolean inPackage(String root) {
            return pkg.equals(root) || pkg.startsWith(root + ".");
        }
    }

    private static final List<String> CLIENT_PACKAGES =
            List.of("gui", "net", "battle", "entity", "effect", "strategy", "data", "app");
    private static final List<String> SHARED_PACKAGES =
            List.of("data", "battle", "entity", "effect", "strategy", "net", "server");
    private static final Set<String> SERVER_ALLOWED_GUI = Set.of("gui.view.Theme", "gui.scene.WireButton",
            "gui.view.ManualViewer", "gui.view.MarkdownLite");

    /** 三份手冊：Client 與 Server 各自的資料夾。 */
    static final List<Path> MANUALS = List.of(Path.of("resources", "manual", "client.md"),
            Path.of("server_data", "manual", "server.md"), Path.of("server_data", "manual", "data_format.md"));

    public static void main(String[] args) throws IOException {
        checker = new Checker("DependencyCheck", args);
        checker.section("== 自我測試：故意違規的程式碼要被抓到 ==");
        selfTest();

        List<Source> sources = load(Path.of("src"));
        checker.section("== 掃描 src/（" + sources.size() + " 個檔案）==");
        check(sources.size() > 50, "讀到專案原始碼");
        report("只有 gui / app 呼叫 defaultClientDataDir()", ruleClientDataDir(sources));
        report("Client 端套件不依賴 server.*", ruleClientNoServer(sources));
        report("server 只借用 gui.view.Theme、gui.scene.WireButton、gui.view.ManualViewer、gui.view.MarkdownLite",
                ruleServerGuiWhitelist(sources));
        report("server（不含 server.gui）不使用 Swing / AWT、不依賴 server.gui", ruleHeadless(sources));
        report("共用套件的 static 欄位都是 final 且不可變", ruleStaticState(sources));
        report("程式碼中沒有秘密", ruleNoSecrets(sources));
        report("server 不讀 Client 的 resources/", ruleServerNoResources(sources));
        report("註解沒有開發階段或規格章節編號", ruleNoHistoryInComments(sources));
        report("README 沒有開發階段或規格章節編號", ruleNoHistoryInDocs(DOCS));
        report("三份手冊只用 Big5 字集內的字元（Windows 預設字型不會出現缺字方框）", ruleBig5Only(MANUALS));

        System.exit(checker.finish());
    }

    private static void report(String rule, List<String> violations) {
        for (String v : violations) {
            checker.info("        違規：" + v);
        }
        check(violations.isEmpty(), rule + (violations.isEmpty() ? "" : "（" + violations.size() + " 處）"));
    }

    // ---------------------------------------------------------------- 規則

    static List<String> ruleClientDataDir(List<Source> sources) {
        List<String> out = new ArrayList<>();
        for (Source s : sources) {
            if (s.inPackage("gui") || s.inPackage("app") || s.inPackage("check")) {
                continue;
            }
            Matcher m = Pattern.compile("\\bdefaultClientDataDir\\s*\\(").matcher(s.bare());
            while (m.find()) {
                // DataLoader 自己的方法宣告不算呼叫
                if (s.path().endsWith("data/DataLoader.java") && isDeclaration(s.bare(), m.start())) {
                    continue;
                }
                out.add(s.path() + ":" + lineOf(s.bare(), m.start()));
            }
            if (s.bare().contains("defaultDataDir(")) {
                out.add(s.path() + "：仍使用舊名稱 defaultDataDir()");
            }
        }
        return out;
    }

    static List<String> ruleClientNoServer(List<Source> sources) {
        List<String> out = new ArrayList<>();
        Pattern ref = Pattern.compile("(?<![\\w.])server\\.[a-z]*\\.?[A-Z]\\w*");
        for (Source s : sources) {
            if (CLIENT_PACKAGES.stream().noneMatch(s::inPackage)) {
                continue;
            }
            Matcher m = ref.matcher(s.bare());
            while (m.find()) {
                out.add(s.path() + ":" + lineOf(s.bare(), m.start()) + " 參照 " + m.group());
            }
            for (String imp : imports(s)) {
                if (imp.startsWith("server.") && !ref.matcher(imp).lookingAt()) {
                    out.add(s.path() + " import " + imp);
                }
            }
        }
        return out;
    }

    static List<String> ruleServerGuiWhitelist(List<Source> sources) {
        List<String> out = new ArrayList<>();
        Pattern ref = Pattern.compile("(?<![\\w.])gui(\\.[a-z]\\w*)*\\.([A-Z]\\w*|\\*)");
        for (Source s : sources) {
            if (!s.inPackage("server")) {
                continue;
            }
            Matcher m = ref.matcher(s.bare());
            while (m.find()) {
                if (!SERVER_ALLOWED_GUI.contains(m.group())) {
                    out.add(s.path() + ":" + lineOf(s.bare(), m.start()) + " 使用 " + m.group());
                }
            }
        }
        return out;
    }

    static List<String> ruleHeadless(List<Source> sources) {
        List<String> out = new ArrayList<>();
        Pattern ref = Pattern.compile("(?<![\\w.])(javax\\.swing|java\\.awt|server\\.gui)\\b");
        for (Source s : sources) {
            if (!s.inPackage("server") || s.inPackage("server.gui")) {
                continue;
            }
            Matcher m = ref.matcher(s.bare());
            while (m.find()) {
                out.add(s.path() + ":" + lineOf(s.bare(), m.start()) + " 使用 " + m.group());
            }
            // 同套件不用 import：直接寫 ServerConsole 也算依賴 server.gui
            if (Pattern.compile("\\bServerConsole\\b").matcher(s.bare()).find()
                    && !s.bare().contains("Class.forName")) {
                out.add(s.path() + " 直接參照 ServerConsole（請用反射或另一個進入點，避免無頭模式載入 Swing）");
            }
        }
        return out;
    }

    /** static 欄位宣告：修飾詞、型別、名稱、初始值（不含分號）。 */
    private static final Pattern STATIC_FIELD = Pattern.compile(
            "((?:(?:public|protected|private|final|transient|volatile)\\s+)*static\\s+"
                    + "(?:(?:final|transient|volatile)\\s+)*)"
                    + "([\\w.]+(?:\\s*<[^;=(){}]*>)?(?:\\s*\\[\\s*\\])*)\\s+(\\w+)\\s*(=\\s*([^;]*))?;");

    private static final Set<String> SAFE_TYPES = Set.of(
            "boolean", "byte", "short", "int", "long", "float", "double", "char",
            "Boolean", "Byte", "Short", "Integer", "Long", "Float", "Double", "Character", "String",
            "Pattern", "Duration", "Instant", "Path", "Charset", "BigInteger", "BigDecimal", "DateTimeFormatter");

    private static final Pattern MUTABLE_TYPE = Pattern.compile(
            "^(java\\.util\\.)?(ArrayList|LinkedList|ArrayDeque|HashMap|LinkedHashMap|TreeMap|IdentityHashMap|WeakHashMap"
                    + "|EnumMap|HashSet|LinkedHashSet|TreeSet|EnumSet|Vector|Stack|Hashtable|Properties|BitSet|Random"
                    + "|StringBuilder|StringBuffer|Date|Calendar|SimpleDateFormat|Atomic\\w+|Concurrent\\w+"
                    + "|CopyOnWrite\\w+|\\w*Queue|Thread|ExecutorService|ScheduledExecutorService|Semaphore)\\b");

    private static final Pattern COLLECTION_TYPE = Pattern.compile(
            "^(java\\.util\\.)?(List|Set|Map|Collection|Deque|SortedMap|SortedSet|NavigableMap|NavigableSet|Iterable)\\b");

    /** 不可變集合的寫法。 */
    private static final Pattern IMMUTABLE_INIT = Pattern.compile(
            "^(java\\.util\\.)?((List|Set|Map)\\.(of|copyOf|ofEntries)\\s*\\("
                    + "|Collections\\.(unmodifiable\\w+|empty\\w+|singleton\\w*)\\s*\\("
                    + "|Stream\\.of\\(.*\\)\\s*\\.toList\\(\\)\\s*$)", Pattern.DOTALL);

    static List<String> ruleStaticState(List<Source> sources) {
        List<String> out = new ArrayList<>();
        for (Source s : sources) {
            if (SHARED_PACKAGES.stream().noneMatch(s::inPackage) || s.inPackage("server.gui")) {
                continue;
            }
            Matcher m = STATIC_FIELD.matcher(s.bare());
            while (m.find()) {
                String where = s.path() + ":" + lineOf(s.bare(), m.start()) + " " + m.group(3);
                String problem = staticFieldProblem(s, m.group(1), m.group(2).replaceAll("\\s+", ""),
                        m.group(5) == null ? null : m.group(5).trim());
                if (problem != null) {
                    out.add(where + "：" + problem);
                }
            }
        }
        return out;
    }

    /** 回傳問題說明；沒問題回傳 null。 */
    static String staticFieldProblem(Source s, String modifiers, String type, String init) {
        if (!Pattern.compile("\\bfinal\\b").matcher(modifiers).find()) {
            return "static 欄位不是 final";
        }
        if (type.endsWith("]")) {
            return "陣列內容可以被修改（請改用 List.of(...)）";
        }
        String raw = type.replaceAll("<.*", "");
        if (MUTABLE_TYPE.matcher(raw).find()) {
            return "型別 " + raw + " 是可變物件";
        }
        if (init != null && Pattern.compile("^new\\s+" + MUTABLE_TYPE.pattern().substring(1)).matcher(init).find()) {
            return "初始值是可變物件：" + abbreviate(init);
        }
        if (COLLECTION_TYPE.matcher(raw).find()) {
            if (init == null) {
                return "集合欄位沒有初始值，無法確認是否不可變";
            }
            if (IMMUTABLE_INIT.matcher(init).find()) {
                return null;
            }
            Matcher call = Pattern.compile("^(\\w+)\\s*\\(").matcher(init);
            if (call.find() && builderReturnsImmutable(s, call.group(1))) {
                return null;
            }
            return "集合沒有包成不可變：" + abbreviate(init);
        }
        return null;
    }

    /** 同一個檔案裡的私有建構方法，回傳值是不是包成不可變的集合。 */
    static boolean builderReturnsImmutable(Source s, String method) {
        Matcher decl = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\([^)]*\\)\\s*\\{").matcher(s.bare());
        while (decl.find()) {
            if (!isDeclaration(s.bare(), decl.start())) {
                continue;
            }
            String body = blockFrom(s.bare(), decl.end() - 1);
            Matcher ret = Pattern.compile("\\breturn\\s+([^;]*);").matcher(body);
            boolean any = false;
            while (ret.find()) {
                any = true;
                if (!IMMUTABLE_INIT.matcher(ret.group(1).trim()).find()) {
                    return false;
                }
            }
            return any;
        }
        return false;
    }

    private static final List<Pattern> SECRET_PATTERNS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("(?i)\\b\\w*(secret|password|passwd|api_?key|private_?key|hmac_?key|access_?token)\\w*\\s*=\\s*\"[^\"]{6,}\""),
            Pattern.compile("(?i)\\bnew\\s+SecretKeySpec\\s*\\(\\s*\"")
    );

    static List<String> ruleNoSecrets(List<Source> sources) {
        List<String> out = new ArrayList<>();
        for (Source s : sources) {
            for (Pattern p : SECRET_PATTERNS) {
                Matcher m = p.matcher(s.code());
                while (m.find()) {
                    out.add(s.path() + ":" + lineOf(s.code(), m.start()) + " " + abbreviate(m.group()));
                }
            }
        }
        return out;
    }

    static List<String> ruleServerNoResources(List<Source> sources) {
        List<String> out = new ArrayList<>();
        Pattern p = Pattern.compile("\"[^\"\\n]*\\bresources\\b[^\"\\n]*\"");
        for (Source s : sources) {
            if (!s.inPackage("server")) {
                continue;
            }
            Matcher m = p.matcher(s.code());
            while (m.find()) {
                // 錯誤訊息裡提到 resources（例如「不會改讀 Client 的 resources/」）不算讀取
                String lit = m.group();
                if (lit.contains("不會") || lit.contains("不再")) {
                    continue;
                }
                out.add(s.path() + ":" + lineOf(s.code(), m.start()) + " " + abbreviate(lit));
            }
        }
        return out;
    }

    /**
     * 註解只說明程式「現在」的邏輯：不可出現開發階段名稱（第 N 階段，N 為中文數字）、stage 加數字、
     * 規格章節符號加數字。這些資訊屬於 CHANGELOG，寫在註解裡很快就會過時。只看註解，字串內容不受限制。
     */
    static final List<Pattern> HISTORY_PATTERNS = List.of(
            Pattern.compile("第[一二三四五六七八九十]+階段"),
            Pattern.compile("(?i)stage\\s*\\d+"),
            Pattern.compile("\u00a7\\s*\\d"),
            Pattern.compile("規格\\s*\u00a7"));

    /** 只描述目前狀態的文件（CHANGELOG.md 本來就是變更紀錄，不在其中）。 */
    static final List<Path> DOCS = List.of(Path.of("README.md"), Path.of("resources", "README.md"));

    static List<String> ruleNoHistoryInDocs(List<Path> docs) throws IOException {
        List<String> out = new ArrayList<>();
        for (Path doc : docs) {
            if (!Files.exists(doc)) {
                out.add(doc + " 不存在");
                continue;
            }
            List<String> lines = Files.readAllLines(doc, java.nio.charset.StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                for (Pattern p : HISTORY_PATTERNS) {
                    Matcher m = p.matcher(lines.get(i));
                    if (m.find()) {
                        out.add(doc + ":" + (i + 1) + " 「" + m.group() + "」");
                        break;
                    }
                }
            }
        }
        return out;
    }

    static List<String> ruleBig5Only(List<Path> files) throws IOException {
        List<String> out = new ArrayList<>();
        java.nio.charset.CharsetEncoder big5 = java.nio.charset.Charset.forName("Big5").newEncoder();
        for (Path f : files) {
            if (!Files.exists(f)) {
                out.add(f + " 不存在");
                continue;
            }
            out.addAll(nonBig5(f.toString(), Files.readAllLines(f, StandardCharsets.UTF_8), big5));
        }
        return out;
    }

    /** 每一行中 Big5 編不出來的字元：「檔名:行號 字元 U+XXXX」。 */
    static List<String> nonBig5(String name, List<String> lines, java.nio.charset.CharsetEncoder big5) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            for (int k = 0; k < line.length(); ) {
                int cp = line.codePointAt(k);
                String ch = new String(Character.toChars(cp));
                if (cp > 127 && !big5.canEncode(ch)) {
                    out.add(name + ":" + (i + 1) + " 「" + ch + "」U+" + String.format("%04X", cp));
                }
                k += Character.charCount(cp);
            }
        }
        return out;
    }

    static List<String> ruleNoHistoryInComments(List<Source> sources) {
        List<String> out = new ArrayList<>();
        for (Source s : sources) {
            for (String[] c : comments(s.raw())) {
                for (Pattern p : HISTORY_PATTERNS) {
                    Matcher m = p.matcher(c[1]);
                    if (m.find()) {
                        out.add(s.path() + ":" + c[0] + " 「" + m.group() + "」");
                        break;
                    }
                }
            }
        }
        return out;
    }

    /** 每一行註解：{行號, 註解內容}（區塊註解逐行列出；字串與字元常值裡的 // 不算）。 */
    static List<String[]> comments(String src) {
        List<String[]> out = new ArrayList<>();
        int i = 0;
        int line = 1;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\n') {
                line++;
                i++;
            } else if (src.startsWith("\"\"\"", i)) {
                int end = src.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                line += countLines(src, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && src.charAt(j) != c && src.charAt(j) != '\n') {
                    j += src.charAt(j) == '\\' ? 2 : 1;
                }
                i = Math.min(n, j + 1);
            } else if (src.startsWith("//", i)) {
                int end = src.indexOf('\n', i);
                end = end < 0 ? n : end;
                out.add(new String[]{String.valueOf(line), src.substring(i, end)});
                i = end;
            } else if (src.startsWith("/*", i)) {
                int end = src.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                String[] parts = src.substring(i, end).split("\n", -1);
                for (int k = 0; k < parts.length; k++) {
                    out.add(new String[]{String.valueOf(line + k), parts[k]});
                }
                line += parts.length - 1;
                i = end;
            } else {
                i++;
            }
        }
        return out;
    }

    private static int countLines(String s, int from, int to) {
        int c = 0;
        for (int k = from; k < to; k++) {
            if (s.charAt(k) == '\n') {
                c++;
            }
        }
        return c;
    }

    // ---------------------------------------------------------------- 自我測試

    static void selfTest() {
        Source badData = Source.of("data/Bad.java", """
                package data;
                import server.GameServer;
                import java.util.*;
                public class Bad {
                    static int counter = 0;
                    public static final double[] CHOICES = {0.5, 1.0};
                    private static final Map<String, Integer> CACHE = new HashMap<>();
                    private static final List<String> NAMES = List.of("a", "b");
                    private static final Map<String, Integer> BUILT = build();
                    private static final Set<String> LEAK = leak();
                    // static int commented = 0;
                    private static final String TEXT = "static int fake = 1;";
                    static Map<String, Integer> build() { Map<String, Integer> m = new HashMap<>(); return Collections.unmodifiableMap(m); }
                    static Set<String> leak() { return new HashSet<>(); }
                    void f() { Path p = DataLoader.defaultClientDataDir(); }
                    private static final String API_KEY = "@KEY@";
                }
                """.replace("@KEY@", "abcdef" + "123456"));  // 拆開寫，避免這個檔案本身被當成寫死金鑰
        Source badServer = Source.of("server/BadServer.java", """
                package server;
                import gui.view.Theme;
                import gui.scene.WireButton;
                import gui.scene.AppController;
                import javax.swing.JFrame;
                public class BadServer {
                    String dir = "resources/data";
                    Object c = new ServerConsole();
                }
                """);
        Source okConsole = Source.of("server/gui/Console.java", """
                package server.gui;
                import javax.swing.JFrame;
                import gui.view.Theme;
                public class Console { }
                """);
        List<Source> all = List.of(badData, badServer, okConsole);

        List<String> st = ruleStaticState(all);
        check(st.stream().anyMatch(v -> v.contains("counter") && v.contains("final")), "抓到非 final 的 static 欄位");
        check(st.stream().anyMatch(v -> v.contains("CHOICES") && v.contains("陣列")), "抓到 static final 陣列");
        check(st.stream().anyMatch(v -> v.contains("CACHE")), "抓到 static final new HashMap");
        check(st.stream().anyMatch(v -> v.contains("LEAK")), "抓到建構方法回傳可變集合");
        check(st.stream().noneMatch(v -> v.contains("NAMES") || v.contains("BUILT") || v.contains("TEXT")
                        || v.contains("commented") || v.contains("fake")),
                "List.of、回傳 unmodifiable 的建構方法、註解與字串內容不會誤判");
        check(st.size() == 4, "靜態狀態違規剛好 4 處（實際 " + st.size() + "）");

        check(ruleClientNoServer(all).size() == 1, "抓到 data 套件 import server.*");
        check(ruleClientDataDir(all).size() == 1, "抓到 data 套件呼叫 defaultClientDataDir()");
        List<String> wl = ruleServerGuiWhitelist(all);
        check(wl.size() == 1 && wl.get(0).contains("AppController"), "server 借用 AppController 被抓到，Theme / WireButton 放行");
        List<String> hl = ruleHeadless(all);
        check(hl.size() == 2, "server 使用 javax.swing 與直接參照 ServerConsole 被抓到，server.gui 本身放行（實際 " + hl.size() + "）");
        check(ruleNoSecrets(all).size() == 1, "抓到寫死在程式碼中的金鑰");
        check(ruleServerNoResources(all).size() == 1, "抓到 server 使用 resources/ 路徑");

        Source history = Source.of("battle/History.java", """
                package battle;
                /** 說明 @A@ 加入的規則。 */
                public class History {
                    // 依 @B@ 修正
                    String label = "@A@ 與 @B@ 寫在字串裡不算";
                    /*
                     * 對應 @C@
                     */
                    int x; // 正常的註解：stage 欄位、第 3 回合
                }
                """.replace("@A@", "第十" + "二階段").replace("@B@", "規格 " + "\u00a7" + "5")
                .replace("@C@", "Stage" + " 9"));
        Source helpTab = Source.of("server/gui/Help.java", """
                package server.gui;
                import gui.view.ManualViewer;
                import gui.view.MarkdownLite;
                import gui.view.GameScreen;
                public class Help { }
                """);
        List<String> hw = ruleServerGuiWhitelist(List.of(helpTab));
        check(hw.size() == 1 && hw.get(0).contains("GameScreen"), "server 借用 ManualViewer / MarkdownLite 放行，其他 gui.view 類別被抓到");
        List<String> nb = nonBig5("t.md", List.of("一般中文、ASCII、◆ ★ ×", "全形波浪號\uFF5E"),
                java.nio.charset.Charset.forName("Big5").newEncoder());
        check(nb.size() == 1 && nb.get(0).startsWith("t.md:2 ") && nb.get(0).contains("U+FF5E"), "抓到 Big5 編不出來的字元並附上行號");

        List<String> hc = ruleNoHistoryInComments(List.of(history));
        check(hc.size() == 3, "註解中的階段名稱、規格章節、stage 編號都被抓到，字串與一般用語放行（實際 " + hc.size() + "）");
        check(hc.stream().anyMatch(v -> v.startsWith("battle/History.java:2 "))
                        && hc.stream().anyMatch(v -> v.startsWith("battle/History.java:4 "))
                        && hc.stream().anyMatch(v -> v.startsWith("battle/History.java:7 ")),
                "違規項目附上正確的行號（2、4、7）");
    }

    // ---------------------------------------------------------------- 工具

    static List<Source> load(Path root) throws IOException {
        List<Source> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                out.add(Source.of(rel, Files.readString(p, StandardCharsets.UTF_8)));
            }
        }
        return out;
    }

    static List<String> imports(Source s) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("^\\s*import\\s+(?:static\\s+)?([\\w.*]+)\\s*;", Pattern.MULTILINE).matcher(s.bare());
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** 去掉單行與區塊註解（保留字串與換行，行號不變）。 */
    static String stripComments(String src) {
        StringBuilder b = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (src.startsWith("\"\"\"", i)) {
                int end = src.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                b.append(src, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && src.charAt(j) != c && src.charAt(j) != '\n') {
                    j += src.charAt(j) == '\\' ? 2 : 1;
                }
                j = Math.min(n, j + 1);
                b.append(src, i, j);
                i = j;
            } else if (src.startsWith("//", i)) {
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (src.startsWith("/*", i)) {
                int end = src.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                for (int k = i; k < end; k++) {
                    if (src.charAt(k) == '\n') {
                        b.append('\n');
                    }
                }
                i = end;
            } else {
                b.append(c);
                i++;
            }
        }
        return b.toString();
    }

    /** 把字串與字元常值的內容換成空白（保留引號與換行）。輸入必須已去掉註解。 */
    static String stripStrings(String code) {
        StringBuilder b = new StringBuilder(code.length());
        int i = 0;
        int n = code.length();
        while (i < n) {
            char c = code.charAt(i);
            if (code.startsWith("\"\"\"", i)) {
                int end = code.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                b.append("\"\"\"");
                for (int k = i + 3; k < end - 3; k++) {
                    b.append(code.charAt(k) == '\n' ? '\n' : ' ');
                }
                b.append("\"\"\"");
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && code.charAt(j) != c && code.charAt(j) != '\n') {
                    j += code.charAt(j) == '\\' ? 2 : 1;
                }
                j = Math.min(n, j + 1);
                b.append(c);
                b.append(" ".repeat(Math.max(0, j - i - 2)));
                b.append(c);
                i = j;
            } else {
                b.append(c);
                i++;
            }
        }
        return b.toString();
    }

    /** offset 處的名稱前面是型別（宣告），而不是「.」或運算子（呼叫）。 */
    static boolean isDeclaration(String code, int offset) {
        int i = offset - 1;
        while (i >= 0 && Character.isWhitespace(code.charAt(i))) {
            i--;
        }
        if (i < 0) {
            return false;
        }
        char c = code.charAt(i);
        return Character.isJavaIdentifierPart(c) || c == '>' || c == ']';
    }

    /** 從 '{' 開始取出對應的區塊。 */
    static String blockFrom(String code, int open) {
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return code.substring(open, i + 1);
            }
        }
        return code.substring(open);
    }

    static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static String abbreviate(String s) {
        String one = s.replaceAll("\\s+", " ");
        return one.length() > 60 ? one.substring(0, 57) + "..." : one;
    }
}
