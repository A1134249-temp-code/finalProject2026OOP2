package data;

import entity.Card;
import entity.CharacterStats;
import entity.CombatDice;
import entity.EffectSpec;
import entity.DummyEnemy;
import entity.GameCharacter;
import entity.Player;
import strategy.DiceStrategy;
import strategy.DiceStrategies;
import strategy.DamageType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 遊戲的靜態資料全集（cards / characters / levels），由 {@link DataLoader} 從 JSON 讀入。
 * 同時負責把「資料定義」組裝成 Model 的真實物件（Card、Player、DummyEnemy），所以 GUI 與 Console 入口都不必知道 JSON。
 */
public final class GameData {

    private final Map<String, CardDef> cards;
    private final Map<String, CharacterDef> characters;
    private final Map<String, LevelDef> levels;

    private Map<String, String> fileFingerprints = Map.of();
    private String fingerprint = "";

    /** 由 DataLoader 在載入完成時設定一次。 */
    void setFingerprints(Map<String, String> fileHashes) {
        this.fileFingerprints = java.util.Collections.unmodifiableMap(DataFingerprint.ordered(fileHashes));
        this.fingerprint = DataFingerprint.overall(fileHashes);
    }

    /** 整體指紋（64 位十六進位）：重播的 dataVersion、伺服器的資料版本都用它。 */
    public String fingerprint() {
        return fingerprint;
    }

    /** 各檔指紋（cards / characters / levels 的固定順序）。 */
    public Map<String, String> fileFingerprints() {
        return fileFingerprints;
    }

    private final List<String> defaultDeck;
    private final List<String> starterCards;
    private List<String> loadWarnings = List.of();

    GameData(List<CardDef> cards, List<CharacterDef> characters, List<LevelDef> levels,
             List<String> defaultDeck, List<String> starterCards) {
        this.cards = index(cards, CardDef::id);
        this.characters = index(characters, CharacterDef::id);
        this.levels = index(levels, LevelDef::id);
        this.defaultDeck = List.copyOf(defaultDeck);
        this.starterCards = List.copyOf(new LinkedHashSet<>(starterCards));
    }

    void setLoadWarnings(List<String> warnings) {
        this.loadWarnings = List.copyOf(warnings);
    }

    /** 載入時只需警告、不算錯誤的事項（例如沒有被任何地方使用的卡牌）。Client 印到 stderr，Server 管理介面列出。 */
    public List<String> loadWarnings() {
        return loadWarnings;
    }

    /** 我方角色沒有自訂牌組時使用的共用預設牌組。 */
    public List<String> defaultDeck() {
        return defaultDeck;
    }

    private static <T> Map<String, T> index(List<T> items, java.util.function.Function<T, String> idOf) {
        Map<String, T> map = new LinkedHashMap<>();
        for (T item : items) {
            map.put(idOf.apply(item), item);
        }
        return java.util.Collections.unmodifiableMap(map);
    }

    // ------------------------------------------------------------------
    // 查詢
    // ------------------------------------------------------------------
    public CardDef card(String id) {
        return cards.get(id);
    }

    public CharacterDef character(String id) {
        return characters.get(id);
    }

    public LevelDef level(String id) {
        return levels.get(id);
    }

    public Collection<CardDef> cards() {
        return cards.values();
    }

    public Collection<CharacterDef> characters() {
        return characters.values();
    }

    /** 依 JSON 中的順序。 */
    public List<LevelDef> levels() {
        return List.copyOf(levels.values());
    }

    /** 我方可控角色（依 JSON 中的順序；包含尚未解鎖的）。 */
    public List<CharacterDef> playerCharacters() {
        return characters.values().stream().filter(c -> c.faction() == CharacterDef.Faction.PLAYER).toList();
    }

    /** 敵方角色（依 JSON 中的順序）。 */
    public List<CharacterDef> enemyCharacters() {
        return characters.values().stream().filter(c -> c.faction() == CharacterDef.Faction.ENEMY).toList();
    }

    /** 這份存檔已解鎖的我方角色（依 JSON 中的順序）。 */
    public List<CharacterDef> unlockedPlayers(PlayerSave save) {
        return playerCharacters().stream().filter(c -> save.unlockedCharacterIds().contains(c.id())).toList();
    }

