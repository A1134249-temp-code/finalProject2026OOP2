package data;

import entity.DiceFilter;
import entity.EffectRules;
import entity.EffectScope;
import entity.EffectTarget;
import entity.EffectTrigger;
import entity.TargetKind;

import strategy.DamageType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 從 resources/data/ 讀取 cards.json、characters.json、levels.json（靜態資料），
 * 並讀寫 player_save.json（玩家進度與組牌）。全部使用 Java 標準庫。
 *
 * 靜態資料有任何錯誤（缺欄位、id 對不上、前置條件有環…）都會丟出 {@link DataException}，
 * 訊息中帶有檔名與欄位路徑；玩家存檔則「盡量救回來」：壞掉的部分改用預設值並回報警告，不會讓遊戲打不開。
 */
public final class DataLoader {

    public static final String CARDS_FILE = "cards.json";
    public static final String CHARACTERS_FILE = "characters.json";
    public static final String LEVELS_FILE = "levels.json";
    public static final String SAVE_FILE = "player_save.json";
    public static final int SAVE_VERSION = 2;          // 存檔格式 v2：含 unlockedCharacterIds

    private DataLoader() {
    }

    /** 載入存檔的結果：存檔本身 + 過程中修正過的地方（給人看的警告）。 */
    public record LoadedSave(PlayerSave save, List<String> warnings) {
    }

    // ------------------------------------------------------------------
    // 資料夾位置
    // ------------------------------------------------------------------
    /**
     * Client 的預設資料夾：系統屬性 cardbattle.data > ./resources/data > ../resources/data。
     * 只要在專案根目錄（有 resources 資料夾的那層）執行即可。
     * 只有 Client 端程式（gui、app）可以呼叫；Server 一律使用 server_data/gamedata（由 DependencyCheck 檢查）。
     */
    public static Path defaultClientDataDir() {
        String override = System.getProperty("cardbattle.data");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        Path here = Path.of("resources", "data");
        if (Files.isDirectory(here)) {
            return here;
        }
        Path parent = Path.of("..", "resources", "data");
        if (Files.isDirectory(parent)) {
            return parent;
        }
        return here;                                  // 找不到時回傳預設位置，讓錯誤訊息指出該放哪裡
    }

    // ------------------------------------------------------------------
    // 靜態資料
    // ------------------------------------------------------------------
    public static GameData load(Path dataDir) {
        Object cardsRoot = readJson(dataDir.resolve(CARDS_FILE));
        Object charactersRoot = readJson(dataDir.resolve(CHARACTERS_FILE));
        Object levelsRoot = readJson(dataDir.resolve(LEVELS_FILE));
        return build(cardsRoot, charactersRoot, levelsRoot);
    }

    /**
     * 從記憶體中的文字載入（不碰磁碟）：Server 管理介面的「驗證」用。texts 的鍵是 cards.json / characters.json / levels.json。
     * 驗證規則與 {@link #load(Path)} 完全相同，錯誤訊息一樣以檔名開頭。
     */
    public static GameData loadTexts(java.util.Map<String, String> texts) {
        Object[] roots = new Object[3];
        String[] names = {CARDS_FILE, CHARACTERS_FILE, LEVELS_FILE};
        for (int i = 0; i < names.length; i++) {
            String text = texts.get(names[i]);
            if (text == null) {
                throw new DataException("缺少資料檔：" + names[i]);
            }
            try {
                roots[i] = Json.parse(text);
            } catch (DataException e) {
                throw new DataException(names[i] + "：" + e.getMessage(), e);
            }
        }
        return build(roots[0], roots[1], roots[2]);
    }

    private static GameData build(Object cardsRoot, Object charactersRoot, Object levelsRoot) {
        List<CardDef> cards = parseCards(cardsRoot);
        CharactersFile cf = parseCharacters(charactersRoot);
        List<CharacterDef> characters = cf.characters();
        List<LevelDef> levels = parseLevels(levelsRoot);
        GameData data = new GameData(cards, characters, levels, cf.defaultDeck(),
                cf.starterCards() != null ? cf.starterCards() : List.copyOf(new LinkedHashSet<>(cf.defaultDeck())));
        data.setLoadWarnings(validate(data, cards, characters, levels));
        // 讀檔時順便計算正規化指紋
        java.util.Map<String, String> hashes = new java.util.LinkedHashMap<>();
        hashes.put(CARDS_FILE, DataFingerprint.ofParsed(cardsRoot));
        hashes.put(CHARACTERS_FILE, DataFingerprint.ofParsed(charactersRoot));
        hashes.put(LEVELS_FILE, DataFingerprint.ofParsed(levelsRoot));
        data.setFingerprints(hashes);
        return data;
    }

