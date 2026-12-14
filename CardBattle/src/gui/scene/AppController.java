package gui.scene;

import battle.BattleResult;
import battle.Replay;
import net.DataIntegrity;
import data.CharacterDef;
import data.BattleSetup;
import data.DataException;
import data.DataLoader;
import data.DeckRules;
import data.GameData;
import data.GameVersion;
import data.LevelDef;
import data.PartyMember;
import data.PlayerSave;
import data.SandboxConfig;
import data.PersonalHistory;
import data.TransferCodes;
import net.OnlineService;
import net.ServerRejectedException;
import gui.controller.GameController;
import gui.view.GameScreen;

import javax.swing.SwingUtilities;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 場景 / 遊戲流程控制器：持有資料、存檔、網路服務（OnlineService）、訓練場設定，負責場景切換、戰鬥的建立與丟棄、結算流程。
 * 各場景只負責顯示與收集操作，所有「會改存檔」的事都經過這裡，存檔檔案與畫面因此永遠一致。
 * 所有方法都在 EDT 呼叫。
 */
public class AppController {

    private final AppRoot root;
    private GameData data;                              // 熱更新時整份替換（applyNewData）
    private final Path dataDir;
    private final OnlineService online;

    private PlayerSave save;
    private SandboxConfig sandbox;
    private String deckOrigin = AppRoot.MAIN;
    private String deckFocus;
    private LevelDef partyLevel;                         // 戰前編隊對應的關卡；null = 木偶訓練場
    private Consumer<String> clipboard = AppController::systemClipboard;
    private LongSupplier seeds = System::nanoTime;
    private Runnable exitAction = () -> System.exit(0);

    // 戰鬥現場
    private GameController battle;
    private LevelDef battleLevel;                       // null = 木偶訓練場或新手教學
    private boolean tutorial;                           // 目前（或上一場）戰鬥是新手教學
    private TutorialGuide tutorialGuide;
    private List<PartyMember> battleParty = List.of();
    private final List<GameController> retired = new ArrayList<>();    // 檢查用：被丟棄的舊戰鬥

    // 熱更新
    private GameData pendingData;                       // 不是安全時機時先記下，回到主畫面 / 選關畫面再套用
    private List<String> pendingWarnings = List.of();
    private boolean pendingModifiedPrompt;              // 本機資料被修改過，等安全時機再詢問
    private int dataReloads;                            // 檢查用：熱重載次數

    public AppController(AppRoot root, GameData data, Path dataDir, PlayerSave save, OnlineService online) {
        this.root = root;
        this.data = data;
        this.dataDir = dataDir;
        this.save = save;
        this.online = online;
        this.sandbox = data.defaultSandboxConfig();
    }

    // ------------------------------------------------------------------
    // 存取
    // ------------------------------------------------------------------
    public AppRoot root() { return root; }
    public GameData data() { return data; }
    public PlayerSave save() { return save; }
    public OnlineService online() { return online; }
    public SandboxConfig sandbox() { return sandbox; }
    public void setSandbox(SandboxConfig config) { this.sandbox = config; }
    public GameController battle() { return battle; }
    public LevelDef battleLevel() { return battleLevel; }
    public List<GameController> retiredBattles() { return retired; }
    public void setClipboard(Consumer<String> clipboard) { this.clipboard = clipboard; }
    public void setSeeds(LongSupplier seeds) { this.seeds = seeds; }
    public void setExitAction(Runnable exit) { this.exitAction = exit; }

    private static void systemClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    // ------------------------------------------------------------------
    // 場景切換
    // ------------------------------------------------------------------
    public void showMainMenu() { leaveBattle(); root.show(AppRoot.MAIN); afterSafeScene(); }
    /** 進入隊伍整備（預設從主畫面來；返回時回到來源場景）。 */
    public void showDeckBuild() { showDeckBuild(AppRoot.MAIN); }

    public void showDeckBuild(String origin) {
        deckOrigin = origin;
        root.show(AppRoot.DECK);
    }

    /** 隊伍整備的「← 返回」：回到進來的場景（主畫面 / 選關 / 戰前編隊）。 */
    public void leaveDeckBuild() {
        String origin = deckOrigin;
        deckOrigin = AppRoot.MAIN;
        root.show(origin);
    }

