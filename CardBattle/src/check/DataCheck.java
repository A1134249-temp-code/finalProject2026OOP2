package check;

import battle.BattleResult;
import data.BattleSetup;
import data.CardDef;
import data.DataException;
import data.DataLoader;
import data.DeckRules;
import data.GameData;
import data.Json;
import data.LeaderboardEntry;
import data.LevelDef;
import data.PartyMember;
import data.PlayerSave;
import entity.Card;
import entity.GameCharacter;
import gui.controller.GameController;
import gui.resource.ResourceManager;
import gui.view.CharacterIcon;
import gui.view.GameScreen;
import strategy.DamageType;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * 資料驅動地基的檢查：JSON 解析 / 輸出、DataLoader 與驗證、關卡前置條件、玩家存檔與組牌規則、
 * ResourceManager 的快取與 fallback、以及「JSON -> 戰局 -> GUI 圖示」的整合。
 * 執行（在專案根目錄）: java -cp out check.DataCheck
 */
public class DataCheck {

    private static Checker checker;                 // main 一開始建立（依參數決定是否詳細輸出）
    /** 測試專用的遊戲資料（數量、卡名等具體斷言都以這份為準）。 */
    private static final Path TEST_DATA = TestEnv.TEST_DATA;
    /** 隨遊戲附上的正式資料：只檢查能不能載入，不對內容做具體斷言（調數值不會讓檢查失敗）。 */
    private static final Path SHIPPED_DATA = Path.of("resources", "data");
    private static final Path SERVER_GAMEDATA = Path.of("server_data", "gamedata");

    private static void check(boolean ok, String message) {
        checker.check(ok, message);
    }

    public static void main(String[] args) throws Exception {
        checker = new Checker("DataCheck", args);
        System.setProperty("java.awt.headless", "true");
        jsonParser();
        realDataLoads();
        battleFromData();
        validationErrors();
        effectFormat();
        charactersFormatAndRewards();
        prerequisites();
        saveAndDeckRules();
        playerIdentityAndLeaderboard();
        leaderboardAndHistoryRecords();
        activePartyAndWaves();
        resourceManager();
        guiIntegration();
        markdownLite();

        System.exit(checker.finish());
    }

    /** 手冊用的 Markdown 子集：章節切割、各種區塊的轉換、HTML 跳脫、不支援的語法照原樣顯示。 */
    static void markdownLite() {
        checker.section("[手冊的 Markdown 轉換：章節、表格、清單、程式碼區塊、跳脫]");
        String md = String.join("\n",
                "# 手冊",
                "前言一行",
                "## 第一章",
                "段落 **粗體** 與 `code`",
                "",
                "```example",
                "## 不是章節",
                "a < b && **不是粗體**",
                "```",
                "## 第二章",
                "| 欄 | 值 |",
                "|---|---|",
                "| `x` | **y** |",
                "",
                "- 甲",
                "  續行",
                "- 乙",
                "",
                "1. 一",
                "2. 二",
                "",
                "<script>alert(1)</script> 與 [連結](a.md) 與 > 引用 與 *斜體*",
                "### 小節");
        gui.view.MarkdownLite.Document doc = gui.view.MarkdownLite.parse(md);
        List<gui.view.MarkdownLite.Section> secs = gui.view.MarkdownLite.split(md);
        check(secs.size() == 2 && secs.get(0).heading().equals("第一章") && secs.get(1).heading().equals("第二章"),
                "依 ## 切成 2 個章節，程式碼區塊裡的 ## 不算");
        check(doc.title().equals("手冊") && doc.preamble().strip().equals("前言一行"), "# 標題與第一個章節之前的前言分開保存");
        check(secs.get(1).markdown().contains("### 小節"), "### 小節留在所屬章節內");

        String h = gui.view.MarkdownLite.toHtml(md);
        check(h.contains("<h1>手冊</h1>") && h.contains("<h2>第一章</h2>") && h.contains("<h3>小節</h3>"), "三種標題轉成 h1 / h2 / h3");
        check(h.contains("<p>段落 <b>粗體</b> 與 <code>code</code></p>"), "段落、粗體、行內程式碼");
        check(h.contains("<pre>## 不是章節\na &lt; b &amp;&amp; **不是粗體**\n</pre>"), "程式碼區塊：原樣保留、只做跳脫，不處理粗體");
        check(h.contains("<table>") && h.contains("<tr><th>欄</th><th>值</th></tr>")
                        && h.contains("<tr><td><code>x</code></td><td><b>y</b></td></tr>") && !h.contains("---"),
                "表格：標題列用 th、分隔列不顯示、儲存格內可用行內語法");
        check(h.contains("<ul>\n<li>甲續行</li>\n<li>乙</li>\n</ul>"), "條列清單；縮排的續行接在同一個項目");
        check(h.contains("<ol>\n<li>一</li>\n<li>二</li>\n</ol>"), "編號清單");
        check(h.contains("&lt;script&gt;alert(1)&lt;/script&gt;") && !h.contains("<script>"), "<script> 等文字被跳脫，不會變成標籤");
        check(h.contains("[連結](a.md)") && h.contains("&gt; 引用") && h.contains("*斜體*"), "不支援的語法（連結、引用、斜體）照原樣顯示");
        check(gui.view.MarkdownLite.split("沒有章節的文字").isEmpty(), "沒有 ## 時章節清單是空的");
    }

    /** 榜單 verified / dataVersion 讀寫與舊檔相容；個人紀錄 uploadState / replay 與舊檔遷移。 */
    static void leaderboardAndHistoryRecords() throws Exception {
        checker.section("[榜單 verified / dataVersion、個人紀錄 uploadState / 重播的讀寫與舊檔遷移]");
        GameData d = DataLoader.load(TEST_DATA);
        List<PartyMember> party = d.partySnapshot(d.newPlayerSave(new java.util.Random(1)));
        LeaderboardEntry v = new LeaderboardEntry("Ann", "0001", "level_1", 5, 10L, party, "owner-a", true, "ab".repeat(32));
        Map<String, Object> serverJson = data.LeaderboardCodec.toJson(v, true);
        Map<String, Object> clientJson = data.LeaderboardCodec.toJson(v, false);
        check(data.LeaderboardCodec.fromJson(Json.parse(Json.writeCompact(serverJson)), "e").equals(v),
                "Server 檔案：verified / dataVersion 寫入後讀回相同");
        check(Boolean.TRUE.equals(clientJson.get("verified")) && !clientJson.containsKey("dataVersion") && !clientJson.containsKey("ownerId"),
                "傳給 Client 的紀錄：有 verified，沒有 dataVersion、ownerId");
        serverJson.remove("verified");
        serverJson.remove("dataVersion");
        LeaderboardEntry old = data.LeaderboardCodec.fromJson(serverJson, "e");
        check(!old.verified() && old.dataVersion().isEmpty() && old.ownerId().equals("owner-a"), "舊格式（缺 verified / dataVersion）-> false / 空字串");

        Path dir = Files.createTempDirectory("cb-history16");
        Path hf = dir.resolve("personal_history.json");
        Files.writeString(hf, """
                {"entries": [
                  {"id": "a", "owner": "CB-AAAA-AAAA", "levelId": "level_1", "turns": 5, "timestamp": 1, "synced": true, "party": []},
                  {"id": "b", "owner": "CB-AAAA-AAAA", "levelId": "level_2", "turns": 7, "timestamp": 2, "synced": false, "party": []}
                ]}""", StandardCharsets.UTF_8);
        data.PersonalHistory h = new data.PersonalHistory(hf);
        check(h.get("a").uploadState() == data.PersonalHistory.UploadState.SYNCED, "舊紀錄 synced: true -> SYNCED");
        check(h.get("b").uploadState() == data.PersonalHistory.UploadState.LOCAL_ONLY
                        && h.get("b").uploadNote().equals(data.PersonalHistory.LEGACY_NOTE) && h.unsynced("CB-AAAA-AAAA").isEmpty(),
                "舊紀錄 synced: false -> LOCAL_ONLY（舊版紀錄沒有重播資料，無法上傳），不會被補傳");
        String migrated = Files.readString(hf, StandardCharsets.UTF_8);
        check(migrated.contains("uploadState") && !migrated.contains("\"synced\""), "遷移後寫回新格式（uploadState 取代 synced）");

        battle.Replay replay = new battle.Replay(1, 1, 42L, "cd".repeat(32),
                List.of(List.of(new battle.ReplayStep("勇者.P1", 2, "charge_slash", "木偶A.E1")), List.of()));
        var r = h.add("CB-AAAA-AAAA", "level_1", 2, 3, party, replay, data.PersonalHistory.UploadState.PENDING, "");
        h.markRejected(h.get("a").id(), "測試原因");
        data.PersonalHistory h2 = new data.PersonalHistory(hf);
        check(h2.get(r.id()).replay().equals(replay) && h2.get(r.id()).pending() && h2.unsynced("CB-AAAA-AAAA").size() == 1,
                "新紀錄連同重播寫檔、讀回相同，狀態 PENDING");
        check(h2.get("a").uploadState() == data.PersonalHistory.UploadState.REJECTED && h2.get("a").uploadNote().equals("測試原因"),
                "REJECTED 與原因寫檔後保留");
    }

    // ------------------------------------------------------------------
    static void jsonParser() {
        checker.section("[JSON 解析與輸出]");
        Object v = Json.parse("{\"a\": [1, -2, 3.5, 1e2, true, false, null, \"中\\u6587\\n\\\"\"], \"b\": {\"c\": {}}, \"d\": []}");
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) v;
        @SuppressWarnings("unchecked") List<Object> a = (List<Object>) m.get("a");
        check(a.get(0).equals(1L) && a.get(1).equals(-2L) && a.get(2).equals(3.5) && a.get(3).equals(100.0), "整數 -> Long、小數 / 指數 -> Double");
        check(Boolean.TRUE.equals(a.get(4)) && Boolean.FALSE.equals(a.get(5)) && a.get(6) == null, "true / false / null");
        check("中文\n\"".equals(a.get(7)), "字串跳脫與 \\u 中文");
        check(m.keySet().stream().toList().equals(List.of("a", "b", "d")), "物件欄位保留原本順序");

        String written = Json.write(v);
        check(Json.parse(written).equals(v), "寫出再讀回，內容完全相同");
        check(written.contains("中文") && !written.contains("\\u"), "中文直接以 UTF-8 輸出，不轉成 \\uXXXX");