    private static Object readJson(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new DataException("找不到資料檔：" + file.toAbsolutePath()
                    + "（請在專案根目錄執行，或用 -Dcardbattle.data=資料夾路徑 指定）");
        }
        try {
            return Json.parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (DataException e) {
            throw new DataException(file.getFileName() + "：" + e.getMessage(), e);
        } catch (IOException e) {
            throw new DataException("讀取失敗：" + file.toAbsolutePath() + "（" + e.getMessage() + "）", e);
        }
    }

    private static List<CardDef> parseCards(Object root) {
        Fields top = new Fields(root, CARDS_FILE);
        List<CardDef> out = new ArrayList<>();
        for (Fields f : top.objects("cards")) {
            String id = f.str("id");
            String where = CARDS_FILE + ": 卡牌 \"" + id + "\" 的 ";
            List<CardDef.EffectDef> cardEffects = new ArrayList<>(parseEffects(f, where + "effects", EffectScope.CARD));
            List<CardDef.EffectDef> promoted = new ArrayList<>();       // 舊格式 restore_cost：提升為卡牌層級
            List<CardDef.DiceDef> dice = new ArrayList<>();
            List<Fields> diceFields = f.objects("dice");
            for (int i = 0; i < diceFields.size(); i++) {
                Fields d = diceFields.get(i);
                String dWhere = where + "dice[" + i + "]";
                if (d.has("effectIds") && d.has("effects")) {
                    throw new DataException(dWhere + " 不可同時有 effectIds（舊格式）與 effects（新格式）");
                }
                List<CardDef.EffectDef> effects = new ArrayList<>(parseEffects(d, dWhere + ".effects", EffectScope.DICE));
                List<String> legacyIds = d.strings("effectIds", List.of());
                for (int j = 0; j < legacyIds.size(); j++) {
                    String legacyId = legacyIds.get(j);
                    EffectRegistry.Legacy l = EffectRegistry.legacy(legacyId);
                    if (l == null) {
                        throw new DataException(dWhere + ".effectIds[" + j + "] 未知的特效 id \"" + legacyId
                                + "\"（舊格式只支援：" + EffectRegistry.legacyIds() + "；新效果請改用 effects 欄位）");
                    }
                    CardDef.EffectDef def = new CardDef.EffectDef(l.trigger(), l.actionId(), l.value(),
                            EffectRegistry.defaultTarget(l.actionId()), DiceFilter.ANY);
                    (l.scope() == EffectScope.CARD ? promoted : effects).add(def);
                }
                dice.add(new CardDef.DiceDef(parseType(d, "type"), d.integer("min"), d.integer("max"),
                        effects, d.bool("counter", false)));
            }
            cardEffects.addAll(promoted);
            out.add(new CardDef(id, f.str("name"), f.integer("cost"), f.str("iconPath", ""), cardEffects, dice,
                    f.bool("enemyOnly", false)));
        }
        return out;
    }