    /** 第一個把這名角色當作獎勵的關卡（初始角色回傳 null）。 */
    public LevelDef rewardLevelOf(String characterId) {
        for (LevelDef l : levels.values()) {
            if (l.rewardCharacterIds().contains(characterId)) {
                return l;
            }
        }
        return null;
    }

    /** 初始角色：沒有出現在任何關卡 rewardCharacterIds 中的我方角色。 */
    public Set<String> initialCharacterIds() {
        Set<String> rewarded = new java.util.HashSet<>();
        for (LevelDef l : levels.values()) {
            rewarded.addAll(l.rewardCharacterIds());
        }
        Set<String> out = new LinkedHashSet<>();
        for (CharacterDef c : playerCharacters()) {
            if (!rewarded.contains(c.id())) {
                out.add(c.id());
            }
        }
        return out;
    }

    /** 玩家拿得到的卡池 = starterCards ∪ 所有關卡的 rewardCardIds。 */
    public Set<String> obtainableCardIds() {
        Set<String> out = new LinkedHashSet<>(starterCards);
        for (LevelDef l : levels.values()) {
            out.addAll(l.rewardCardIds());
        }
        return out;
    }

    /** 某一組已通關關卡可以使用的角色 = 初始角色 ∪ 這些關卡的角色獎勵（伺服器進度驗證也用它）。 */
    public Set<String> allowedCharacters(Collection<String> clearedLevelIds) {
        Set<String> out = new LinkedHashSet<>(initialCharacterIds());
        for (String id : clearedLevelIds) {
            LevelDef l = levels.get(id);
            if (l != null) {
                out.addAll(l.rewardCharacterIds());
            }
        }
        return out;
    }

    /** 某一組已通關關卡可以使用的卡 = starterCards ∪ 這些關卡的卡牌獎勵。 */
    public Set<String> allowedCards(Collection<String> clearedLevelIds) {
        Set<String> out = new LinkedHashSet<>(starterCards);
        for (String id : clearedLevelIds) {
            LevelDef l = levels.get(id);
            if (l != null) {
                out.addAll(l.rewardCardIds());
            }
        }
        return out;
    }

    /** 通關一個關卡（含角色獎勵；新角色的牌組 = 共用預設牌組）。 */
    public PlayerSave clearLevel(PlayerSave save, LevelDef level) {
        return save.withLevelCleared(level, defaultDeck);
    }

    // ------------------------------------------------------------------
    // 存檔相關
    // ------------------------------------------------------------------
    /** 全新玩家的存檔：沒通關任何關卡；已解鎖 = 各可控角色預設牌組用到的卡；牌組 = 各角色的預設牌組。 */
    public PlayerSave newPlayerSave() {
        return newPlayerSave(new java.security.SecureRandom());
    }

    /** 全新存檔（名稱 Player、隨機 4 位數 Tag）。只有初始角色已解鎖，牌組都是共用預設牌組。傳入 Random 方便測試。 */
    public PlayerSave newPlayerSave(java.util.Random random) {
        Set<String> unlockedChars = initialCharacterIds();
        Map<String, List<String>> decks = new LinkedHashMap<>();
        for (String id : unlockedChars) {
            decks.put(id, defaultDeck);
        }
        List<String> party = unlockedChars.stream().limit(PlayerSave.MAX_PARTY).toList();
        return new PlayerSave(PlayerSave.DEFAULT_NAME, PlayerSave.randomTag(random), Set.of(), starterCardIds(), decks,
                TransferCodes.generate(random), party, unlockedChars);
    }

    /** 初始卡池（characters.json 的 starterCards；省略時 = defaultDeck 用到的卡）。這些卡永遠視為已解鎖。 */
    public Set<String> starterCardIds() {
        return new LinkedHashSet<>(starterCards);
    }

    /** 關卡目前是否可以挑戰（前置條件已滿足）。 */
    public boolean isLevelUnlocked(LevelDef level, PlayerSave save) {
        return level.isUnlocked(save.clearedLevels());
    }

    /** 目前可以挑戰的關卡（含已通關、可重打的）。 */
    public List<LevelDef> availableLevels(PlayerSave save) {
        return levels.values().stream().filter(l -> isLevelUnlocked(l, save)).toList();
    }