        String[] bad = {"{\"a\": 1,}", "[1, 2,]", "{\"a\": 1 \"b\": 2}", "{\"a\": \"未結尾}", "{\"a\": 1, \"a\": 2}",
                "[01]", "{a: 1}", "[1] 多餘", "", "[1, 2", "\"\\x\""};
        boolean allRejected = true;
        for (String s : bad) {
            try {
                Json.parse(s);
                allRejected = false;
                checker.info("    未被拒絕：" + s);
            } catch (DataException expected) {
                // 正確
            }
        }
        check(allRejected, "11 種不合法 JSON（尾端逗號、重複欄位、前導 0、未結尾…）全部被拒絕");
        try {
            Json.parse("{\n  \"a\": 1,\n  \"b\": ?\n}");
            check(false, "錯誤位置");
        } catch (DataException e) {
            check(e.getMessage().contains("第 3 行"), "錯誤訊息帶有行號：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    static void realDataLoads() {
        checker.section("[正式資料可以載入；測試資料 resources/test/gamedata/ 的內容]");
        for (Path shipped : List.of(SHIPPED_DATA, SERVER_GAMEDATA)) {
            String error = loadError(shipped);
            check(error == null, shipped + " 的正式資料可以載入" + (error == null ? "" : "：" + error));
        }
        GameData d = DataLoader.load(TEST_DATA);
        check(d.cards().size() == 19 && d.characters().size() == 4 && d.levels().size() == 4,
                "cards 19 張 / characters 4 個（我方 2 + 敵方 2）/ levels 4 關  實際: " + d.cards().size() + "/" + d.characters().size() + "/" + d.levels().size());
        check(d.playerCharacters().stream().map(c -> c.name()).toList().equals(List.of("勇者", "盾兵")), "我方可控角色：勇者、盾兵");

        // 我方共用 defaultDeck（12 張、同名最多 3 張、只用 starterCards 裡的卡）；我方角色本身沒有牌組
        check(d.defaultDeck().size() == DeckRules.DECK_SIZE
                        && DeckRules.validate(d.defaultDeck(), d.starterCardIds(), d).isEmpty()
                        && d.playerCharacters().stream().allMatch(c -> c.deckCardIds().isEmpty()),
                "我方共用預設牌組 defaultDeck：12 張、同名最多 3 張、只用 starterCards；我方角色不再各自帶牌組");
        CardDef bleed = d.card("bleed_stab");
        check(bleed.name().equals("放血刺") && bleed.cost() == 2 && bleed.dice().get(0).type() == DamageType.PIERCE
                && bleed.dice().get(0).min() == 2 && bleed.dice().get(0).max() == 5
                && bleed.dice().get(0).effects().equals(List.of(new CardDef.EffectDef(entity.EffectTrigger.ON_HIT, "bleed", 2,
                        entity.EffectTarget.OPPONENT, entity.DiceFilter.ANY))) && bleed.effects().isEmpty(),
                "放血刺：花費 2、突刺 2~5、骰子效果 ON_HIT + bleed(2)（對象補成預設 OPPONENT）");
        check(d.card("counter_stance").dice().size() == 2 && d.card("counter_stance").dice().get(0).type() == DamageType.GUARD,
                "反擊架勢：防禦 + 斬擊 兩顆骰子");
        CardDef dodge = d.card("dodge_step");
        check(dodge.dice().get(0).type() == DamageType.EVADE && !dodge.dice().get(0).counter(), "閃身：EVADE 骰、counter 預設 false");
        CardDef riposte = d.card("riposte_stance");
        check(riposte.dice().size() == 2 && riposte.dice().stream().allMatch(CardDef.DiceDef::counter), "迎擊架勢：兩顆骰子皆為反擊骰");
        var built = d.createCard("riposte_stance");
        check(built.getDice().get(0).isCounter() && built.getDice().get(1).isGuard()
                && d.createCard("dodge_step").getDice().get(0).isEvade(), "createCard：counter 旗標與 EVADE 策略正確建立");
    }

    static void battleFromData() {
        checker.section("[JSON -> 戰局（與原本寫死的內容一致）]");
        GameData d = DataLoader.load(TEST_DATA);
        PlayerSave save = d.newPlayerSave();
        BattleSetup s = d.createBattle(d.level("level_1"), save);
        check(s.allies().stream().map(GameCharacter::getName).toList().equals(List.of("勇者", "盾兵"))
                && s.enemies().stream().map(GameCharacter::getName).toList().equals(List.of("木偶A", "木偶B")), "第一關：勇者、盾兵 vs 木偶A、木偶B");
        GameCharacter hero = s.allies().get(0);
        GameCharacter shield = s.allies().get(1);
        GameCharacter puppet = s.enemies().get(0);
        check(hero.getMaxHp() == 30 && hero.getSpeedDice().size() == 3 && hero.getMaxCost() == 5 && hero.getCost() == 3, "勇者：HP 30、3 顆速度骰、Cost 3/5");
        check(shield.getMaxHp() == 26 && shield.getSpeedDice().size() == 2, "盾兵：HP 26、2 顆速度骰");
        check(puppet.getMaxHp() == 30 && puppet.getResistance(DamageType.SLASH) == 0.5
                && puppet.getResistance(DamageType.PIERCE) == 1.5 && puppet.getResistance(DamageType.BLUNT) == 1.0, "木偶：斬擊 0.5 / 突刺 1.5 / 打擊 1.0");
        check(hero.getResistance(DamageType.SLASH) == 1.0, "勇者抗性全為 1.0");
        check(s.iconPaths().get(hero).equals("characters/hero.png") && s.iconPaths().get(puppet).equals("characters/puppet.png"), "角色 iconPath 一併帶出");
        check(s.stats().get(hero).speedMin() == 2 && s.stats().get(hero).speedMax() == 6, "CharacterStats 帶出（狀態 C 使用）");

        // 抽牌堆中的卡牌組成：用 draw 把整副牌抽出來數
        hero.draw(7);
        List<String> names = new ArrayList<>(hero.getHand().stream().map(Card::getName).toList());
        check(hero.getHand().size() == 7 && hero.getDrawPileSize() == 5, "勇者牌庫共 12 張（手牌 7 + 牌庫 5）");
        GameCharacter sh = d.createCharacter(d.character("shield"), "盾兵", d.defaultDeck());
        check(sh.getDrawPileSize() == 12, "盾兵牌組 12 張");
        Card first = d.createCard("light_slash");
        Card second = d.createCard("light_slash");
        check(first != second && first.getName().equals(second.getName()), "同一個 id 每次建立都是獨立的 Card 個體（配置判定用物件身分）");

        BattleSetup l3 = d.createBattle(d.level("level_3"), save);
        check(l3.enemies().get(0).getDrawPileSize() == 12 && l3.enemies().size() == 2
                        && d.level("level_3").enemies().stream().allMatch(e -> e.characterId().equals("puppet_heavy"))
                        && d.character("puppet_heavy").deckCardIds().stream().allMatch(id -> id.equals("puppet_smash") || id.equals("puppet_combo")),
                "第三關敵方改用 puppet_heavy（牌組只寫在敵方角色上：重砸 x6 + 連擊 x6）");
        BattleSetup l4 = d.createBattle(d.level("level_4"), save);
        check(l4.enemies().size() == 2 && l4.laterWaves().size() == 1 && l4.laterWaves().get(0).size() == 3 && l4.waveCount() == 2,
                "第四關 2 波：第 1 波 2 個敵人、第 2 波 3 個敵人");

        // 真的打完一場（Model 不需要知道資料來自 JSON）
        BattleResult r = new battle.BattleContext(s.allies(), s.enemies(), m -> { }, new java.util.Random(11),
                new battle.AutoCommandSource(new java.util.Random(12))).run();
        check(r == BattleResult.PLAYER_WIN || r == BattleResult.ENEMY_WIN, "用 JSON 組出的戰局可以自動打到分出勝負：" + r);
    }

    // ------------------------------------------------------------------
    /** 複製測試資料到暫存資料夾，並對指定檔案做字串替換。 */
    // ================= 效果格式、驗證規則與舊格式轉換 =================
    /** 在 cards.json 最前面插入一張測試卡（id = eff_test），其餘資料不變。 */
    private static Path withCard(String cardJson) throws IOException {
        return tempData("cards.json", "\"cards\": [", "\"cards\": [\n    " + cardJson + ",");
    }

    private static String card(String cardEffects, String... dice) {
        return "{ \"id\": \"eff_test\", \"name\": \"效果測試\", \"cost\": 1"
                + (cardEffects == null ? "" : ", \"effects\": [" + cardEffects + "]")
                + ", \"dice\": [" + String.join(", ", dice) + "] }";
    }

    private static String die(String type, String extra) {
        return "{ \"type\": \"" + type + "\", \"min\": 2, \"max\": 4" + (extra == null ? "" : ", " + extra) + " }";
    }

    private static String fx(String trigger, String action, int value, String more) {
        return "{ \"trigger\": \"" + trigger + "\", \"action\": \"" + action + "\", \"value\": " + value
                + (more == null ? "" : ", " + more) + " }";
    }

    static void effectFormat() throws IOException {
        checker.section("[cards.json 效果格式、驗證規則與舊格式轉換]");
        GameData real = DataLoader.load(TEST_DATA);
        // 正式卡的效果寫法
        CardDef plunder = real.card("plunder_slash");
        CardDef breath = real.card("breath_stance");
        CardDef charge = real.card("charge_slash");
        check(plunder.dice().get(0).effects().size() == 1 && plunder.dice().get(0).effects().get(0).actionId().equals("draw")
                && plunder.dice().get(0).effects().get(0).trigger() == entity.EffectTrigger.ON_HIT, "掠奪斬：骰 ON_HIT + draw(1)");
        check(breath.effects().size() == 1 && breath.effects().get(0).trigger() == entity.EffectTrigger.ON_USE
                && breath.effects().get(0).actionId().equals("restore_cost") && breath.dice().get(0).effects().isEmpty(),
                "調息架勢：卡 ON_USE + restore_cost(1)，骰子本身沒有效果");
        check(charge.dice().get(0).effects().get(0).trigger() == entity.EffectTrigger.ON_CLASH_WIN
                && charge.dice().get(0).effects().get(0).actionId().equals("strength"), "蓄力斬：骰 ON_CLASH_WIN + strength(1)");
        String raw = Files.readString(TEST_DATA.resolve("cards.json"), StandardCharsets.UTF_8);
        check(!raw.contains("effectIds"), "專案內的 cards.json 已全面改成新格式（沒有 effectIds）");

        // 舊格式自動轉換
        GameData legacy = DataLoader.load(withCard(card(null,
                die("SLASH", "\"effectIds\": [\"draw_on_hit\", \"bleed_on_hit\", \"strength_on_clash_win\", \"restore_cost\"]"),
                die("GUARD", "\"effectIds\": [\"restore_cost\"]"))));
        CardDef lc = legacy.card("eff_test");
        List<String> d0 = lc.dice().get(0).effects().stream().map(e -> e.trigger() + "+" + e.actionId() + "(" + e.value() + ")").toList();
        check(d0.equals(List.of("ON_HIT+draw(1)", "ON_HIT+bleed(2)", "ON_CLASH_WIN+strength(1)")),
                "舊 effectIds -> 骰子層級：draw_on_hit / bleed_on_hit / strength_on_clash_win  實際: " + d0);
        check(lc.effects().size() == 2 && lc.effects().stream().allMatch(e -> e.trigger() == entity.EffectTrigger.ON_USE
                        && e.actionId().equals("restore_cost") && e.value() == 1) && lc.dice().get(1).effects().isEmpty(),
                "舊 restore_cost 提升為卡牌層級 ON_USE，每出現一次一條（共 2 條）");
        Card legacyCard = legacy.createCard("eff_test");
        check(legacyCard.getEffects().size() == 2 && legacyCard.getDice().get(0).effects().size() == 3,
                "createCard 依轉換結果建立 EffectSpec（卡 2 條、第 1 顆骰 3 條）");

        // 各種效果情境的寫法全部載入成功
        String[] ok = {
                card(fx("ON_USE", "power", 2, "\"target\": \"CARD_DICE\""), die("SLASH", null)),
                card(fx("ON_USE", "power", 1, "\"target\": \"CARD_DICE\", \"filter\": \"ATTACK\""), die("SLASH", null)),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "power", 2, "\"target\": \"NEXT_DICE\"") + "]"), die("SLASH", null)),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_CLASH_WIN", "power", 1, "\"target\": \"AFTER_DICE\"") + "]")),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_CLASH", "power", 3, null) + "]")),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_UNOPPOSED", "power", 2, null) + "]")),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_CLASH", "power", -2, "\"target\": \"OPP_THIS_DICE\"") + "]")),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_CLASH_WIN", "power", -1, "\"target\": \"OPP_NEXT_DICE\"") + "]")),
                card(fx("ON_CLASH", "power", -1, "\"target\": \"OPP_CARD_DICE\""), die("SLASH", null)),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "bleed", 2, null) + "]")),
                card(fx("ON_CLASH", "strength", 1, null), die("SLASH", null)),
                card(fx("ON_COMBAT_START", "strength", 1, "\"target\": \"ALL_ALLIES\""), die("SLASH", null)),
                card(fx("ON_COMBAT_START", "bleed", 1, "\"target\": \"ALL_ENEMIES\""), die("SLASH", null)),
                card(fx("ON_USE", "restore_cost", 1, null), die("SLASH", null)),
                card(fx("ON_KILL", "draw", 2, null), die("SLASH", null)),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_CLASH_LOSE", "power", 2, "\"target\": \"NEXT_DICE\", \"filter\": \"DEFENSE\"") + "]"), die("SLASH", null), die("GUARD", null)),
                card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "power", -1, "\"target\": \"OPP_NEXT_DICE\"") + "]")),
                card(fx("ON_HIT", "power", -1, "\"target\": \"OPP_CARD_DICE\""), die("SLASH", null)),
                card(fx("on_use", "power", 1, "\"target\": \"card_dice\""), die("SLASH", null)),
        };
        int loaded = 0;
        for (String c : ok) {
            String err = loadError(withCard(c));
            if (err == null) {
                loaded++;
            } else {
                checker.info("    載入失敗：" + c + " -> " + err);
            }
        }
        check(loaded == ok.length, "各種效果情境（含大小寫不敏感的 trigger / target）全部可載入：" + loaded + "/" + ok.length);

        // 驗證規則：錯誤訊息帶完整路徑
        String[][] bad = {
                {card(fx("ON_CLASH_WIN", "strength", 1, null), die("SLASH", null)), "eff_test", "effects[0].trigger", "規則 1：ON_CLASH_WIN 不能用在卡牌層級"},
                {card(fx("ON_FOO", "strength", 1, null), die("SLASH", null)), "eff_test", "effects[0].trigger", "規則 1：不存在的時機"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "fly", 1, null) + "]")), "eff_test", "dice[0].effects[0].action", "規則 2：未註冊的動作"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "power", 0, null) + "]")), "eff_test", "dice[0].effects[0].value", "規則 2：power 的 value 不可為 0"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "draw", 0, null) + "]")), "eff_test", "dice[0].effects[0].value", "規則 2：draw 的 value 必須 >= 1"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "draw", 1, "\"target\": \"NEXT_DICE\"") + "]")), "eff_test", "dice[0].effects[0].target", "規則 3：角色動作不能用骰子對象"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "power", 1, "\"target\": \"SELF\"") + "]")), "eff_test", "dice[0].effects[0].target", "規則 3：骰子動作不能用角色對象"},
                {card(fx("ON_USE", "power", 1, "\"target\": \"NEXT_DICE\""), die("SLASH", null)), "eff_test", "effects[0].target", "規則 4：卡牌層級沒有「下一顆」"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "power", -1, "\"target\": \"OPP_THIS_DICE\"") + "]")), "eff_test", "dice[0].effects[0].target", "規則 4：OPP_THIS_DICE 不開放 ON_HIT"},
                {card(fx("ON_USE", "power", -1, "\"target\": \"OPP_CARD_DICE\""), die("SLASH", null)), "eff_test", "effects[0].target", "規則 4：卡牌層級 OPP_CARD_DICE 只能 ON_CLASH / ON_HIT"},
                {card(null, die("SLASH", "\"effects\": [" + fx("ON_HIT", "draw", 1, "\"filter\": \"ATTACK\"") + "]")), "eff_test", "dice[0].effects[0].filter", "規則 5：filter 只能搭配骰子對象"},
                {card(fx("ON_COMBAT_START", "bleed", 1, null), die("SLASH", null)), "eff_test", "effects[0].target", "規則 6：ON_COMBAT_START 不可用 OPPONENT（bleed 的預設值）"},
                {card(fx("ON_COMBAT_START", "power", 1, "\"target\": \"OPP_CARD_DICE\""), die("SLASH", null)), "eff_test", "effects[0].target", "規則 6：ON_COMBAT_START 的骰子對象只能 CARD_DICE"},
                {card(null, die("SLASH", null), die("SLASH", "\"effectIds\": [\"draw_on_hit\"], \"effects\": []")), "eff_test", "dice[1]", "規則 7：同一顆骰子不可同時有 effectIds 與 effects"},
                {card(null, die("SLASH", "\"effectIds\": [\"fly_on_hit\"]")), "eff_test", "dice[0].effectIds[0]", "規則 8：舊格式 id 必須在對照表中"},
        };
        for (String[] b : bad) {
            String err = loadError(withCard(b[0]));
            String expectPath = "卡牌 \"" + b[1] + "\" 的 " + b[2];
            check(err != null && err.contains(expectPath), b[3] + " -> " + err);
        }

        // 建構子是第二道防線（測試程式直接 new 物件時）
        boolean thrown = false;
        try {
            new entity.CombatDice(1, 2, strategy.DiceStrategies.of(DamageType.SLASH), List.of(entity.EffectSpec.of(
                    entity.EffectTrigger.ON_HIT, data.EffectRegistry.action("power"), 1, entity.EffectTarget.OPP_THIS_DICE)));
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        check(thrown, "CombatDice 建構子也擋下不合法的對象（OPP_THIS_DICE + ON_HIT）");
        thrown = false;
        try {
            new Card("x", 0, List.of(new entity.CombatDice(1, 2, strategy.DiceStrategies.of(DamageType.SLASH))),
                    List.of(entity.EffectSpec.of(entity.EffectTrigger.ON_CLASH_WIN, data.EffectRegistry.action("draw"), 1)));
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        check(thrown, "Card 建構子也擋下不合法的時機（卡牌層級 ON_CLASH_WIN）");
    }

    // ================= characters.json 格式與角色獎勵 =================
    /** 複製測試資料，依序套用多筆 {檔名, 原文, 取代} 的替換。 */
    private static Path edited(String[]... edits) throws IOException {
        Path dir = Files.createTempDirectory("cb-data16");
        for (String name : List.of("cards.json", "characters.json", "levels.json")) {
            String text = Files.readString(TEST_DATA.resolve(name), StandardCharsets.UTF_8);
            for (String[] e : edits) {
                if (e[0].equals(name)) {
                    check(text.contains(e[1]), "（測試準備）" + name + " 含有要替換的文字");
                    text = text.replace(e[1], e[2]);
                }
            }
            Files.writeString(dir.resolve(name), text, StandardCharsets.UTF_8);
        }
        return dir;
    }

    /** 新增一名我方角色「弓手 archer」（還不是任何關卡的獎勵 = 初始角色）。 */
    private static final String[] ADD_ARCHER = {"characters.json", "\"players\": [",
            "\"players\": [\n    { \"id\": \"archer\", \"name\": \"弓手\", \"hp\": 24, \"speedMin\": 3, \"speedMax\": 6, \"diceCount\": 2 },"};
    /** level_1 的角色獎勵 = 弓手。 */
    private static final String[] ARCHER_REWARD = {"levels.json", "\"rewardCardIds\": [\"swift_stab\"]",
            "\"rewardCardIds\": [\"swift_stab\"], \"rewardCharacterIds\": [\"archer\"]"};

    static void charactersFormatAndRewards() throws IOException {
        checker.section("[characters.json 兩個陣列 / 共用預設牌組 / enemyOnly / 角色獎勵 / 存檔格式 v2]");
        GameData d = DataLoader.load(TEST_DATA);
        check(d.playerCharacters().stream().map(c -> c.id()).toList().equals(List.of("hero", "shield"))
                        && d.enemyCharacters().stream().map(c -> c.id()).toList().equals(List.of("puppet", "puppet_heavy")),
                "players = 勇者、盾兵；enemies = puppet、puppet_heavy（faction 由所在陣列決定）");
        check(d.starterCardIds().size() == 10 && d.starterCardIds().containsAll(d.defaultDeck()), "starterCards 10 種，包含 defaultDeck 用到的卡");
        check(d.card("puppet_swing").enemyOnly() && d.card("puppet_smash").enemyOnly() && d.card("puppet_combo").enemyOnly()
                && !d.card("light_slash").enemyOnly(), "3 張木偶卡標記 enemyOnly");
        check(d.loadWarnings().size() == 2 && d.loadWarnings().stream().anyMatch(w -> w.contains("dodge_step"))
                && d.loadWarnings().stream().anyMatch(w -> w.contains("riposte_stance")),
                "沒被任何地方用到的卡只發警告（dodge_step、riposte_stance）：" + d.loadWarnings().size() + " 則");
        check(d.initialCharacterIds().equals(java.util.Set.of("hero", "shield")), "初始角色 = 不在任何角色獎勵中的我方角色");
        check(!d.obtainableCardIds().contains("puppet_combo") && d.obtainableCardIds().contains("crushing_blow"),
                "玩家拿得到的卡池 = starterCards ∪ 所有關卡獎勵（不含敵方專用卡）");

        // ---- 格式錯誤：訊息要點名欄位 ----
        String[][][] bad = {
                {{"characters.json", "\"id\": \"hero\", \"name\": \"勇者\"", "\"id\": \"hero\", \"deckCardIds\": [\"light_slash\"], \"name\": \"勇者\""}},
                {{"characters.json", "\"id\": \"hero\", \"name\": \"勇者\"", "\"id\": \"hero\", \"faction\": \"PLAYER\", \"name\": \"勇者\""}},
                {{"characters.json", "\"id\": \"puppet_heavy\"", "\"id\": \"hero\""}},
                {{"characters.json", "\"defaultDeck\": [\"light_slash\"", "\"defaultDeck\": [\"swift_stab\""}},
                {{"levels.json", "\"rewardCardIds\": [\"swift_stab\"]", "\"rewardCardIds\": [\"puppet_combo\"]"}},
                {{"characters.json", "\"starterCards\": [\"light_slash\"", "\"starterCards\": [\"puppet_swing\", \"light_slash\""}},
                {{"levels.json", "{ \"characterId\": \"puppet\", \"name\": \"木偶A\" }", "{ \"characterId\": \"puppet\", \"name\": \"木偶A\", \"deckCardIds\": [\"puppet_swing\"] }"}},
                {{"levels.json", "\"rewardCardIds\": [\"swift_stab\"]", "\"rewardCardIds\": [\"swift_stab\"], \"rewardCharacterIds\": [\"puppet\"]"}},
                {{"levels.json", "\"rewardCardIds\": [\"swift_stab\"]", "\"rewardCardIds\": [\"swift_stab\"], \"rewardCharacterIds\": [\"hero\", \"shield\"]"}},
        };
        String[][] expect = {
                {"players[0].deckCardIds", "我方角色寫了 deckCardIds -> 錯誤"},
                {"players[0].faction", "我方角色寫了 faction -> 錯誤"},
                {"重複", "players 與 enemies 的 id 重複 -> 錯誤"},
                {"defaultDeck", "defaultDeck 用了 starterCards 以外的卡 -> 錯誤"},
                {"enemyOnly", "enemyOnly 卡出現在關卡獎勵 -> 錯誤"},
                {"enemyOnly", "enemyOnly 卡出現在 starterCards -> 錯誤"},
                {"deckCardIds", "關卡的敵方條目寫了 deckCardIds -> 錯誤"},
                {"rewardCharacterIds", "rewardCharacterIds 引用敵方角色 -> 錯誤"},
                {"初始角色", "所有我方角色都是角色獎勵（沒有初始角色）-> 錯誤"},
        };
        for (int i = 0; i < bad.length; i++) {
            String err = loadError(edited(bad[i]));
            check(err != null && err.contains(expect[i][0]), expect[i][1] + "：" + err);
        }
        String dup = loadError(edited(new String[]{"characters.json",
                "\"starterCards\": [\"light_slash\"", "\"starterCards\": [\"light_slash\", \"light_slash\""}));
        check(dup != null, "starterCards 有重複的卡 -> 錯誤，不載入");
        String dupMessage = dup == null ? "" : dup;
        check(dupMessage.contains("starterCards"), "錯誤訊息指出是 starterCards：" + dup);
        check(dupMessage.contains("light_slash"), "錯誤訊息點名重複的卡：" + dup);
        String old = loadError(edited(new String[]{"characters.json", "\"players\": [", "\"characters\": [], \"players\": ["}));
        check(old != null && old.contains("舊格式") && old.contains("players") && old.contains("defaultDeck"),
                "舊格式（characters 陣列）-> 不自動轉換，錯誤訊息說明要怎麼改：" + old);

        // ---- 角色獎勵 ----
        GameData withArcher = DataLoader.load(edited(ADD_ARCHER, ARCHER_REWARD));
        check(withArcher.initialCharacterIds().equals(java.util.Set.of("hero", "shield"))
                        && withArcher.rewardLevelOf("archer").id().equals("level_1"), "弓手是 level_1 的角色獎勵，不是初始角色");
        PlayerSave fresh = withArcher.newPlayerSave(new java.util.Random(3));
        check(!fresh.isCharacterUnlocked("archer") && !fresh.decks().containsKey("archer")
                        && withArcher.unlockedPlayers(fresh).size() == 2, "新存檔：弓手未解鎖、沒有牌組");
        PlayerSave.Unlocks u = fresh.newlyUnlockedBy(withArcher.level("level_1"));
        check(u.characters().equals(List.of("archer")) && u.cards().equals(List.of("swift_stab")), "通關前可預知：新卡 swift_stab、新角色 archer");
        PlayerSave cleared = withArcher.clearLevel(fresh, withArcher.level("level_1"));
        check(cleared.isCharacterUnlocked("archer") && cleared.decks().get("archer").equals(withArcher.defaultDeck()),
                "通關 level_1 -> 獲得弓手，牌組 = 共用預設牌組");

        // v1 存檔遷移：沒有 unlockedCharacterIds，依已通關關卡補發
        Path dir = Files.createTempDirectory("cb-save16");
        String v1 = "{ \"version\": 1, \"playerName\": \"舊玩家\", \"playerTag\": \"0042\", \"transferCode\": \"CB-ABCD-EFGH\","
                + " \"clearedLevels\": [\"level_1\"], \"unlockedCardIds\": [\"swift_stab\", \"puppet_combo\"],"
                + " \"decks\": [{ \"characterId\": \"hero\", \"deckCardIds\": " + Json.writeCompact(new ArrayList<Object>(d.defaultDeck())) + " }],"
                + " \"activePartyIds\": [\"hero\", \"shield\", \"archer\"] }";
        Files.writeString(dir.resolve("player_save.json"), v1, StandardCharsets.UTF_8);
        DataLoader.LoadedSave migrated = DataLoader.loadSave(withArcher, dir);
        PlayerSave m = migrated.save();
        check(m.unlockedCharacterIds().equals(new java.util.LinkedHashSet<>(List.of("archer", "hero", "shield")))
                        && m.decks().containsKey("archer"), "v1 存檔遷移：依已通關的 level_1 補發弓手（並補上預設牌組）");
        check(!m.unlockedCardIds().contains("puppet_combo") && migrated.warnings().stream().anyMatch(w -> w.contains("puppet_combo")),
                "unlockedCardIds 中玩家拿不到的卡（敵方專用）被移除並有警告");
        check(m.activePartyIds().equals(List.of("hero", "shield", "archer")), "上陣隊伍保留已解鎖的弓手");
        String back = Files.readString(dir.resolve("player_save.json"), StandardCharsets.UTF_8);
        check(back.contains("\"version\": 2") && back.contains("\"unlockedCharacterIds\""), "舊存檔載入後立刻以 v2 寫回（帶 unlockedCharacterIds）");

        // 同一份 v1 存檔，在「還沒有弓手獎勵」的資料下：弓手不存在 -> 從隊伍移除並警告
        Files.writeString(dir.resolve("player_save.json"), v1, StandardCharsets.UTF_8);
        DataLoader.LoadedSave plain = DataLoader.loadSave(d, dir);
        check(plain.save().activePartyIds().equals(List.of("hero", "shield")) && plain.warnings().stream().anyMatch(w -> w.contains("archer")),
                "隊伍中不存在的角色被移除並警告");

        // 熱更新後重新驗證：在「已通關的舊關卡」加上角色獎勵 -> 重新載入就補發，不用重打
        Path dir2 = Files.createTempDirectory("cb-save16b");
        PlayerSave before = d.clearLevel(d.newPlayerSave(new java.util.Random(5)), d.level("level_1"));
        DataLoader.writeSave(before, dir2);
        GameData archerOnly = DataLoader.load(edited(ADD_ARCHER));
        PlayerSave noReward = DataLoader.loadSave(archerOnly, dir2).save();
        check(noReward.isCharacterUnlocked("archer"), "（新增的弓手若不是任何獎勵 = 初始角色，直接解鎖）");
        DataLoader.writeSave(before, dir2);
        PlayerSave afterUpdate = DataLoader.loadSave(withArcher, dir2).save();
        check(afterUpdate.isCharacterUnlocked("archer") && afterUpdate.decks().containsKey("archer"),
                "已通關的 level_1 新增角色獎勵 -> 重新載入存檔就自動補發弓手");
        PlayerSave again = DataLoader.normalizeForCheck(withArcher, afterUpdate);
        check(again.equals(afterUpdate), "存檔整理可以重複執行（結果不變）");
    }

    private static Path tempData(String file, String from, String to) throws IOException {
        Path dir = Files.createTempDirectory("cb-data");
        for (String name : List.of("cards.json", "characters.json", "levels.json")) {
            String text = Files.readString(TEST_DATA.resolve(name), StandardCharsets.UTF_8);
            if (name.equals(file)) {
                check(text.contains(from), "（測試準備）" + file + " 含有要替換的文字");
                text = text.replace(from, to);
            }
            Files.writeString(dir.resolve(name), text, StandardCharsets.UTF_8);
        }
        return dir;
    }

    private static String loadError(Path dir) {
        try {
            DataLoader.load(dir);
            return null;
        } catch (DataException e) {
            return e.getMessage();
        }
    }

    static void validationErrors() throws IOException {
        checker.section("[資料驗證：錯誤要有明確訊息，而不是半路崩潰]");
        String e1 = loadError(tempData("cards.json", "\"action\": \"bleed\"", "\"action\": \"no_such_effect\""));
        check(e1 != null && e1.contains("no_such_effect") && e1.contains("bleed_stab"), "未知特效 id -> " + e1);
        String e2 = loadError(tempData("cards.json", "\"min\": 2, \"max\": 5", "\"min\": 6, \"max\": 5"));
        check(e2 != null && e2.contains("點數範圍"), "min > max -> " + e2);
        String e3 = loadError(tempData("cards.json", "\"cost\": 3", "\"cost\": \"三\""));
        check(e3 != null && e3.contains("cards[") && e3.contains("cost"), "型別錯誤帶欄位路徑 -> " + e3);
        String e4 = loadError(tempData("cards.json", "\"type\": \"PIERCE\"", "\"type\": \"FIRE\""));
        check(e4 != null && e4.contains("FIRE") && e4.contains("SLASH"), "未知屬性 -> " + e4);
        String e5 = loadError(tempData("characters.json", "\"guard_block\", \"guard_block\", \"guard_block\"", "\"guard_block\", \"guard_block\", \"guard_block\", \"guard_block\""));
        check(e5 != null && e5.contains("defaultDeck") && e5.contains("組牌規則"), "共用預設牌組不符合組牌規則 -> " + e5);
        String e6 = loadError(tempData("characters.json", "\"id\": \"puppet\", \"name\": \"木偶\"", "\"id\": \"puppet\", \"faction\": \"ENEMY\", \"name\": \"木偶\""));
        check(e6 != null && e6.contains("faction") && e6.contains("enemies[0]"), "敵方角色寫了 faction -> " + e6);
        String e7 = loadError(tempData("levels.json", "\"characterId\": \"puppet\", \"name\": \"木偶B\" }", "\"characterId\": \"puppet\", \"name\": \"木偶A\" }"));
        check(e7 != null && e7.contains("重複"), "同一關名稱重複 -> " + e7);
        String e8 = loadError(tempData("levels.json", "\"prerequisites\": [\"level_1\"],\n      \"enemies\": [\n        { \"characterId\": \"puppet\", \"name\": \"木偶A\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶B\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶C\" }",
                "\"prerequisites\": [\"level_9\"],\n      \"enemies\": [\n        { \"characterId\": \"puppet\", \"name\": \"木偶A\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶B\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶C\" }"));
        check(e8 != null && e8.contains("level_9"), "前置關卡不存在 -> " + e8);
        String e9 = loadError(tempData("levels.json", "\"prerequisites\": []", "\"prerequisites\": [\"level_4\"]"));
        check(e9 != null && e9.contains("循環") && e9.contains("level_1"), "前置條件形成環 -> " + e9);
        String e10 = loadError(tempData("levels.json", "\"rewardCardIds\": [\"swift_stab\"]", "\"rewardCardIds\": [\"ghost_card\"]"));
        check(e10 != null && e10.contains("ghost_card"), "獎勵卡不存在 -> " + e10);
        String e11 = loadError(tempData("levels.json", "{ \"characterId\": \"puppet\", \"name\": \"木偶A\" },\n        { \"characterId\": \"puppet\", \"name\": \"木偶B\" }\n      ],\n      \"rewardCardIds\": [\"swift_stab\"]",
                "{ \"characterId\": \"hero\", \"name\": \"假敵人\" }\n      ],\n      \"rewardCardIds\": [\"swift_stab\"]"));
        check(e11 != null && e11.contains("hero") && e11.contains("enemies"), "敵方單位引用了我方角色 -> " + e11);
        Path empty = Files.createTempDirectory("cb-empty");
        String e12 = loadError(empty);
        check(e12 != null && e12.contains("cards.json") && e12.contains("cardbattle.data"), "資料檔不存在 -> 指出缺哪個檔、怎麼指定資料夾");
    }

    // ------------------------------------------------------------------
    static void activePartyAndWaves() throws IOException {
        checker.section("[上陣隊伍 activePartyIds 與多波次 waves]");
        GameData d = DataLoader.load(TEST_DATA);
        Path dir = Files.createTempDirectory("cb-party");
        PlayerSave base = DataLoader.loadSave(d, dir).save();
        check(base.activePartyIds().equals(List.of("hero", "shield")), "新存檔預設全部我方角色上陣 -> " + base.activePartyIds());

        // 舊存檔（沒有 activePartyIds 欄位）自動補成全員
        DataLoader.writeSave(base, dir);
        Path file = dir.resolve("player_save.json");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        check(text.contains("\"activePartyIds\""), "存檔 JSON 寫出 activePartyIds");
        String old = text.replaceAll("(?s),?\\s*\"activePartyIds\"\\s*:\\s*\\[[^\\]]*\\]", "");
        check(!old.contains("activePartyIds"), "（測試準備）移除欄位成舊存檔");
        Files.writeString(file, old, StandardCharsets.UTF_8);
        DataLoader.LoadedSave o = DataLoader.loadSave(d, dir);
        check(o.save().activePartyIds().equals(List.of("hero", "shield")), "舊存檔缺欄位 -> 自動補成全員上陣");

        // round trip
        PlayerSave solo = base.withActiveParty(List.of("shield"));
        DataLoader.writeSave(solo, dir);
        check(DataLoader.loadSave(d, dir).save().activePartyIds().equals(List.of("shield")), "只派 1 人 -> 寫檔讀回相同");

        // 不合法的欄位內容 -> 修正並警告
        for (String[] bad : new String[][]{{"[]", "空隊伍"}, {"[\"hero\",\"hero\"]", "重複"}, {"[\"ghost\"]", "未知角色"}, {"[\"puppet\"]", "敵方角色"}}) {
            String t = Files.readString(file, StandardCharsets.UTF_8).replaceAll("\"activePartyIds\"\\s*:\\s*\\[[^\\]]*\\]", "\"activePartyIds\": " + bad[0]);
            Files.writeString(file, t, StandardCharsets.UTF_8);
            DataLoader.LoadedSave r = DataLoader.loadSave(d, dir);
            int n = r.save().activePartyIds().size();
            check(n >= 1 && n <= 4 && r.save().activePartyIds().stream().allMatch(id -> d.character(id) != null
                    && d.character(id).faction() == data.CharacterDef.Faction.PLAYER) && !r.warnings().isEmpty(),
                    "activePartyIds " + bad[1] + " -> 修正成合法隊伍並警告 " + r.save().activePartyIds());
        }

        // 建構子拒絕 0 / 5 / 重複
        boolean zero = false, five = false, dup = false;
        try { base.withActiveParty(List.of()); } catch (DataException e) { zero = true; }
        try { base.withActiveParty(List.of("a", "b", "c", "d", "e")); } catch (DataException e) { five = true; }
        try { base.withActiveParty(List.of("hero", "hero")); } catch (DataException e) { dup = true; }
        check(zero && five && dup, "PlayerSave 拒絕 0 人、5 人、重複角色");

        // 只派上陣角色
        LevelDef l1 = d.level("level_1");
        check(d.createBattle(l1, solo).allies().size() == 1, "createBattle 只部署上陣角色（1 人）");
        check(d.createBattle(l1, base).allies().size() == 2, "全員上陣 -> 2 人");
        data.SandboxConfig sc = d.defaultSandboxConfig();
        check(d.createSandboxBattle(solo, sc).allies().size() == 1, "createSandboxBattle 同樣只部署上陣角色");

        // waves
        LevelDef l4 = d.level("level_4");
        check(l4.waveCount() == 2 && l4.waves().get(0).size() == 2 && l4.waves().get(1).size() == 3, "level_4 解析成 2 波（2 + 3 人）");
        check(l4.enemies().size() == 2 && d.level("level_1").waveCount() == 1, "舊格式 enemies = 1 波；enemies() = 第一波");
        BattleSetup bs = d.createBattle(l4, base);
        check(bs.waveCount() == 2 && bs.enemies().size() == 2 && bs.laterWaves().size() == 1 && bs.laterWaves().get(0).size() == 3,
                "createBattle：第一波在 enemies、後續波次在 laterWaves");
        check(bs.laterWaves().get(0).stream().allMatch(bs.stats()::containsKey), "後續波次敵人都有數值資料");

        String five_ = "{ \"characterId\": \"puppet\", \"name\": \"%s\" }";
        String wave5 = "[" + String.join(", ", "A", "B", "C", "D", "E").replaceAll("(\\w)", "{ \"characterId\": \"puppet\", \"name\": \"$1\" }") + "]";
        String w1 = "\"waves\": [\n        [\n          { \"characterId\": \"puppet\", \"name\": \"木偶A\" },";
        String e1 = loadError(tempData("levels.json", w1, "\"waves\": [" + wave5 + ", [\n          { \"characterId\": \"puppet\", \"name\": \"木偶A\" },"));
        check(e1 != null && e1.contains("1~4"), "某波敵人 5 人 -> 拒絕 -> " + e1);
        String wave4 = wave5.replace(", { \"characterId\": \"puppet\", \"name\": \"E\" }", "");
        String e2 = loadError(tempData("levels.json", w1, "\"waves\": [" + wave4 + ", [\n          { \"characterId\": \"puppet\", \"name\": \"木偶A\" },"));
        check(e2 == null, "某波敵人 4 人 -> 允許 -> " + e2);
        String e3 = loadError(tempData("levels.json", w1, "\"waves\": [[], [\n          { \"characterId\": \"puppet\", \"name\": \"木偶A\" },"));
        check(e3 != null && e3.contains("1~4"), "某波 0 人 -> 拒絕 -> " + e3);
        check(loadError(TEST_DATA) == null, "跨波次同名（木偶A 出現在兩波）合法");
    }

    // ------------------------------------------------------------------
    private static LevelDef level(String id, List<List<String>> groups) {
        return new LevelDef(id, id, groups, List.of(), List.of());
    }

    static void prerequisites() throws IOException {
        checker.section("[關卡前置條件：一對一 / 一對多 / 多對一 / 多對多]");
        Set<String> none = Set.of();
        check(level("x", List.of()).isUnlocked(none), "[] 沒有前置 -> 一開始就解鎖");
        LevelDef oneToOne = level("x", List.of(List.of("a")));
        check(!oneToOne.isUnlocked(none) && oneToOne.isUnlocked(Set.of("a")), "[\"a\"] 一對一");
        LevelDef and = level("x", List.of(List.of("a"), List.of("b")));
        check(!and.isUnlocked(Set.of("a")) && and.isUnlocked(Set.of("a", "b")), "[\"a\",\"b\"] 多對一（且）：兩個都要通關");
        LevelDef or = level("x", List.of(List.of("a", "b")));
        check(!or.isUnlocked(none) && or.isUnlocked(Set.of("b")) && or.isUnlocked(Set.of("a")), "[[\"a\",\"b\"]] 多對一（或）：任一個通關即可");
        LevelDef mixed = level("x", List.of(List.of("a"), List.of("b", "c")));
        check(!mixed.isUnlocked(Set.of("b")) && !mixed.isUnlocked(Set.of("a")) && mixed.isUnlocked(Set.of("a", "c")),
                "[\"a\",[\"b\",\"c\"]]：a 必須通關，且 b、c 至少一個");

        GameData d = DataLoader.load(TEST_DATA);
        PlayerSave fresh = d.newPlayerSave();
        check(d.availableLevels(fresh).stream().map(LevelDef::id).toList().equals(List.of("level_1")), "新存檔只有 level_1 可玩");
        PlayerSave c1 = fresh.withLevelCleared(d.level("level_1"));
        check(d.availableLevels(c1).stream().map(LevelDef::id).toList().equals(List.of("level_1", "level_2", "level_3")),
                "通關 level_1 -> 一對多：level_2、level_3 同時解鎖，level_4 還不行");
        PlayerSave c12 = c1.withLevelCleared(d.level("level_2"));
        check(!d.isLevelUnlocked(d.level("level_4"), c12), "只通關 level_2 -> level_4（需要 2 且 3）仍鎖著");
        check(d.isLevelUnlocked(d.level("level_4"), c12.withLevelCleared(d.level("level_3"))), "level_2 與 level_3 都通關 -> level_4 解鎖");

        // JSON 寫法：混合 AND / OR 的多對多
        Path dir = tempData("levels.json", "\"prerequisites\": [\"level_2\", \"level_3\"]", "\"prerequisites\": [\"level_1\", [\"level_2\", \"level_3\"]]");
        GameData mix = DataLoader.load(dir);
        check(!mix.level("level_4").isUnlocked(Set.of("level_1")) && mix.level("level_4").isUnlocked(Set.of("level_1", "level_3")),
                "從 JSON 讀入的 [\"level_1\", [\"level_2\",\"level_3\"]] 行為正確");
        String bad = loadError(tempData("levels.json", "\"prerequisites\": [\"level_2\", \"level_3\"]", "\"prerequisites\": [[]]"));
        check(bad != null && bad.contains("空"), "空的「擇一」陣列被拒絕 -> " + bad);
        String bad2 = loadError(tempData("levels.json", "\"prerequisites\": [\"level_2\", \"level_3\"]", "\"prerequisites\": [5]"));
        check(bad2 != null && bad2.contains("prerequisites[0]"), "不合法的元素被拒絕 -> " + bad2);
    }

    // ------------------------------------------------------------------
    static void saveAndDeckRules() throws IOException {
        checker.section("[玩家存檔與組牌規則]");
        GameData d = DataLoader.load(TEST_DATA);
        Path dir = Files.createTempDirectory("cb-save");

        DataLoader.LoadedSave none = DataLoader.loadSave(d, dir);
        check(none.warnings().isEmpty() && none.save().clearedLevels().isEmpty(), "沒有存檔檔案 -> 全新存檔、沒有警告");
        check(none.save().unlockedCardIds().size() == 10 && !none.save().unlockedCardIds().contains("swift_stab"),
                "初始已解鎖 10 張（兩位角色預設牌組用到的卡），獎勵卡尚未解鎖");
        check(none.save().decks().get("hero").equals(d.defaultDeck()) && none.save().decks().get("shield").equals(d.defaultDeck()),
                "預設牌組 = 共用預設牌組 defaultDeck");

        PlayerSave won = none.save().withLevelCleared(d.level("level_1"));
        check(none.save().newlyUnlockedBy(d.level("level_1")).cards().equals(List.of("swift_stab")), "通關前可預知新解鎖的卡");
        check(won.clearedLevels().contains("level_1") && won.unlockedCardIds().contains("swift_stab"), "通關 level_1：記錄通關並解鎖 swift_stab");
        check(won.withLevelCleared(d.level("level_1")).clearedLevels().size() == 1, "重複通關不會重複記錄");
        check(won.newlyUnlockedBy(d.level("level_1")).isEmpty(), "已解鎖過的獎勵不再算新解鎖");

        // 組牌規則：已解鎖的卡可自由重複放入，只受 12 張 / 同名 3 張限制
        List<String> deck = new ArrayList<>(d.defaultDeck());
        deck.set(0, "swift_stab");
        deck.set(1, "swift_stab");
        deck.set(2, "swift_stab");
        check(DeckRules.validate(deck, won.unlockedCardIds(), d).isEmpty(), "解鎖後 swift_stab 可一次放 3 張（不限庫存）");
        check(!DeckRules.validate(deck, none.save().unlockedCardIds(), d).isEmpty(), "尚未解鎖的卡不能放入");
        deck.set(3, "swift_stab");
        check(DeckRules.validate(deck, won.unlockedCardIds(), d).stream().anyMatch(p -> p.contains("最多 3 張")), "同名卡第 4 張 -> 違規");
        List<String> eleven = new ArrayList<>(d.defaultDeck());
        eleven.remove(0);
        check(DeckRules.validate(eleven, won.unlockedCardIds(), d).stream().anyMatch(p -> p.contains("12")), "11 張 -> 違規");
        List<String> ghost = new ArrayList<>(d.defaultDeck());
        ghost.set(0, "ghost");
        check(DeckRules.validate(ghost, won.unlockedCardIds(), d).stream().anyMatch(p -> p.contains("不存在")), "不存在的 id -> 違規");

        // 寫檔 / 讀檔 round trip
        List<String> custom = new ArrayList<>(d.defaultDeck());
        custom.set(0, "swift_stab");
        PlayerSave edited = won.withDeck("hero", custom);
        DataLoader.writeSave(edited, dir);
        check(Files.isRegularFile(dir.resolve("player_save.json")) && !Files.exists(dir.resolve("player_save.json.tmp")), "寫入 player_save.json（沒有殘留暫存檔）");
        DataLoader.LoadedSave back = DataLoader.loadSave(d, dir);
        check(back.warnings().isEmpty() && back.save().equals(edited), "讀回的存檔與寫入的完全相同（通關、解鎖、自訂牌組）");
        String text = Files.readString(dir.resolve("player_save.json"), StandardCharsets.UTF_8);
        check(text.contains("\"clearedLevels\": [\"level_1\"]") && text.contains("勇者") == false && text.contains("\"characterId\": \"hero\""),
                "存檔內容是人類可讀、可 diff 的 JSON");

        // 存檔內容有問題：盡量救回來
        Files.writeString(dir.resolve("player_save.json"), text.replace("\"swift_stab\", ", "\"ghost_card\", "), StandardCharsets.UTF_8);
        DataLoader.LoadedSave g = DataLoader.loadSave(d, dir);
        check(g.warnings().stream().anyMatch(w -> w.contains("ghost_card")), "存檔含未知卡牌 -> 忽略並警告");
        check(g.save().decks().get("hero").equals(d.defaultDeck())
                        && g.warnings().stream().anyMatch(w -> w.contains("hero") && w.contains("預設牌組")),
                "牌組因此不合法 -> 該角色改回預設牌組並警告");

        Files.writeString(dir.resolve("player_save.json"), "{ 這不是 JSON", StandardCharsets.UTF_8);
        DataLoader.LoadedSave broken = DataLoader.loadSave(d, dir);
        check(broken.save().clearedLevels().isEmpty() && !broken.warnings().isEmpty()
                        && Files.exists(dir.resolve("player_save.json.broken")),
                "存檔損壞 -> 用全新存檔繼續、原檔備份成 .broken，遊戲不會打不開");

        Path cheat = Files.createTempDirectory("cb-save2");
        Files.writeString(cheat.resolve("player_save.json"), "{\"version\":1,\"clearedLevels\":[\"level_2\",\"level_x\"],\"unlockedCardIds\":[],\"decks\":[]}", StandardCharsets.UTF_8);
        DataLoader.LoadedSave c = DataLoader.loadSave(d, cheat);
        check(c.save().clearedLevels().equals(Set.of("level_2")) && c.save().unlockedCardIds().contains("iron_wall"),
                "通關過的關卡，其獎勵卡一定算已解鎖；未知關卡 id 被忽略");

        // 隨附的預設存檔必須合法
        DataLoader.LoadedSave shipped = DataLoader.loadSave(d, TestEnv.cleanDataDir());
        check(shipped.warnings().isEmpty() && shipped.save().playerName().equals("Player") && shipped.save().clearedLevels().isEmpty(),
                "乾淨環境的初始存檔（暫存資料夾重新建立）合法、沒有任何警告、名稱 Player、沒通關");
    }

    // ------------------------------------------------------------------
    static void playerIdentityAndLeaderboard() throws IOException {
        checker.section("[玩家識別、舊存檔遷移、排行榜、訓練場設定]");
        GameData d = DataLoader.load(TEST_DATA);
        PlayerSave fresh = d.newPlayerSave(new java.util.Random(3));
        check(fresh.playerName().equals("Player") && fresh.playerTag().matches("\\d{4}"), "新存檔：名稱 Player、4 位數 Tag：" + fresh.displayName());
        check(fresh.withName("小明").playerTag().equals(fresh.playerTag()) && fresh.withName("小明").displayName().endsWith("#" + fresh.playerTag()),
                "改名只改 # 前面，Tag 保持不變");
        check(PlayerSave.nameError("a#b") != null && PlayerSave.nameError("") != null && PlayerSave.nameError("x".repeat(13)) != null
                && PlayerSave.nameError("正常名稱") == null, "名稱規則：不可空、不可含 #、最多 12 字");

        // 沒有 playerName / playerTag 的存檔：讀取時補上並寫回，之後 Tag 固定
        Path dir = Files.createTempDirectory("cb-migrate");
        Files.writeString(dir.resolve("player_save.json"), "{ \"version\": 1, \"clearedLevels\": [], \"unlockedCardIds\": [] }", StandardCharsets.UTF_8);
        DataLoader.LoadedSave first = DataLoader.loadSave(d, dir);
        DataLoader.LoadedSave second = DataLoader.loadSave(d, dir);
        check(first.save().playerName().equals("Player") && first.save().playerTag().equals(second.save().playerTag()),
                "舊存檔補上識別碼並寫回，第二次讀取 Tag 相同：" + first.save().displayName());
        check(first.warnings().stream().anyMatch(w -> w.contains("識別碼")) && second.warnings().isEmpty(), "只在遷移那一次提示");
        check(data.TransferCodes.isValid(first.save().transferCode()) && first.save().transferCode().equals(second.save().transferCode()),
                "舊存檔補上固定繼承碼並寫回，第二次讀取相同：" + first.save().transferCode());
        check(data.TransferCodes.isValid(fresh.transferCode()) && fresh.transferCode().matches("CB-[A-Z0-9]{4}-[A-Z0-9]{4}")
                        && fresh.withName("改名").transferCode().equals(fresh.transferCode())
                        && fresh.withLevelCleared(d.level("level_1")).transferCode().equals(fresh.transferCode())
                        && fresh.withDeck("hero", fresh.decks().get("hero")).transferCode().equals(fresh.transferCode()),
                "繼承碼格式 CB-XXXX-XXXX，改名 / 通關 / 存牌組都不會改變它");
        check(!data.TransferCodes.isValid("CB-8F9A-2K7") && !data.TransferCodes.isValid("cb-8f9a-2k7m") && !data.TransferCodes.isValid("CB-0O1I-2K7M")
                && data.TransferCodes.normalize("  cb-8f9a-2k7m ").equals("CB-8F9A-2K7M"), "繼承碼格式驗證與輸入容錯（去空白、轉大寫）");
        check(!data.TransferCodes.ownerId("CB-8F9A-2K7M").contains("8F9A") && data.TransferCodes.ownerId("CB-8F9A-2K7M").length() == 16,
                "排行榜只存繼承碼的雜湊，不存繼承碼本身");
        check(java.util.stream.Stream.generate(() -> d.newPlayerSave().transferCode()).limit(200).distinct().count() == 200, "隨機產生的繼承碼不重複");

        // 排行榜
        Path file = dir.resolve("leaderboard.json");
        LocalLeaderboardHolder.run(d, file);

        // 訓練場設定
        data.SandboxConfig cfg = d.defaultSandboxConfig();
        check(cfg.validate(d).isEmpty() && cfg.deckCardIds().equals(d.character("puppet").deckCardIds()), "預設訓練場設定合法，牌組 = 原木偶牌組");
        check(new data.SandboxConfig(4, 30, 1, 5, 2, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(5, 30, 1, 5, 2, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(0, 30, 1, 5, 2, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(1, 9, 1, 5, 2, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(1, 30, 6, 5, 2, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(1, 30, 1, 5, 4, 1, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(1, 30, 1, 5, 2, 0.7, 1, 1, cfg.deckCardIds()).validate(d).isEmpty()
                && !new data.SandboxConfig(1, 30, 1, 5, 2, 1, 1, 1, List.of()).validate(d).isEmpty(), "數量 / HP / 速度 / 骰數 / 抗性 / 空牌組 的不合法值都被拒絕");
        BattleSetup sb = d.createSandboxBattle(fresh, new data.SandboxConfig(2, 77, 2, 4, 3, 0.5, 1.5, 1.0, List.of("puppet_swing")));
        check(sb.enemies().size() == 2 && sb.enemies().get(0).getMaxHp() == 77 && sb.enemies().get(1).getName().equals("木偶B")
                && sb.enemies().get(0).getResistance(DamageType.SLASH) == 0.5 && sb.enemies().get(0).getSpeedDice().size() == 3
                && sb.allies().size() == 2, "訓練場戰局：自訂的木偶數量 / HP / 速度骰 / 抗性生效，我方用存檔牌組");
    }

    /** Server 端排行榜儲存、Client 端個人紀錄與快取（獨立成一個小類別，避免 DataCheck 本體過長）。 */
    private static final class LocalLeaderboardHolder {
        static void run(GameData d, Path file) throws IOException {
            server.LeaderboardStore lb = new server.LeaderboardStore(file);
            List<data.PartyMember> party = d.partySnapshot(d.newPlayerSave(new java.util.Random(1)));
            check(party.size() == 2 && party.get(0).deckCardIds().size() == 12 && party.get(0).characterId().equals("hero"),
                    "隊伍快照：每位可控角色一份（只有角色 id + 12 張牌組 id）");
            check(lb.query("level_1", 5, "").top().isEmpty(), "空榜單");
            String a1 = "CB-AAAA-2222", a2 = "CB-BBBB-3333", b = "CB-CCCC-4444";
            check(lb.submit(a1, new data.LeaderboardEntry("A", "0001", "level_1", 7, 1, party)) == data.LeaderboardService.SubmitResult.ADDED, "第一次上傳 -> ADDED");
            check(lb.submit(a1, new data.LeaderboardEntry("A", "0001", "level_1", 9, 2, party)) == data.LeaderboardService.SubmitResult.NOT_IMPROVED, "更差的成績不會覆蓋");
            check(lb.submit(a1, new data.LeaderboardEntry("A", "0001", "level_1", 5, 3, party)) == data.LeaderboardService.SubmitResult.IMPROVED, "更好的成績 -> IMPROVED");
            lb.submit(a2, new data.LeaderboardEntry("A", "0002", "level_1", 5, 4, party));         // 同名不同 Tag = 不同玩家，同回合較晚者排後
            lb.submit(b, new data.LeaderboardEntry("B", "0003", "level_1", 3, 5, party));
            data.LeaderboardService.Board board = lb.query("level_1", 10, a2);
            List<data.LeaderboardEntry> top = board.top();
            check(top.size() == 3 && top.get(0).displayName().equals("B#0003") && top.get(1).displayName().equals("A#0001")
                    && top.get(2).displayName().equals("A#0002"), "排序：回合少者在前、同回合先達成者在前、每位玩家只留最佳一筆");
            check(board.myRank() == 3 && board.mine().displayName().equals("A#0002") && lb.query("level_1", 10, "CB-ZZZZ-9999").myRank() == 0,
                    "查詢附帶自己的名次；沒通關的人名次為 0");
            check(top.stream().allMatch(e -> e.ownerId().isEmpty()), "回給 Client 的紀錄不含 ownerId");
            boolean spoof = false;
            try {
                lb.submit("CB-DDDD-5555", new data.LeaderboardEntry("B", "0003", "level_1", 1, 6, party));
            } catch (net.ServerRejectedException e) {
                spoof = e.code().equals("name_taken");
            }
            check(spoof, "別人不能冒用已存在的 Name#Tag 上榜");
            lb.submit(b, new data.LeaderboardEntry("Bee", "0003", "level_2", 8, 7, party));
            check(lb.query("level_1", 10, b).top().get(0).displayName().equals("Bee#0003"), "同一位玩家（同繼承碼）改名後，舊紀錄的顯示名稱一併更新");
            server.LeaderboardStore reloaded = new server.LeaderboardStore(file);
            check(reloaded.query("level_1", 10, b).top().equals(lb.query("level_1", 10, b).top()), "寫入 leaderboard.json 後重新載入內容完全相同");
            Files.writeString(file, "{ 壞掉了", StandardCharsets.UTF_8);
            server.LeaderboardStore broken = new server.LeaderboardStore(file);
            check(broken.query("level_1", 10, "").top().isEmpty() && Files.exists(file.resolveSibling("leaderboard.json.broken")),
                    "排行榜檔案損壞 -> 當作空榜單並另存 .broken，Server 不會起不來");
            Path clean = TestEnv.cleanServerStore(d);
            server.LeaderboardStore seeded = new server.LeaderboardStore(clean.resolve("leaderboard.json"));
            check(seeded.query("level_1", 10, "").top().size() == 2 && seeded.query("level_2", 10, "").top().size() == 1,
                    "乾淨環境的範例榜單可正常載入（level_1 兩筆、level_2 一筆）");
            check(new server.CloudSaveStore(clean.resolve("cloud_saves.json")).size() == 0, "乾淨環境的 cloud_saves.json 可載入（空的）");

            // Client 端：個人紀錄（不去重）與排行榜快取
            Path hf = file.resolveSibling("personal_history.json");
            data.PersonalHistory h = new data.PersonalHistory(hf);
            h.add(a1, "level_1", 7, 100, party, false);
            h.add(a1, "level_1", 5, 200, party, true);
            h.add(a1, "level_1", 5, 300, party, false);
            h.add(a1, "level_1", 9, 400, party, true);
            h.add(b, "level_1", 1, 500, party, true);
            List<data.PersonalHistory.Record> mine = h.forLevel(a1, "level_1");
            check(mine.size() == 4 && mine.get(0).timestamp() == 300 && mine.get(1).timestamp() == 200 && mine.get(2).turns() == 7 && mine.get(3).turns() == 9,
                    "個人紀錄：每次通關都記、不去重；回合少者在前、同回合新的在前；只看得到自己的存檔");
            check(h.unsynced(a1).size() == 2, "未上傳的紀錄可查出（供離線補傳）");
            h.markSynced(mine.get(0).id());
            data.PersonalHistory h2 = new data.PersonalHistory(hf);
            check(h2.size() == 5 && h2.unsynced(a1).size() == 1 && h2.forLevel(a1, "level_1").equals(h.forLevel(a1, "level_1")), "個人紀錄寫檔後重新載入相同");
            Files.writeString(hf, "壞掉", StandardCharsets.UTF_8);
            check(new data.PersonalHistory(hf).size() == 0 && new data.PersonalHistory(hf).getLoadWarning() != null, "個人紀錄檔損壞 -> 當作空的，不崩潰");
            Path cf = file.resolveSibling("leaderboard_cache.json");
            data.LeaderboardCache cache = new data.LeaderboardCache(cf);
            check(cache.get("level_1", a1) == null, "沒有快取 -> null");
            cache.put("level_1", lb.query("level_1", 10, b), b);
            data.LeaderboardCache cache2 = new data.LeaderboardCache(cf);
            data.LeaderboardService.Board cached = cache2.get("level_1", b);
            check(cached != null && cached.top().equals(lb.query("level_1", 10, b).top()) && cached.myRank() == 1 && cached.mine().displayName().equals("Bee#0003"),
                    "排行榜快取寫檔後重讀：前幾名與自己的名次都在");
            check(!Files.exists(SHIPPED_DATA.resolve("leaderboard.json")), "resources/data 已沒有舊的 leaderboard.json");

            // 個人資料類檔案不放進 repo：剛 clone 的專案沒有這些檔案，也要能正常啟動
            Path fresh = Files.createTempDirectory("cb-fresh-client");
            data.PersonalHistory freshHistory = new data.PersonalHistory(fresh.resolve(data.PersonalHistory.FILE_NAME));
            check(freshHistory.size() == 0, "沒有 personal_history.json -> 個人紀錄為空");
            check(freshHistory.getLoadWarning() == null, "沒有 personal_history.json -> 不算錯誤，沒有警告");
            check(new data.LeaderboardCache(fresh.resolve(data.LeaderboardCache.FILE_NAME)).get("level_1", a1) == null,
                    "沒有 leaderboard_cache.json -> 沒有快取");
            DataLoader.LoadedSave created = DataLoader.loadOrCreateSave(d, fresh);
            check(created.warnings().isEmpty(), "沒有 player_save.json -> 建立新存檔，沒有警告");
            check(Files.isRegularFile(fresh.resolve("player_save.json")), "沒有 player_save.json -> 啟動時立刻寫入新存檔");
            check(DataLoader.loadSave(d, fresh).save().transferCode().equals(created.save().transferCode()),
                    "新存檔寫入後再讀取，繼承碼相同（不會每次啟動都換一組）");
            Path freshServer = Files.createTempDirectory("cb-fresh-server");
            check(new server.LeaderboardStore(freshServer.resolve("leaderboard.json")).levels().isEmpty(),
                    "Server 沒有 leaderboard.json -> 榜單為空");
            check(new server.CloudSaveStore(freshServer.resolve("cloud_saves.json")).size() == 0,
                    "Server 沒有 cloud_saves.json -> 沒有雲端存檔");
        }
    }

    private static void writePng(Path file, int w, int h, Color color) throws IOException {
        Files.createDirectories(file.getParent());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ImageIO.write(img, "png", file.toFile());
    }

    static void resourceManager() throws Exception {
        checker.section("[ResourceManager：快取、縮放、優雅降級]");
        Path root = Files.createTempDirectory("cb-img");
        ResourceManager rm = new ResourceManager(root);
        writePng(root.resolve("characters/wide.png"), 200, 100, Color.RED);

        Optional<ImageIcon> a = rm.getIcon("characters/wide.png", 64, 64);
        check(a.isPresent() && a.get().getIconWidth() == 64 && a.get().getIconHeight() == 64, "縮放到指定尺寸 64x64（置中放在畫布上）");
        BufferedImage px = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        a.get().paintIcon(null, px.getGraphics(), 0, 0);
        check(new Color(px.getRGB(32, 32), true).equals(Color.RED) && (px.getRGB(32, 2) >>> 24) == 0,
                "等比例縮放：中央是紅色、上下留白透明（200x100 不會被拉伸變形）");
        Optional<ImageIcon> again = rm.getIcon("characters/wide.png", 64, 64);
        check(again.isPresent() && again.get() == a.get() && rm.cacheSize() == 1, "同路徑同尺寸 -> 享元：回傳同一個 ImageIcon 物件");
        rm.getIcon("characters/wide.png", 32, 32);
        check(rm.cacheSize() == 2, "不同尺寸分開快取");
        check(rm.getIcon("characters\\wide.png".replace('\\', '/'), 64, 64).get() == a.get(), "路徑寫法一致時命中快取");

        check(rm.getIcon("characters/missing.png", 64, 64).isEmpty(), "檔案不存在 -> empty（不丟例外）");
        check(rm.getIcon("", 64, 64).isEmpty() && rm.getIcon(null, 64, 64).isEmpty() && rm.getIcon("   ", 64, 64).isEmpty(), "空白 / null 路徑 -> empty");
        check(rm.getIcon("../../etc/passwd", 64, 64).isEmpty() && rm.getIcon("characters/../../x.png", 64, 64).isEmpty(), "試圖跑出圖片資料夾 -> empty");
        check(rm.getIcon("characters/wide.png", 0, 64).isEmpty(), "尺寸不合法 -> empty");
        Files.writeString(root.resolve("characters/fake.png"), "這不是圖片", StandardCharsets.UTF_8);
        check(rm.getIcon("characters/fake.png", 64, 64).isEmpty(), "副檔名是 png 但內容損壞 -> empty（不崩潰）");

        // 換掉檔案後自動重新載入
        writePng(root.resolve("characters/wide.png"), 200, 100, Color.BLUE);
        Files.setLastModifiedTime(root.resolve("characters/wide.png"), java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        Optional<ImageIcon> reloaded = rm.getIcon("characters/wide.png", 64, 64);
        BufferedImage px2 = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        reloaded.get().paintIcon(null, px2.getGraphics(), 0, 0);
        check(reloaded.get() != a.get() && new Color(px2.getRGB(32, 32), true).equals(Color.BLUE), "圖檔被換掉後，下次取用自動重新載入");

        // CharacterIcon：有圖就畫圖，沒圖維持「[圖示]」線框
        ResourceManager.setInstance(rm);
        try {
            AtomicReference<Boolean> withImage = new AtomicReference<>();
            AtomicReference<Boolean> without = new AtomicReference<>();
            AtomicReference<Integer> centerWith = new AtomicReference<>();
            AtomicReference<Integer> centerWithout = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                CharacterIcon icon = new CharacterIcon();
                icon.setSize(icon.getPreferredSize());
                icon.setIconPath("characters/wide.png");
                withImage.set(icon.hasImage());
                BufferedImage shot = new BufferedImage(icon.getWidth(), icon.getHeight(), BufferedImage.TYPE_INT_ARGB);
                icon.paint(shot.getGraphics());
                centerWith.set(shot.getRGB(icon.getWidth() / 2, icon.getHeight() / 2));

                CharacterIcon placeholder = new CharacterIcon();
                placeholder.setSize(placeholder.getPreferredSize());
                placeholder.setIconPath("characters/not_there.png");
                without.set(placeholder.hasImage());
                BufferedImage shot2 = new BufferedImage(placeholder.getWidth(), placeholder.getHeight(), BufferedImage.TYPE_INT_ARGB);
                placeholder.paint(shot2.getGraphics());
                centerWithout.set(shot2.getRGB(placeholder.getWidth() / 2, placeholder.getHeight() / 2));
                placeholder.setIconPath(null);
            });
            check(withImage.get() && new Color(centerWith.get(), true).equals(Color.BLUE), "CharacterIcon 有圖檔：畫出圖片");
            check(!without.get(), "CharacterIcon 路徑找不到：hasImage=false，維持「[圖示]」佔位，沒有例外");
        } finally {
            ResourceManager.setInstance(null);
        }
    }

    // ------------------------------------------------------------------
    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) {
                out.add(type.cast(c));
            }
            if (c instanceof Container cc) {
                out.addAll(findAll(cc, type));
            }
        }
        return out;
    }

    static void guiIntegration() throws Exception {
        checker.section("[整合：JSON 戰局 -> GUI（狀態 A 角色卡、狀態 D 特寫）的圖示]");
        Path images = Files.createTempDirectory("cb-img2");
        writePng(images.resolve("characters/hero.png"), 80, 80, Color.RED);
        writePng(images.resolve("characters/puppet.png"), 80, 80, Color.GREEN);
        // 盾兵故意不放圖：應該維持佔位
        ResourceManager.setInstance(new ResourceManager(images));

        GameData d = DataLoader.load(TEST_DATA);
        BattleSetup setup = d.createBattle(d.level("level_1"), d.newPlayerSave());
        AtomicReference<GameScreen> screenRef = new AtomicReference<>();
        AtomicReference<GameController> ctrlRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            GameScreen screen = new GameScreen();
            screen.setSize(1180, 880);
            screenRef.set(screen);
            GameController controller = new GameController(screen, r -> { });
            ctrlRef.set(controller);
            controller.startBattle(setup, 21L);
        });
        GameScreen screen = screenRef.get();
        long end = System.currentTimeMillis() + 5000;
        while (!screen.getStateAPanel().getStartAction().isEnabled() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        SwingUtilities.invokeAndWait(() -> { });

        List<CharacterIcon> icons = findAll(screen.getStateAPanel(), CharacterIcon.class);
        long withImage = icons.stream().filter(CharacterIcon::hasImage).count();
        check(icons.size() == 4, "狀態 A 共 4 個角色圖示（勇者、盾兵、木偶A、木偶B）");
        check(withImage == 3, "有放圖檔的角色（勇者 + 兩隻木偶）顯示圖片，沒放圖的盾兵維持佔位  實際有圖: " + withImage);

        // 按下開始交鋒（敵人會對我方骰子單方面攻擊）-> 進入狀態 D，特寫中的圖示也要來自 iconPath
        SwingUtilities.invokeAndWait(ctrlRef.get()::onStartClash);
        end = System.currentTimeMillis() + 5000;
        while (!screen.getVisibleState().equals(GameScreen.STATE_D) && System.currentTimeMillis() < end) {
            Thread.sleep(5);
        }
        Thread.sleep(700);                                  // 等第一組交鋒換場
        List<CharacterIcon> big = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            for (CharacterIcon i : findAll(screen, CharacterIcon.class)) {
                if (i.getPreferredSize().height > 120) {
                    big.add(i);
                }
            }
        });
        check(big.size() == 2, "狀態 D 有左右兩個特寫圖示");
        long bigWithImage = big.stream().filter(CharacterIcon::hasImage).count();
        check(bigWithImage >= 1, "狀態 D 的特寫圖示也透過 ResourceManager 載入（至少有一側顯示圖片）  實際有圖: " + bigWithImage);

        ResourceManager.setInstance(null);
    }
}