    /** 解析一個 effects 陣列（不存在 = 空清單），並套用 EffectRules 的合法性規則。 */
    private static List<CardDef.EffectDef> parseEffects(Fields owner, String where, EffectScope scope) {
        if (!owner.has("effects")) {
            return List.of();
        }
        List<CardDef.EffectDef> out = new ArrayList<>();
        List<Fields> list = owner.objects("effects");
        for (int j = 0; j < list.size(); j++) {
            Fields e = list.get(j);
            String at = where + "[" + j + "]";
            EffectTrigger trigger = parseEnum(EffectTrigger.class, e, "trigger", at, true);
            String actionId = e.str("action");
            if (!EffectRegistry.exists(actionId)) {
                throw new DataException(at + ".action 未知的動作 id \"" + actionId + "\"（可用：" + EffectRegistry.ids() + "）");
            }
            int value = e.integer("value");
            EffectTarget target = parseEnum(EffectTarget.class, e, "target", at, false);
            if (target == null) {
                target = EffectRegistry.defaultTarget(actionId);
            }
            DiceFilter filter = parseEnum(DiceFilter.class, e, "filter", at, false);
            if (filter != null && target.kind() != TargetKind.DICE) {
                throw new DataException(at + ".filter 只能搭配骰子領域的對象（目前對象 " + target + "）");
            }
            CardDef.EffectDef def = new CardDef.EffectDef(trigger, actionId, value, target, filter);
            String[] err = EffectRules.check(scope, EffectRegistry.toSpec(def));
            if (err != null) {
                throw new DataException(at + "." + err[0] + " " + err[1]);
            }
            out.add(def);
        }
        return out;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, Fields f, String key, String at, boolean required) {
        if (!required && !f.has(key)) {
            return null;
        }
        String raw = f.str(key);
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new DataException(at + "." + key + " 不合法的值 \"" + raw + "\"（可用："
                    + java.util.Arrays.toString(type.getEnumConstants()) + "）");
        }
    }

    private static DamageType parseType(Fields f, String key) {
        String raw = f.str(key);
        try {
            return DamageType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new DataException(f.path() + "." + key + " 不合法的屬性 \"" + raw + "\"（可用：SLASH / PIERCE / BLUNT / GUARD / EVADE）");
        }
    }

    /** characters.json 的內容：角色（players 在前、enemies 在後）、共用預設牌組、初始卡池（null = 省略）。 */
    private record CharactersFile(List<CharacterDef> characters, List<String> defaultDeck, List<String> starterCards) {
    }

    /**
     * 格式：{ "defaultDeck": [...], "starterCards": [...], "players": [...], "enemies": [...] }。
     * 我方禁止寫 faction / deckCardIds；敵方 deckCardIds 必填、禁止寫 faction。舊格式（單一 characters 陣列）不自動轉換，直接說明要怎麼改。
     */
    private static CharactersFile parseCharacters(Object root) {
        Fields top = new Fields(root, CHARACTERS_FILE);
        if (top.has("characters")) {
            throw new DataException(CHARACTERS_FILE + " 是舊格式（單一 characters 陣列）：請改成 players（我方，刪除 faction 與 deckCardIds）"
                    + "與 enemies（敵方，刪除 faction），並在最上層加上 defaultDeck（我方共用的預設牌組）與選填的 starterCards");
        }
        if (!top.has("players") || !top.has("enemies") || !top.has("defaultDeck")) {
            throw new DataException(CHARACTERS_FILE + " 缺少必要欄位：players、enemies、defaultDeck 都必須存在");
        }
        List<CharacterDef> out = new ArrayList<>();
        for (Fields f : top.objects("players")) {
            for (String banned : List.of("faction", "deckCardIds")) {
                if (f.has(banned)) {
                    throw new DataException(f.path() + "." + banned + " 我方角色不可以寫這個欄位（陣營由所在陣列決定；"
                            + "我方牌組改用最上層的 defaultDeck）");
                }
            }
            out.add(character(f, CharacterDef.Faction.PLAYER, List.of()));
        }
        for (Fields f : top.objects("enemies")) {
            if (f.has("faction")) {
                throw new DataException(f.path() + ".faction 敵方角色不可以寫這個欄位（陣營由所在陣列決定）");
            }
            out.add(character(f, CharacterDef.Faction.ENEMY, f.strings("deckCardIds")));
        }
        List<String> starter = top.has("starterCards") ? top.strings("starterCards") : null;
        if (starter != null) {
            // starterCards 是卡池，每種卡寫一次；重複通常代表把 defaultDeck（有張數的牌組）貼成了卡池
            Set<String> seen = new HashSet<>();
            for (String id : starter) {
                if (!seen.add(id)) {
                    throw new DataException(CHARACTERS_FILE + " 的 starterCards 有重複的卡牌 \"" + id
                            + "\"（初始卡池每種卡只寫一次；每種卡放幾張是在 defaultDeck 設定）");
                }
            }
        }
        return new CharactersFile(out, top.strings("defaultDeck"), starter);
    }

    private static CharacterDef character(Fields f, CharacterDef.Faction faction, List<String> deck) {
        return new CharacterDef(f.str("id"), f.str("name"), faction, f.integer("hp"),
                f.integer("speedMin"), f.integer("speedMax"), f.integer("diceCount"),
                f.number("slashRes", 1.0), f.number("pierceRes", 1.0), f.number("bluntRes", 1.0),
                f.integer("maxCost", 5), f.integer("startCost", 3), f.integer("costRegen", 2),
                f.str("iconPath", ""), deck);
    }

    private static List<LevelDef> parseLevels(Object root) {
        Fields top = new Fields(root, LEVELS_FILE);
        List<LevelDef> out = new ArrayList<>();
        for (Fields f : top.objects("levels")) {
            List<List<LevelDef.EnemyEntry>> waves = new ArrayList<>();
            if (f.has("waves")) {                           // 多波次：waves = [[第 1 波敵人…], [第 2 波敵人…]]
                List<Object> rawWaves = f.list("waves", List.of());
                for (int i = 0; i < rawWaves.size(); i++) {
                    Fields wave = new Fields(Map.of("enemies", rawWaves.get(i)), f.path() + ".waves[" + i + "]");
                    waves.add(parseEnemies(wave));
                }
            } else {                                        // 單波次（相容舊寫法）：enemies = 第 1 波
                waves.add(parseEnemies(f));
            }
            out.add(new LevelDef(f.str("id"), f.str("name"), parsePrerequisites(f),
                    List.copyOf(waves), f.strings("rewardCardIds", List.of()), f.strings("rewardCharacterIds", List.of())));
        }
        return out;
    }

    private static List<LevelDef.EnemyEntry> parseEnemies(Fields holder) {
        List<LevelDef.EnemyEntry> enemies = new ArrayList<>();
        for (Fields e : holder.objects("enemies")) {
            if (e.has("deckCardIds")) {
                throw new DataException(e.path() + ".deckCardIds 關卡不可以覆寫敵方牌組（第十六階段已移除）："
                        + "請在 characters.json 的 enemies 新增一個敵方角色（例如 puppet_heavy），寫上這副牌組，再改用它的 characterId");
            }
            enemies.add(new LevelDef.EnemyEntry(e.str("characterId"), e.str("name", null)));
        }
        return List.copyOf(enemies);
    }

    /** prerequisites：字串 = 必要條件；內層陣列 = 擇一。整理成「外層 AND、內層 OR」。 */
    private static List<List<String>> parsePrerequisites(Fields level) {
        List<List<String>> groups = new ArrayList<>();
        List<Object> raw = level.list("prerequisites", List.of());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            String where = level.path() + ".prerequisites[" + i + "]";
            if (item instanceof String s) {
                groups.add(List.of(s));
            } else if (item instanceof List<?> any) {
                if (any.isEmpty()) {
                    throw new DataException(where + " 的「擇一」陣列不可以是空的（永遠無法滿足）");
                }
                List<String> ids = new ArrayList<>();
                for (Object o : any) {
                    if (!(o instanceof String s)) {
                        throw new DataException(where + " 裡面只能放關卡 id 字串");
                    }
                    ids.add(s);
                }
                groups.add(List.copyOf(ids));
            } else {
                throw new DataException(where + " 必須是關卡 id 字串，或由關卡 id 組成的陣列（表示擇一）");
            }
        }
        return List.copyOf(groups);
    }

    // ------------------------------------------------------------------
    // 驗證（跨檔案的 id 引用、規則）
    // ------------------------------------------------------------------
    /** 跨檔案驗證；回傳只需警告、不算錯誤的事項（例如沒有被任何地方使用的卡牌）。 */
    private static List<String> validate(GameData data, List<CardDef> cards, List<CharacterDef> characters, List<LevelDef> levels) {
        List<String> warnings = new ArrayList<>();
        requireUnique(cards.stream().map(CardDef::id).toList(), CARDS_FILE + " 的卡牌 id");
        requireUnique(characters.stream().map(CharacterDef::id).toList(), CHARACTERS_FILE + " 的角色 id");
        requireUnique(levels.stream().map(LevelDef::id).toList(), LEVELS_FILE + " 的關卡 id");

        for (CardDef c : cards) {
            String where = CARDS_FILE + ": 卡牌 \"" + c.id() + "\"";
            if (c.name().isBlank()) {
                throw new DataException(where + " 的 name 不可為空");
            }
            if (c.cost() < 0) {
                throw new DataException(where + " 的 cost 不可為負數");
            }
            if (c.dice().isEmpty()) {
                throw new DataException(where + " 至少要有一顆戰鬥骰子");
            }
            for (int i = 0; i < c.dice().size(); i++) {
                CardDef.DiceDef d = c.dice().get(i);
                if (d.min() < 1 || d.max() < d.min()) {
                    throw new DataException(where + ".dice[" + i + "] 點數範圍不合法：" + d.min() + "~" + d.max()
                            + "（需 1 <= min <= max）");
                }
            }
        }

        for (CharacterDef c : characters) {
            String where = CHARACTERS_FILE + ": 角色 \"" + c.id() + "\"";
            if (c.name().isBlank()) {
                throw new DataException(where + " 的 name 不可為空");
            }
            if (c.hp() < 1 || c.diceCount() < 1 || c.speedMin() < 1 || c.speedMax() < c.speedMin()) {
                throw new DataException(where + " 的 hp / diceCount / 速度範圍不合法（需 hp>=1、diceCount>=1、1<=speedMin<=speedMax）");
            }
            if (c.slashRes() < 0 || c.pierceRes() < 0 || c.bluntRes() < 0) {
                throw new DataException(where + " 的抗性倍率不可為負數");
            }
            if (c.faction() == CharacterDef.Faction.ENEMY) {
                if (c.deckCardIds().isEmpty()) {
                    throw new DataException(where + " 的 deckCardIds 不可為空");
                }
                for (String id : c.deckCardIds()) {           // 敵方牌組不受組牌規則限制，可以使用 enemyOnly 卡
                    if (data.card(id) == null) {
                        throw new DataException(where + " 的牌組引用了不存在的卡牌 \"" + id + "\"");
                    }
                }
            }
        }

        // ---- 共用預設牌組與初始卡池 ----
        for (String id : data.starterCardIds()) {
            CardDef card = data.card(id);
            if (card == null) {
                throw new DataException(CHARACTERS_FILE + " 的 starterCards 引用了不存在的卡牌 \"" + id + "\"");
            }
            if (card.enemyOnly()) {
                throw new DataException(CHARACTERS_FILE + " 的 starterCards 不可以放敵方專用卡（enemyOnly）\"" + id + "\"");
            }
        }
        for (String id : data.defaultDeck()) {
            if (data.card(id) != null && data.card(id).enemyOnly()) {
                throw new DataException(CHARACTERS_FILE + " 的 defaultDeck 不可以放敵方專用卡（enemyOnly）\"" + id + "\"");
            }
        }
        List<String> deckProblems = DeckRules.validate(data.defaultDeck(), new HashSet<>(data.starterCardIds()), data);
        if (!deckProblems.isEmpty()) {
            throw new DataException(CHARACTERS_FILE + " 的 defaultDeck 不符合組牌規則（12 張、同名最多 3 張、只能使用 starterCards 裡的卡）："
                    + String.join("；", deckProblems));
        }
        if (data.playerCharacters().isEmpty()) {
            throw new DataException(CHARACTERS_FILE + " 的 players 至少要有一名我方角色");
        }

        for (LevelDef l : levels) {
            String where = LEVELS_FILE + ": 關卡 \"" + l.id() + "\"";
            if (l.waves().isEmpty()) {
                throw new DataException(where + " 至少要有一波敵人");
            }
            for (int w = 0; w < l.waves().size(); w++) {
                List<LevelDef.EnemyEntry> wave = l.waves().get(w);
                String waveWhere = l.waves().size() > 1 ? where + " 第 " + (w + 1) + " 波" : where;
                if (wave.isEmpty() || wave.size() > LevelDef.MAX_ENEMIES_PER_WAVE) {
                    throw new DataException(waveWhere + " 的敵方人數必須是 1~" + LevelDef.MAX_ENEMIES_PER_WAVE + " 人（目前 " + wave.size() + " 人）");
                }
            }
            for (List<LevelDef.EnemyEntry> wave : l.waves()) {
              Set<String> names = new HashSet<>();      // 名稱只需要在「同時在場」的人之間唯一（不同波次可以重複使用）
              characters.stream().filter(c -> c.faction() == CharacterDef.Faction.PLAYER).forEach(c -> names.add(c.name()));
              for (LevelDef.EnemyEntry e : wave) {
                CharacterDef def = data.character(e.characterId());
                if (def == null) {
                    throw new DataException(where + " 引用了不存在的角色 \"" + e.characterId() + "\"");
                }
                if (def.faction() != CharacterDef.Faction.ENEMY) {
                    throw new DataException(where + " 的敵方單位 \"" + e.characterId() + "\" 不是 enemies 裡的角色");
                }
                String shown = e.name() != null ? e.name() : def.name();
                if (!names.add(shown)) {
                    throw new DataException(where + " 的角色名稱 \"" + shown + "\" 重複（同一場戰鬥內名稱必須唯一，請用 name 欄位區分，例如 木偶A / 木偶B）");
                }
              }
            }
            for (String id : l.rewardCardIds()) {
                if (data.card(id) == null) {
                    throw new DataException(where + " 的 rewardCardIds 引用了不存在的卡牌 \"" + id + "\"");
                }
                if (data.card(id).enemyOnly()) {
                    throw new DataException(where + " 的 rewardCardIds 不可以放敵方專用卡（enemyOnly）\"" + id + "\"");
                }
            }
            for (String id : l.rewardCharacterIds()) {
                CharacterDef def = data.character(id);
                if (def == null || def.faction() != CharacterDef.Faction.PLAYER) {
                    throw new DataException(where + " 的 rewardCharacterIds 只能引用 players 裡的角色，\"" + id + "\" 不是");
                }
            }
            for (List<String> group : l.prerequisiteGroups()) {
                for (String id : group) {
                    if (data.level(id) == null) {
                        throw new DataException(where + " 的前置關卡 \"" + id + "\" 不存在");
                    }
                    if (id.equals(l.id())) {
                        throw new DataException(where + " 的前置關卡不可以是自己");
                    }
                }
            }
        }
        checkNoCycle(levels);

        if (data.initialCharacterIds().isEmpty()) {
            throw new DataException(CHARACTERS_FILE + " / " + LEVELS_FILE + "：沒有初始角色（每一名 players 角色都是某個關卡的 rewardCharacterIds），"
                    + "新玩家無法出戰；至少要有 1 名角色不在任何角色獎勵中");
        }
        // 沒有被任何地方用到的卡：只警告（保留給之後的關卡使用）
        Set<String> used = new HashSet<>(data.defaultDeck());
        used.addAll(data.starterCardIds());
        for (LevelDef l : levels) {
            used.addAll(l.rewardCardIds());
        }
        for (CharacterDef c : characters) {
            used.addAll(c.deckCardIds());
        }
        for (CardDef c : cards) {
            if (!used.contains(c.id())) {
                warnings.add(CARDS_FILE + ": 卡牌 \"" + c.id() + "\"（" + c.name() + "）沒有出現在 defaultDeck、starterCards、"
                        + "任何關卡獎勵或敵方牌組中，玩家與敵人目前都拿不到");
            }
        }
        return List.copyOf(warnings);
    }

    private static void requireUnique(List<String> ids, String what) {
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (!seen.add(id)) {
                throw new DataException(what + " 重複：\"" + id + "\"");
            }
        }
    }

    /** 前置關係不可以有環（否則這些關卡永遠無法解鎖）。 */
    private static void checkNoCycle(List<LevelDef> levels) {
        Map<String, LevelDef> byId = new LinkedHashMap<>();
        levels.forEach(l -> byId.put(l.id(), l));
        Set<String> done = new HashSet<>();
        for (LevelDef l : levels) {
            visit(l, byId, done, new LinkedHashSet<>());
        }
    }

    private static void visit(LevelDef level, Map<String, LevelDef> byId, Set<String> done, Set<String> stack) {
        if (done.contains(level.id())) {
            return;
        }
        if (!stack.add(level.id())) {
            throw new DataException(LEVELS_FILE + ": 關卡前置條件形成循環：" + String.join(" -> ", stack) + " -> " + level.id());
        }
        for (List<String> group : level.prerequisiteGroups()) {
            for (String id : group) {
                visit(byId.get(id), byId, done, stack);
            }
        }
        stack.remove(level.id());
        done.add(level.id());
    }

    // ------------------------------------------------------------------
    // 玩家存檔
    // ------------------------------------------------------------------
    /**
     * 啟動遊戲時讀取存檔。和 {@link #loadSave} 相同，但存檔不存在時會立刻寫入新存檔，
     * 讓新玩家的繼承碼與玩家識別碼從第一次啟動就固定下來；否則在第一次寫檔之前，
     * 每次啟動都會得到不同的繼承碼，啟動時的雲端備份也會用一組沒有存下來的碼上傳。
     * 寫入失敗時照常回傳新存檔，並在 warnings 說明。
     */
    public static LoadedSave loadOrCreateSave(GameData data, Path dataDir) {
        boolean existed = Files.isRegularFile(dataDir.resolve(SAVE_FILE));
        LoadedSave loaded = loadSave(data, dataDir);
        if (existed) {
            return loaded;
        }
        List<String> warnings = new ArrayList<>(loaded.warnings());
        try {
            writeSave(loaded.save(), dataDir);
        } catch (DataException e) {
            warnings.add("無法寫入新存檔：" + e.getMessage());
        }
        return new LoadedSave(loaded.save(), warnings);
    }

    /**
     * 讀取存檔。檔案不存在 = 新玩家（預設存檔，不會自動寫檔）；
     * 檔案損壞或內容不合法的部分，改用預設值並放進 warnings。
     */
    public static LoadedSave loadSave(GameData data, Path dataDir) {
        Path file = dataDir.resolve(SAVE_FILE);
        List<String> warnings = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return new LoadedSave(data.newPlayerSave(), warnings);
        }
        Fields root;
        try {
            root = new Fields(Json.parse(Files.readString(file, StandardCharsets.UTF_8)), SAVE_FILE);
        } catch (DataException | IOException e) {
            warnings.add("存檔無法讀取，已改用全新存檔：" + e.getMessage());
            backupBroken(file, warnings);
            return new LoadedSave(data.newPlayerSave(), warnings);
        }

        try {
            PlayerSave save = normalize(data, root, warnings);
            if (root.integer("version", 1) < SAVE_VERSION && root.has("playerTag") && root.has("playerName")
                    && TransferCodes.isValid(root.str("transferCode", ""))) {
                // 存檔格式 v1 -> v2：整理後立刻寫回，存檔才會帶有 unlockedCharacterIds
                try {
                    writeSave(save, dataDir);
                } catch (DataException e) {
                    warnings.add("無法寫回升級後的存檔：" + e.getMessage());
                }
            }
            if (!root.has("playerTag") || !root.has("playerName") || !TransferCodes.isValid(root.str("transferCode", ""))) {
                // 缺少玩家識別碼 / 固定繼承碼的存檔：補上之後立刻寫回，才會固定下來
                try {
                    writeSave(save, dataDir);
                    warnings.add("舊版存檔已補上玩家識別碼 " + save.displayName() + " 與繼承碼 " + save.transferCode());
                } catch (DataException e) {
                    warnings.add("無法寫回補上識別碼的存檔：" + e.getMessage());
                }
            }
            return new LoadedSave(save, warnings);
        } catch (DataException e) {
            warnings.add("存檔內容不合法，已改用全新存檔：" + e.getMessage());
            backupBroken(file, warnings);
            return new LoadedSave(data.newPlayerSave(), warnings);
        }
    }

    /** 檢查用：把一份已整理過的存檔再整理一次（確認整理可以重複執行）。 */
    public static PlayerSave normalizeForCheck(GameData data, PlayerSave save) {
        return normalize(data, new Fields(toMap(save), SAVE_FILE), new ArrayList<>());
    }

    /**
     * 用新的遊戲資料重新整理一份存檔（熱更新後使用）：已解鎖角色 / 卡牌依新資料補發或移除，回傳整理後的存檔與警告。
     */
    public static LoadedSave revalidate(GameData data, PlayerSave save) {
        List<String> warnings = new ArrayList<>();
        PlayerSave fixed = normalize(data, new Fields(toMap(save), SAVE_FILE), warnings);
        return new LoadedSave(fixed, warnings);
    }

    /** 把已解析的存檔內容（存檔檔案或繼承碼都適用）檢查並正規化成 PlayerSave；不合法的部分以預設值取代並記入 warnings。 */
    static PlayerSave normalize(GameData data, Fields root, List<String> warnings) {
        String name = root.str("playerName", PlayerSave.DEFAULT_NAME);
        if (PlayerSave.nameError(name) != null) {
            warnings.add("存檔中的玩家名稱不合法（" + PlayerSave.nameError(name) + "），已改為 " + PlayerSave.DEFAULT_NAME);
            name = PlayerSave.DEFAULT_NAME;
        }
        String tag = root.str("playerTag", "");
        if (!PlayerSave.isValidTag(tag)) {
            tag = PlayerSave.randomTag(new java.util.Random());
        }
        Set<String> cleared = new LinkedHashSet<>();
        for (String id : root.strings("clearedLevels", List.of())) {
            if (data.level(id) == null) {
                warnings.add("存檔中的通關紀錄 \"" + id + "\" 已不存在於 levels.json，已忽略");
            } else {
                cleared.add(id);
            }
        }

        // ---- 存檔整理（存檔格式 v1 遷移與熱更新後重新驗證都走這一步，可以重複執行）----
        // unlockedCharacterIds = (存檔值 ∪ 初始角色 ∪ 已通關關卡的 rewardCharacterIds) ∩ 目前存在的 players
        Set<String> playerIds = new LinkedHashSet<>();
        data.playerCharacters().forEach(c -> playerIds.add(c.id()));
        Set<String> chars = new LinkedHashSet<>();
        for (String id : root.strings("unlockedCharacterIds", List.of())) {
            if (playerIds.contains(id)) {
                chars.add(id);
            } else {
                warnings.add("存檔中已解鎖的角色 \"" + id + "\" 已不存在於 characters.json 的 players，已忽略");
            }
        }
        chars.addAll(data.allowedCharacters(cleared));
        Set<String> unlockedChars = new LinkedHashSet<>();
        for (String id : playerIds) {                       // 依 JSON 順序
            if (chars.contains(id)) {
                unlockedChars.add(id);
            }
        }

        // unlockedCardIds = (存檔值 ∪ starterCards ∪ 已通關關卡的 rewardCardIds) ∩ 玩家拿得到的卡池
        Set<String> obtainable = data.obtainableCardIds();
        Set<String> unlocked = new LinkedHashSet<>(data.allowedCards(cleared));
        for (String id : root.strings("unlockedCardIds", List.of())) {
            if (data.card(id) == null) {
                warnings.add("存檔中已解鎖的卡牌 \"" + id + "\" 已不存在於 cards.json，已忽略");
            } else if (!obtainable.contains(id)) {
                warnings.add("存檔中已解鎖的卡牌 \"" + id + "\" 不是玩家拿得到的卡（不在 starterCards 或任何關卡獎勵中），已移除");
            } else {
                unlocked.add(id);
            }
        }

        Map<String, List<String>> saved = new LinkedHashMap<>();
        if (root.has("decks")) {
            for (Fields d : root.objects("decks")) {
                saved.put(d.str("characterId"), d.strings("deckCardIds"));
            }
        }
        Map<String, List<String>> decks = new LinkedHashMap<>();
        for (String id : unlockedChars) {                  // 只有已解鎖的角色才有牌組
            List<String> deck = saved.get(id);
            if (deck == null) {
                decks.put(id, data.defaultDeck());
                continue;
            }
            List<String> problems = DeckRules.validate(deck, unlocked, data);
            if (problems.isEmpty()) {
                decks.put(id, deck);
            } else {
                warnings.add("角色 \"" + id + "\" 的存檔牌組不合法（" + String.join("；", problems) + "），已改回預設牌組");
                decks.put(id, data.defaultDeck());
            }
        }
        String code = root.str("transferCode", "");
        if (!TransferCodes.isValid(code)) {
            code = TransferCodes.generate(new java.security.SecureRandom());
        }
        return new PlayerSave(name, tag, cleared, unlocked, decks, code,
                parseActiveParty(data, root, unlockedChars, warnings), unlockedChars);
    }

    /**
     * activePartyIds = 存檔值 ∩ 已解鎖角色；舊存檔沒有這個欄位、或結果是空的 -> 取前 4 名已解鎖角色。
     * 不存在 / 未解鎖 / 重複 / 超過 4 人的部分會被修正。
     */
    private static List<String> parseActiveParty(GameData data, Fields root, Set<String> unlockedChars, List<String> warnings) {
        List<String> all = List.copyOf(unlockedChars);
        List<String> fallback = all.subList(0, Math.min(PlayerSave.MAX_PARTY, all.size()));
        if (!root.has("activePartyIds")) {
            return fallback;
        }
        List<String> result = new ArrayList<>();
        for (String id : root.strings("activePartyIds", List.of())) {
            if (!all.contains(id)) {
                warnings.add("存檔的上陣隊伍含有不存在或尚未解鎖的我方角色 \"" + id + "\"，已忽略");
            } else if (result.contains(id)) {
                warnings.add("存檔的上陣隊伍有重複角色 \"" + id + "\"，已忽略");
            } else if (result.size() >= PlayerSave.MAX_PARTY) {
                warnings.add("存檔的上陣隊伍超過 " + PlayerSave.MAX_PARTY + " 人，多出的 \"" + id + "\" 已忽略");
            } else {
                result.add(id);
            }
        }
        if (result.isEmpty()) {
            warnings.add("存檔的上陣隊伍是空的，已改回預設隊伍");
            return fallback;
        }
        return result;
    }

    private static void backupBroken(Path file, List<String> warnings) {
        Path backup = FileUtil.moveAside(file);         // 備份失敗不影響遊戲
        if (backup != null) {
            warnings.add("原存檔已另存為 " + backup.getFileName());
        }
    }

    /** 存檔的 JSON 結構（player_save.json 與雲端存檔共用）。 */
    public static Map<String, Object> toMap(PlayerSave save) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", (long) SAVE_VERSION);
        root.put("playerName", save.playerName());
        root.put("playerTag", save.playerTag());
        root.put("transferCode", save.transferCode());
        root.put("clearedLevels", new ArrayList<Object>(save.clearedLevels()));
        root.put("unlockedCardIds", new ArrayList<Object>(save.unlockedCardIds()));
        List<Object> decks = new ArrayList<>();
        save.decks().forEach((characterId, ids) -> {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("characterId", characterId);
            d.put("deckCardIds", new ArrayList<Object>(ids));
            decks.add(d);
        });
        root.put("decks", decks);
        root.put("activePartyIds", new ArrayList<Object>(save.activePartyIds()));
        root.put("unlockedCharacterIds", new ArrayList<Object>(save.unlockedCharacterIds()));

        return root;
    }

    /** 寫入存檔：先寫暫存檔再取代，避免寫到一半當機把存檔弄壞。 */
    public static void writeSave(PlayerSave save, Path dataDir) {
        Map<String, Object> root = toMap(save);

        Path file = dataDir.resolve(SAVE_FILE);
        Path temp = dataDir.resolve(SAVE_FILE + ".tmp");
        try {
            Files.createDirectories(dataDir);
            Files.writeString(temp, Json.write(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new DataException("寫入存檔失敗：" + file.toAbsolutePath() + "（" + e.getMessage() + "）", e);
        }
    }
}