    /** 整備畫面開啟時要選中的角色（用完即清除）。 */
    public String takeDeckFocus() {
        String id = deckFocus;
        deckFocus = null;
        return id;
    }

    /** 戰前編隊 → 直接編輯某角色的牌組，編輯完按返回會回到戰前編隊。 */
    public void editDeckFromParty(String characterId) {
        deckFocus = characterId;
        showDeckBuild(AppRoot.PARTY);
    }

    /** 戰前編隊：level = null 代表木偶訓練場。關卡尚未解鎖時不進入。 */
    public void showPartySetup(LevelDef level) {
        if (level != null && !data.isLevelUnlocked(level, save)) {
            showMessage("關卡尚未解鎖", "需要先通關前置關卡。");
            return;
        }
        partyLevel = level;
        root.show(AppRoot.PARTY);
    }

    public LevelDef partyLevel() { return partyLevel; }

    /** 戰前編隊的「← 返回」：回到選關或訓練場設定。 */
    public void leavePartySetup() {
        if (partyLevel != null) {
            showLevelSelect();
        } else {
            showSandboxSetup();
        }
    }

    /** 戰前編隊的「進入戰鬥」。 */
    public void startFromParty() {
        if (partyLevel != null) {
            startLevel(partyLevel);
        } else {
            startSandbox();
        }
    }
    public void showSandboxSetup() { leaveBattle(); root.show(AppRoot.SANDBOX); }
    public void showLevelSelect() { leaveBattle(); root.show(AppRoot.LEVELS); afterSafeScene(); }
    public void exitGame() { leaveBattle(); exitAction.run(); }

    // ------------------------------------------------------------------
    // 存檔相關操作（每次都立刻寫本機檔，並在背景同步到雲端）
    // ------------------------------------------------------------------
    /** 修改名稱（# 後面的 Tag 不變）。名稱不合法時回傳原因，成功回傳 null。 */
    public String rename(String newName) {
        String name = newName == null ? "" : newName.trim();
        String problem = PlayerSave.nameError(name);
        if (problem != null) {
            return problem;
        }
        return persist(save.withName(name));
    }

    /** 寫本機存檔 → 成功後在背景備份到 Server。失敗回傳原因（存檔不變），成功回傳 null。 */
    private String persist(PlayerSave updated) {
        try {
            DataLoader.writeSave(updated, dataDir);
        } catch (DataException e) {
            return e.getMessage();
        }
        save = updated;
        online.backupSave(updated);
        return null;
    }

    /** 儲存某角色的牌組。不合法或寫檔失敗回傳原因，成功回傳 null。 */
    public String saveDeck(String characterId, List<String> deck) {
        List<String> problems = DeckRules.validate(deck, save.unlockedCardIds(), data);
        if (!problems.isEmpty()) {
            return String.join("；", problems);
        }
        return persist(save.withDeck(characterId, deck));
    }

    /** 設定上陣隊伍（1~4 人、不可重複、必須是我方可控角色）。不合法或寫檔失敗回傳原因，成功回傳 null。 */
    public String saveActiveParty(List<String> ids) {
        if (ids.size() < PlayerSave.MIN_PARTY || ids.size() > PlayerSave.MAX_PARTY) {
            return "上陣人數必須是 " + PlayerSave.MIN_PARTY + "~" + PlayerSave.MAX_PARTY + " 人";
        }
        for (String id : ids) {
            var def = data.character(id);
            if (def == null || def.faction() != CharacterDef.Faction.PLAYER) {
                return "不是我方可控角色：" + id;
            }
            if (!save.isCharacterUnlocked(id)) {
                return def.name() + " 尚未解鎖";
            }
        }
        return persist(save.withActiveParty(ids));
    }

    /** 固定繼承碼（建檔時產生，永不改變）。 */
    public String transferCode() {
        return save.transferCode();
    }

    /** 複製繼承碼到系統剪貼簿；回傳給玩家看的簡短回饋文字。 */
    public String copyTransferCode() {
        try {
            clipboard.accept(transferCode());
            return "已複製繼承碼";
        } catch (Exception e) {              // 無剪貼簿環境（HeadlessException 等）
            return "複製失敗：" + e.getMessage();
        }
    }

