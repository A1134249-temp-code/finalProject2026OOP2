package data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 玩家存檔（不可變）：玩家識別（名稱 + 4 位數 Tag）、固定繼承碼（建檔時產生，永不改變）、已通關關卡、已解鎖卡牌、各可控角色目前的自訂牌組、上陣隊伍（activePartyIds，1~4 人）、
 * 已解鎖的我方角色（unlockedCharacterIds，存檔格式 v2）。
 * 修改一律回傳新物件（withXxx），寫檔由 {@link DataLoader#writeSave} 負責。
 */
public record PlayerSave(String playerName, String playerTag, Set<String> clearedLevels,
                         Set<String> unlockedCardIds, Map<String, List<String>> decks,
                         String transferCode, List<String> activePartyIds, Set<String> unlockedCharacterIds) {

    public static final String DEFAULT_NAME = "Player";
    /** 上陣隊伍人數：最少 1 人、最多 4 人。 */
    public static final int MIN_PARTY = 1, MAX_PARTY = 4;
    public static final int MAX_NAME_LENGTH = 12;

    public PlayerSave {
        if (nameError(playerName) != null) {
            throw new DataException("玩家名稱不合法：" + nameError(playerName));
        }
        if (!isValidTag(playerTag)) {
            throw new DataException("玩家 Tag 必須是 4 位數字：" + playerTag);
        }
        if (!TransferCodes.isValid(transferCode)) {
            throw new DataException("繼承碼格式必須是 CB-XXXX-XXXX：" + transferCode);
        }
        clearedLevels = Collections.unmodifiableSet(new LinkedHashSet<>(clearedLevels));
        unlockedCardIds = Collections.unmodifiableSet(new LinkedHashSet<>(unlockedCardIds));
        Map<String, List<String>> copy = new LinkedHashMap<>();
        decks.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        decks = Collections.unmodifiableMap(copy);
        activePartyIds = List.copyOf(activePartyIds);
        unlockedCharacterIds = Collections.unmodifiableSet(new LinkedHashSet<>(unlockedCharacterIds));
        if (activePartyIds.size() < MIN_PARTY || activePartyIds.size() > MAX_PARTY) {
            throw new DataException("上陣隊伍必須是 " + MIN_PARTY + "~" + MAX_PARTY + " 人（目前 " + activePartyIds.size() + " 人）");
        }
        if (new LinkedHashSet<>(activePartyIds).size() != activePartyIds.size()) {
            throw new DataException("上陣隊伍中有重複的角色：" + activePartyIds);
        }
    }

    // ------------------------------------------------------------------
    // 識別碼
    // ------------------------------------------------------------------
    /** 顯示用的完整識別，例如「Player#4821」。 */
    public String displayName() {
        return playerName + "#" + playerTag;
    }

    public static boolean isValidTag(String tag) {
        return tag != null && tag.matches("\\d{4}");
    }

    /** 隨機的 4 位數 Tag（"0000"~"9999"），用來區分同名玩家。 */
    public static String randomTag(Random random) {
        return String.format("%04d", random.nextInt(10000));
    }

    /** 名稱規則：去除前後空白後 1~12 個字元，不可含 '#' 與控制字元。合法回傳 null，否則回傳原因。 */
    public static String nameError(String name) {
        if (name == null || name.isBlank()) {
            return "名稱不可為空";
        }
        if (!name.equals(name.trim())) {
            return "名稱前後不可有空白";
        }
        if (name.length() > MAX_NAME_LENGTH) {
            return "名稱最多 " + MAX_NAME_LENGTH + " 個字元";
        }
        if (name.indexOf('#') >= 0) {
            return "名稱不可包含 #（# 後面是系統配發的 Tag）";
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) {
                return "名稱不可包含控制字元";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 修改（回傳新物件）
    // ------------------------------------------------------------------
    /** 只改 # 前面的名稱，保留 Tag。 */
    public PlayerSave withName(String newName) {
        return new PlayerSave(newName.trim(), playerTag, clearedLevels, unlockedCardIds, decks, transferCode, activePartyIds, unlockedCharacterIds);
    }

    /**
     * 通關一個關卡：記錄通關，解鎖該關的獎勵卡牌與獎勵角色（新角色的牌組沿用共用預設牌組，
     * 請用 {@link GameData#clearLevel} 讓它一併寫入 decks）。重複通關不會重複記錄。
     */
    public PlayerSave withLevelCleared(LevelDef level) {
        return withLevelCleared(level, null);
    }

    /** defaultDeck 不為 null 時，為這次新解鎖、還沒有牌組的角色寫入它。 */
    public PlayerSave withLevelCleared(LevelDef level, List<String> defaultDeck) {
        Set<String> cleared = new LinkedHashSet<>(clearedLevels);
        cleared.add(level.id());
        Set<String> unlocked = new LinkedHashSet<>(unlockedCardIds);
        unlocked.addAll(level.rewardCardIds());
        Set<String> characters = new LinkedHashSet<>(unlockedCharacterIds);
        characters.addAll(level.rewardCharacterIds());
        Map<String, List<String>> nextDecks = new LinkedHashMap<>(decks);
        List<String> party = new ArrayList<>(activePartyIds);
        if (defaultDeck != null) {
            for (String id : level.rewardCharacterIds()) {
                nextDecks.putIfAbsent(id, defaultDeck);
                // 第一次獲得的角色在隊伍還有空位時自動上陣（否則玩家常忘了去隊伍整備加人，下一關就少一人）
                if (!unlockedCharacterIds.contains(id) && !party.contains(id) && party.size() < MAX_PARTY) {
                    party.add(id);
                }
            }
        }
        return new PlayerSave(playerName, playerTag, cleared, unlocked, nextDecks, transferCode, party, characters);
    }

    /** 這次通關新解鎖的卡牌與角色（用於結算畫面顯示獎勵）。 */
    public record Unlocks(List<String> cards, List<String> characters) {
        public boolean isEmpty() {
            return cards.isEmpty() && characters.isEmpty();
        }
    }

    /** 這次通關新解鎖了哪些卡與角色（用於顯示獎勵）。 */
    public Unlocks newlyUnlockedBy(LevelDef level) {
        List<String> cards = new ArrayList<>();
        for (String id : level.rewardCardIds()) {
            if (!unlockedCardIds.contains(id) && !cards.contains(id)) {
                cards.add(id);
            }
        }
        List<String> characters = new ArrayList<>();
        for (String id : level.rewardCharacterIds()) {
            if (!unlockedCharacterIds.contains(id) && !characters.contains(id)) {
                characters.add(id);
            }
        }
        return new Unlocks(List.copyOf(cards), List.copyOf(characters));
    }

    public boolean isCharacterUnlocked(String characterId) {
        return unlockedCharacterIds.contains(characterId);
    }

    public PlayerSave withDeck(String characterId, List<String> deckCardIds) {
        Map<String, List<String>> next = new LinkedHashMap<>(decks);
        next.put(characterId, deckCardIds);
        return new PlayerSave(playerName, playerTag, clearedLevels, unlockedCardIds, next, transferCode, activePartyIds, unlockedCharacterIds);
    }

    /** 改上陣隊伍（1~4 人、不可重複；角色是否存在由 {@link GameData} / 載入時檢查）。 */
    public PlayerSave withActiveParty(List<String> ids) {
        return new PlayerSave(playerName, playerTag, clearedLevels, unlockedCardIds, decks, transferCode, ids, unlockedCharacterIds);
    }

    public boolean isActive(String characterId) {
        return activePartyIds.contains(characterId);
    }
}