    // ------------------------------------------------------------------
    // 組裝 Model 物件
    // ------------------------------------------------------------------
    public Card createCard(String id) {
        CardDef def = cards.get(id);
        if (def == null) {
            throw new DataException("不存在的卡牌 id：" + id);
        }
        List<CombatDice> dice = new ArrayList<>();
        for (CardDef.DiceDef d : def.dice()) {
            DiceStrategy strategy = DiceStrategies.of(d.type());
            List<EffectSpec> effects = new ArrayList<>();
            for (CardDef.EffectDef e : d.effects()) {
                effects.add(EffectRegistry.toSpec(e));
            }
            dice.add(new CombatDice(d.min(), d.max(), strategy, effects, d.counter()));
        }
        List<EffectSpec> cardEffects = new ArrayList<>();
        for (CardDef.EffectDef e : def.effects()) {
            cardEffects.add(EffectRegistry.toSpec(e));
        }
        return new Card(def.id(), def.name(), def.cost(), dice, cardEffects);
    }

    /** 依 id 清單產生牌組（每個位置都是獨立的 Card 個體）。 */
    public List<Card> createDeck(List<String> cardIds) {
        List<Card> deck = new ArrayList<>();
        for (String id : cardIds) {
            deck.add(createCard(id));
        }
        return deck;
    }

    /** 存檔中「出戰」的我方角色（依 activePartyIds 的順序；不存在或未解鎖的 id 會被略過，若因此為空則取前幾名已解鎖角色）。 */
    public List<CharacterDef> activeParty(PlayerSave save) {
        List<CharacterDef> party = new ArrayList<>();
        for (String id : save.activePartyIds()) {
            CharacterDef def = characters.get(id);
            if (def != null && def.faction() == CharacterDef.Faction.PLAYER && save.isCharacterUnlocked(id) && !party.contains(def)) {
                party.add(def);
            }
        }
        return party.isEmpty() ? unlockedPlayers(save).stream().limit(PlayerSave.MAX_PARTY).toList() : party;
    }

    /** 這名我方角色在這份存檔中的牌組（沒有自訂牌組時 = 共用預設牌組）。 */
    public List<String> deckOf(PlayerSave save, String characterId) {
        return save.decks().getOrDefault(characterId, defaultDeck);
    }

    /** 依角色定義產生角色：我方 = Player，敵方 = DummyEnemy（AI）；抗性取自資料。 */
    public GameCharacter createCharacter(CharacterDef def, String displayName, List<String> deckCardIds) {
        CharacterStats stats = def.toStats();
        GameCharacter c = def.faction() == CharacterDef.Faction.PLAYER
                ? new Player(displayName, stats) : new DummyEnemy(displayName, stats);
        for (DamageType t : DamageType.values()) {
            if (!t.isDefense()) {
                c.setResistance(t, def.resistance(t));
            }
        }
        c.setDeck(createDeck(deckCardIds));
        return c;
    }

    /** 組出某關卡的戰鬥：我方 = 存檔目前出戰隊伍的快照（見 {@link #createBattle(LevelDef, List)}）。 */
    public BattleSetup createBattle(LevelDef level, PlayerSave save) {
        return createBattle(level, partySnapshot(save));
    }

    /**
     * 組出某關卡的戰鬥（Client 與 Server 共用的唯一建立路徑，重播的結果才會一致）。
     * 我方 = 隊伍快照（角色 id + 牌組，依快照順序）、敵方 = 關卡的出戰陣容。
     * Client 開戰時先拍快照、再用快照建立戰鬥，這份快照就是上傳的那份；Server 重播時用同一份快照重建，隊伍順序與牌組完全一致。
     */
    public BattleSetup createBattle(LevelDef level, List<PartyMember> party) {
        List<GameCharacter> allies = new ArrayList<>();
        List<GameCharacter> enemies = new ArrayList<>();
        Map<GameCharacter, CharacterStats> stats = new HashMap<>();
        Map<GameCharacter, String> icons = new HashMap<>();

        addAllies(party, allies, stats, icons);
        List<List<GameCharacter>> waves = new ArrayList<>();
        for (List<LevelDef.EnemyEntry> waveDef : level.waves()) {
            List<GameCharacter> wave = new ArrayList<>();
            for (LevelDef.EnemyEntry entry : waveDef) {
                CharacterDef def = characters.get(entry.characterId());
                GameCharacter c = createCharacter(def, entry.name(), def.deckCardIds());     // 敵方牌組只寫在角色上
                wave.add(c);
                stats.put(c, def.toStats());
                icons.put(c, def.iconPath());
            }
            waves.add(wave);
        }
        enemies.addAll(waves.get(0));
        return new BattleSetup(level.id(), level.name(), allies, enemies, stats, icons, List.copyOf(waves.subList(1, waves.size())));
    }