    /**
     * 輸入繼承碼：在背景向 Server 取回這組繼承碼的最新存檔，覆蓋本機 player_save.json 並更新畫面。
     * done 在事件執行緒呼叫：null = 成功，否則是錯誤訊息（目前存檔完全不動）。
     */
    public void importTransferCode(String input, Consumer<String> done) {
        String code = TransferCodes.normalize(input);
        if (!TransferCodes.isValid(code)) {
            done.accept("繼承碼格式不正確（應為 CB-XXXX-XXXX）");
            return;
        }
        Thread t = new Thread(() -> {
            String problem;
            PlayerSave restored = null;
            try {
                restored = online.restoreSave(code);
                problem = null;
            } catch (ServerRejectedException e) {
                problem = e.code().equals("not_found") ? "找不到這組繼承碼的雲端存檔" : e.getMessage();
            } catch (java.io.IOException e) {
                problem = "無法連線到伺服器，請確認伺服器已啟動後再試";
            }
            final PlayerSave result = restored;
            final String error = problem;
            SwingUtilities.invokeLater(() -> {
                if (result != null) {
                    try {
                        DataLoader.writeSave(result, dataDir);
                    } catch (DataException e) {
                        done.accept(e.getMessage());
                        return;
                    }
                    save = result;
                    online.syncPending(result);
                    done.accept(null);
                } else {
                    done.accept(error);
                }
            });
        }, "net-restore");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------
    // 戰鬥
    // ------------------------------------------------------------------
    public void startLevel(LevelDef level) {
        if (!data.isLevelUnlocked(level, save)) {
            showMessage("關卡尚未解鎖", "需要先通關前置關卡。");
            return;
        }
        battleLevel = level;
        tutorial = false;
        beginBattle();
    }

    public void startSandbox() {
        battleLevel = null;
        tutorial = false;
        beginBattle();
    }

    /**
     * 新手教學：勇者一人對一隻較弱的木偶，固定 seed，畫面上逐步提示操作。
     * 和木偶訓練場一樣不存檔、不上傳。角色、卡牌與關卡讀取教學自己的資料（resources/tutorial/），
     * 不讀遊戲資料與玩家的隊伍、牌組：伺服器更新遊戲資料時不會影響教學，每個人看到的教學也都一樣。
     */
    public void startTutorial() {
        battleLevel = null;
        tutorial = true;
        beginBattle();
    }

    /** 檢查用：目前的戰鬥是不是新手教學。 */
    public boolean isTutorial() { return tutorial; }

    /** 檢查用：新手教學的提示流程（不是教學時為 null）。 */
    public TutorialGuide tutorialGuide() { return tutorialGuide; }

    /**
     * 教學用的固定 seed：第 1 回合木偶會瞄準勇者的速度骰（可以示範應戰），勇者的速度骰都比木偶快，
     * 手牌有輕斬與放血刺（說明裡用來比較抗性）。修改教學資料後要重新確認這些條件，AppFlowCheck 會檢查。
     */
    public static final long TUTORIAL_SEED = 3L;

    public static final Path DEFAULT_TUTORIAL = Path.of("resources", "tutorial");
    /** 教學資料的關卡 id。 */
    public static final String TUTORIAL_LEVEL = "tutorial";

    private Path tutorialDir = DEFAULT_TUTORIAL;

    /** 檢查用：改用其他位置的教學資料。 */
    public void setTutorialDir(Path dir) {
        this.tutorialDir = dir;
    }

    /** 讀取教學資料（每次開始教學都重新讀，不快取）。 */
    public static GameData loadTutorialData(Path dir) {
        java.util.Map<String, String> texts = new java.util.LinkedHashMap<>();
        for (String name : List.of("cards.json", "characters.json", "levels.json")) {
            try {
                texts.put(name, java.nio.file.Files.readString(dir.resolve(name), java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                throw new DataException("無法讀取教學資料：" + dir.resolve(name).toAbsolutePath() + "（" + e.getMessage() + "）", e);
            }
        }
        return DataLoader.loadTexts(texts);
    }

    private BattleSetup createTutorialBattle() {
        GameData tutorialData = loadTutorialData(tutorialDir);
        PlayerSave fresh = tutorialData.newPlayerSave(new java.util.Random(0));      // 只在記憶體裡，不寫檔
        return tutorialData.createBattle(tutorialData.level(TUTORIAL_LEVEL), tutorialData.partySnapshot(fresh));
    }

    private final gui.view.PlaybackSettings playback = new gui.view.PlaybackSettings();   // 自動 / 手動、倍速：跨戰鬥共用

    private void beginBattle() {
        disposeBattle();
        BattleSetup setup;
        try {
            // 先拍隊伍快照，再用快照建立戰鬥；這份快照就是之後上傳、讓伺服器重播的那份
            battleParty = data.partySnapshot(save);
            setup = tutorial ? createTutorialBattle()
                    : battleLevel != null ? data.createBattle(battleLevel, battleParty) : data.createSandboxBattle(save, sandbox);
        } catch (DataException e) {
            showMessage("無法開始戰鬥", e.getMessage());
            return;
        }
        GameScreen screen = root.installBattleScreen(new GameScreen(playback));
        screen.setInputBlocker(() -> !AppRoot.BATTLE.equals(root.currentScene()) || root.overlayCount() > 0);
        battle = new GameController(screen, this::onBattleFinished);
        battle.setRetreatHandler(this::confirmRetreat);
        tutorialGuide = tutorial ? new TutorialGuide(battle, screen) : null;      // 要在開戰前接上，才收得到第一回合的事件
        root.showBattle();
        battle.startBattle(setup, tutorial ? TUTORIAL_SEED : seeds.getAsLong());
    }

    /** 戰鬥結束或撤退後要回去的畫面：正式關卡回選關、教學回主畫面、木偶訓練場回設定畫面。 */
    private void leaveFinishedBattle(boolean official) {
        if (official) {
            showLevelSelect();
        } else if (tutorial) {
            showMainMenu();
        } else {
            showSandboxSetup();
        }
    }

    /** 撤退確認：線框覆蓋層（右鍵 / 點遮罩 = 取消）。 */
    public void confirmRetreat() {
        if (battle == null) {
            return;
        }
        root.pushOverlay(new ChoiceOverlay("撤退",
                "確定要撤退嗎？\n本場戰鬥不會寫入存檔、不會上傳成績，也不會留下個人紀錄。",
                List.of(new ChoiceOverlay.Choice("確定撤退", this::retreat)), root::popOverlay));
    }

    /** 乾淨中止戰鬥（不存檔、不上傳、不記個人紀錄），回到選關畫面（木偶訓練場則回設定畫面）。 */
    void retreat() {
        boolean official = battleLevel != null;
        disposeBattle();
        leaveFinishedBattle(official);
    }

    /** 丟棄目前的戰鬥（執行緒、指令來源、動畫、畫面）。 */
    public void disposeBattle() {
        if (battle != null) {
            battle.dispose();
            retired.add(battle);
            battle = null;
        }
        root.removeBattleScreen();
    }

    private void leaveBattle() {
        disposeBattle();
    }

    private void onBattleFinished(BattleResult result) {
        int turns = battle.getTurns();
        boolean win = result == BattleResult.PLAYER_WIN;
        List<String> newCards = new ArrayList<>();
        List<String> newCharacters = new ArrayList<>();
        String saveError = null;
        final LevelDef level = battleLevel;
        if (win && level != null) {
            PlayerSave.Unlocks unlocks = save.newlyUnlockedBy(level);
            for (String id : unlocks.cards()) {
                newCards.add(data.card(id).name());
            }
            for (String id : unlocks.characters()) {
                newCharacters.add(data.character(id).name());
            }
            String problem = persist(data.clearLevel(save, level));          // 含角色獎勵（新角色使用共用預設牌組）
            if (problem != null) {
                saveError = "存檔失敗：" + problem;
            }
        }
        final boolean official = level != null;
        final boolean upload = win && official;
        ResultOverlay overlay = new ResultOverlay(win, turns, newCards, newCharacters, saveError, upload ? "成績上傳中…" : null,
                this::retry,
                () -> leaveFinishedBattle(official));
        root.pushOverlay(overlay);
        if (upload) {
            // 正式關卡勝利：先記入本機個人紀錄（每次通關都記，不去重），再在背景自動上傳全球排行榜
            // 連同重播（seed + 每回合最終配置、資料指紋、規則版本）一起記錄，Server 會重算驗證
            // 本機資料非官方（MODIFIED）或程式過舊（CLIENT_OUTDATED）時只記在本機，不送出必然被拒的請求
            Replay replay = battle.replay(data.fingerprint(), GameVersion.RULES_VERSION);
            String localOnly = online.localOnlyReason();
            PersonalHistory.Record record = online.history().add(save.transferCode(), level.id(), turns,
                    System.currentTimeMillis(), battleParty, replay,
                    localOnly == null ? PersonalHistory.UploadState.PENDING : PersonalHistory.UploadState.LOCAL_ONLY,
                    localOnly == null ? "" : localOnly);
            online.submitScore(save, record, outcome -> SwingUtilities.invokeLater(() ->
                    overlay.setFeedback(uploadMessage(outcome, turns))));
        }
    }

    static String uploadMessage(OnlineService.UploadOutcome outcome, int turns) {
        return switch (outcome.status()) {
            case ADDED -> "已記錄個人紀錄，成績已上傳全球排行榜：" + turns + " 回合";
            case IMPROVED -> "已記錄個人紀錄，刷新你的全球最佳紀錄：" + turns + " 回合";
            case NOT_IMPROVED -> "已記錄個人紀錄（未超越你的全球最佳，榜單不變）";
            case OFFLINE -> "已記錄個人紀錄；伺服器離線，稍後會自動補傳";
            case RETRY_LATER -> "已記錄個人紀錄；伺服器忙碌，稍後會自動補傳";
            case REJECTED -> "已記錄個人紀錄；成績未被全球排行榜接受：" + outcome.message();
            case LOCAL_ONLY -> "已記錄個人紀錄；" + (outcome.message().isEmpty()
                    ? "本機遊戲資料不是官方版本" : outcome.message()) + "，本次成績不上傳";
        };
    }

    // ------------------------------------------------------------------
    // 遊戲資料熱更新
    // ------------------------------------------------------------------
    /** 交給 OnlineService 的通知：一律切回 EDT。 */
    OnlineService.DataSyncListener dataSyncListener() {
        return new OnlineService.DataSyncListener() {
            @Override
            public void statusChanged(net.DataSyncStatus status) {
                SwingUtilities.invokeLater(() -> {
                    if (root.scene(AppRoot.MAIN) instanceof MainMenuScene main) {
                        main.updateData(status);
                    }
                });
            }

            @Override
            public void modifiedDetected(net.DataSync.Check check) {
                SwingUtilities.invokeLater(() -> {
                    pendingModifiedPrompt = true;
                    afterSafeScene();
                });
            }

            @Override
            public void dataUpdated(net.DataSync.Applied applied) {
                SwingUtilities.invokeLater(() -> applyNewData(applied.data(), applied.warnings()));
            }
        };
    }

    /** 安全時機：沒有進行中的戰鬥、沒有開啟的覆蓋層，而且在主畫面或選關畫面。 */
    boolean isSafeForReload() {
        String scene = root.currentScene();
        return battle == null && root.overlayCount() == 0 && (AppRoot.MAIN.equals(scene) || AppRoot.LEVELS.equals(scene));
    }

    /** 套用新的遊戲資料；不是安全時機就先記下，回到主畫面 / 選關畫面時再套用。 */
    public void applyNewData(GameData newData, List<String> warnings) {
        pendingData = newData;
        pendingWarnings = warnings == null ? List.of() : List.copyOf(warnings);
        afterSafeScene();
    }

    public boolean hasPendingData() {
        return pendingData != null;
    }

    public int dataReloads() {
        return dataReloads;
    }

    /** 回到主畫面 / 選關畫面（或收到通知）時：有等待中的新資料就套用，有等待中的詢問就跳出選擇。 */
    private void afterSafeScene() {
        if (!isSafeForReload()) {
            return;
        }
        if (pendingData != null) {
            GameData fresh = pendingData;
            List<String> warnings = pendingWarnings;
            pendingData = null;
            pendingWarnings = List.of();
            reload(fresh, warnings);
        } else if (pendingModifiedPrompt) {
            pendingModifiedPrompt = false;
            askModified();
        }
    }

    /** 場景層級的軟重啟：重新整理存檔 -> 用新資料重建所有場景 -> 回到原本的場景 -> 顯示「遊戲資料已更新」。 */
    private void reload(GameData fresh, List<String> syncWarnings) {
        String scene = root.currentScene();
        DataLoader.LoadedSave fixed = DataLoader.revalidate(fresh, save);
        data = fresh;
        sandbox = fresh.defaultSandboxConfig();
        partyLevel = null;
        online.setData(fresh);
        List<String> warnings = new ArrayList<>(fixed.warnings());
        for (String w : syncWarnings) {
            if (!warnings.contains(w)) {
                warnings.add(w);
            }
        }
        if (!fixed.save().equals(save)) {
            String problem = persist(fixed.save());
            if (problem != null) {
                warnings.add("存檔寫入失敗：" + problem);
            }
        }
        AppFactory.installScenes(root, this, online);
        dataReloads++;
        root.show(scene);
        String message = "遊戲資料已更新為伺服器的最新版本。";
        if (!warnings.isEmpty()) {
            message += "\n" + String.join("\n", warnings);
        }
        showMessage("遊戲資料已更新", message);
    }

    /** Client 使用手冊的位置（Client 自己的 resources/ 底下；不在資料同步範圍內）。 */
    public static final Path DEFAULT_MANUAL = Path.of("resources", "manual", "client.md");

    private Path manualFile = DEFAULT_MANUAL;

    /** 指定說明檔的位置（測試用：例如指向不存在的檔案，確認只顯示提示）。 */
    public void setManualFile(Path file) {
        this.manualFile = file;
    }

    /** 主畫面「說明」：以覆蓋層顯示使用手冊。只在主畫面能開（戰鬥中不提供）。 */
    public void showManual() {
        if (!AppRoot.MAIN.equals(root.currentScene()) || battle != null) {
            return;
        }
        root.pushOverlay(new HelpOverlay(manualFile, root::popOverlay));
    }

    /**
     * 主畫面「檢查遊戲資料」：只在主畫面能開（戰鬥中不提供）。檢查在背景執行，結果顯示在 IntegrityOverlay；
     * 「修復」只下載有問題的檔案（先備份），成功後關閉面板並熱重載。
     */
    public void showIntegrityCheck() {
        if (!AppRoot.MAIN.equals(root.currentScene()) || battle != null) {
            return;
        }
        IntegrityOverlay[] holder = new IntegrityOverlay[1];
        IntegrityOverlay overlay = new IntegrityOverlay(() -> repairData(holder[0]), root::popOverlay);
        holder[0] = overlay;
        root.pushOverlay(overlay);
        online.checkIntegrity(dataDir, report -> SwingUtilities.invokeLater(() -> overlay.showReport(report)));
    }

    private void repairData(IntegrityOverlay overlay) {
        DataIntegrity.Report report = overlay.report();
        if (report == null || !report.repairable()) {
            return;
        }
        overlay.showRepairing();
        online.repairData(report, result -> SwingUtilities.invokeLater(() -> {
            if (result.applied() == null) {
                overlay.showRepairFailed(result.error());
                return;
            }
            if (root.topOverlay() == overlay) {
                root.popOverlay();
            }
            List<String> notes = new ArrayList<>(result.applied().warnings());
            notes.add(0, "已修復：" + String.join("、", result.applied().updatedFiles()) + "（原本的檔案備份在 "
                    + dataDir.relativize(result.applied().backupDir()) + "）");
            applyNewData(result.applied().data(), notes);
        }));
    }

    /** 本機資料被修改過：讓玩家選擇同步官方資料（先備份）或保留本機資料（成績不上傳）。 */
    private void askModified() {
        ChoiceOverlay overlay = new ChoiceOverlay("本機遊戲資料與伺服器不同",
                "本機的 cards / characters / levels 被修改過，和伺服器的官方版本不同。\n"
                        + "同步官方資料：先把目前的檔案備份到 resources/data/backup/，再下載覆蓋。\n"
                        + "保留本機資料：本次執行期間不再詢問，正式關卡的成績只記在本機、不上傳。",
                List.of(new ChoiceOverlay.Choice("同步官方資料", () -> {
                            root.popOverlay();
                            online.chooseSyncOfficial();
                        }),
                        new ChoiceOverlay.Choice("保留本機資料", () -> {
                            root.popOverlay();
                            online.chooseKeepLocal();
                        })),
                () -> {
                    root.popOverlay();
                    online.chooseKeepLocal();
                });
        root.pushOverlay(overlay);
    }

    private void retry() {
        beginBattle();
    }

    // ------------------------------------------------------------------
    // 訊息
    // ------------------------------------------------------------------
    public void showMessage(String title, String message) {
        root.pushOverlay(new MessageOverlay(title, message, root::popOverlay));
    }
}