    private void addAllies(List<PartyMember> party, List<GameCharacter> allies, Map<GameCharacter, CharacterStats> stats,
                           Map<GameCharacter, String> icons) {
        if (party.isEmpty()) {
            throw new DataException("出戰隊伍是空的");
        }
        for (PartyMember m : party) {
            CharacterDef def = characters.get(m.characterId());
            if (def == null || def.faction() != CharacterDef.Faction.PLAYER) {
                throw new DataException("出戰隊伍中有不存在或不可控的角色：" + m.characterId());
            }
            GameCharacter c = createCharacter(def, def.name(), m.deckCardIds());
            allies.add(c);
            stats.put(c, def.toStats());
            icons.put(c, def.iconPath());
        }
    }

    // ------------------------------------------------------------------
    // 木偶訓練場
    // ------------------------------------------------------------------
    /** 訓練場使用的木偶模板：優先用 id 為 "puppet" 的角色，否則取第一個 ENEMY 角色。 */
    public CharacterDef puppetTemplate() {
        CharacterDef def = characters.get("puppet");
        if (def != null && def.faction() == CharacterDef.Faction.ENEMY) {
            return def;
        }
        return characters.values().stream().filter(c -> c.faction() == CharacterDef.Faction.ENEMY).findFirst()
                .orElseThrow(() -> new DataException("characters.json 裡沒有任何 ENEMY 角色，無法建立木偶訓練場"));
    }

    /** 訓練場的預設設定 = 木偶模板的原始數值與原本的木偶牌組。 */
    public SandboxConfig defaultSandboxConfig() {
        CharacterDef t = puppetTemplate();
        return new SandboxConfig(2, t.hp(), t.speedMin(), t.speedMax(), t.diceCount(),
                t.slashRes(), t.pierceRes(), t.bluntRes(), t.deckCardIds());
    }

    /** 我方 = 存檔牌組的可控角色；敵方 = 依自訂設定產生的木偶。不會讀寫存檔。 */
    public BattleSetup createSandboxBattle(PlayerSave save, SandboxConfig config) {
        List<String> problems = config.validate(this);
        if (!problems.isEmpty()) {
            throw new DataException("木偶訓練場設定不合法：" + String.join("；", problems));
        }
        List<GameCharacter> allies = new ArrayList<>();
        List<GameCharacter> enemies = new ArrayList<>();
        Map<GameCharacter, CharacterStats> stats = new HashMap<>();
        Map<GameCharacter, String> icons = new HashMap<>();
        addAllies(partySnapshot(save), allies, stats, icons);

        CharacterDef t = puppetTemplate();
        CharacterDef custom = new CharacterDef(t.id(), t.name(), t.faction(), config.hp(), config.speedMin(), config.speedMax(),
                config.diceCount(), config.slashRes(), config.pierceRes(), config.bluntRes(),
                t.maxCost(), t.startCost(), t.costRegen(), t.iconPath(), config.deckCardIds());
        for (int i = 0; i < config.puppetCount(); i++) {
            GameCharacter c = createCharacter(custom, t.name() + (char) ('A' + i), config.deckCardIds());
            enemies.add(c);
            stats.put(c, custom.toStats());
            icons.put(c, custom.iconPath());
        }
        return new BattleSetup("sandbox", "木偶訓練場", allies, enemies, stats, icons);
    }

    // ------------------------------------------------------------------
    // 排行榜用的隊伍快照
    // ------------------------------------------------------------------
    /** 以存檔目前的牌組，為每位我方可控角色拍下一份快照（角色 id + 12 張牌組 id）。 */
    public List<PartyMember> partySnapshot(PlayerSave save) {
        List<PartyMember> party = new ArrayList<>();
        for (CharacterDef def : activeParty(save)) {
            party.add(new PartyMember(def.id(), deckOf(save, def.id())));
        }
        return party;
    }
}
