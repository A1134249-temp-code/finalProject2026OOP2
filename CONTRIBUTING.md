# 參與開發規範

> 本專案已完成並封存。這份規範記錄的是開發期間實際使用的協作流程，保留作為參考。

本文件說明如何對這個 repo 提交改動，適用於所有 PR，包括使用 AI 協作產生的改動。

每條規則後面標示由誰把關：
- **〔自動〕**：自動檢查會擋下違規，CI 沒通過就不能合併。
- **〔人工〕**：由審查者確認。

---

## 1. 開發環境

| 項目 | 規定 |
|---|---|
| JDK | 17 以上（CI 使用 21） |
| 外部函式庫 | **不使用**，只用 Java 標準庫〔人工〕 |
| 主要平台 | Windows 11 ＋ Windows PowerShell 5.1；其他平台也要能編譯與執行，但腳本以 PowerShell 為準 |
| 編輯器 | 不限；請關閉「存檔時自動重新排版整個檔案」，避免產生和改動無關的差異 |

編譯與測試指令一律以 `CardBattle/run_checks.ps1` 為準。

---

## 2. 分支與合併

| 規則 | 說明 |
|---|---|
| `main` 受保護 | 不可直接 push，只能透過 PR 合併，而且必須通過 CI（§9）。原則上由**作者以外**的一位成員核准（GitHub 不允許作者核准自己的 PR）；組員無法及時審查時，由維護者確認後合併 |
| 從最新的 `main` 開分支 | 不以 zip 或其他人的分支作為基準；開始工作前先 `git fetch`，再從 `origin/main` 建立分支 |
| 分支命名 | `類型/簡短描述`，類型為 `fix`、`feat`、`content`、`refactor`、`docs`、`test`、`chore`。例：`feat/tutorial`、`content/levels-5-8` |
| 保持同步 | `main` 有新提交時，用 rebase 或 merge 跟上，處理完衝突再請求審查 |
| 合併方式 | Squash merge：一個 PR 在 `main` 上是一個提交 |
| 共同作者 | 改寫或延續他人的成果時，在提交訊息最後加上 `Co-authored-by: 名稱 <GitHub email>`，保留原作者的貢獻紀錄 |

---

## 3. 不可提交的檔案

### 3.1 個人資料與秘密〔自動：CI〕

這個 repo 是**公開**的，以下檔案一旦 push 就要視為已公開。即使之後刪除，git 歷史仍會保留。

| 檔案 | 原因 |
|---|---|
| `resources/data/player_save.json` | 含繼承碼（等同帳號） |
| `resources/data/personal_history.json`、`leaderboard_cache.json`、`sync_state.json` | 個人遊玩紀錄與本機狀態 |
| `resources/data/backup/` | 本機修復時產生的備份 |
| `server_data/cloud_saves.json` | 所有玩家的繼承碼與存檔 |
| `server_data/leaderboard.json` | 實際上線的榜單（範例榜單是 `leaderboard.sample.json`） |
| `server_data/gamedata_versions/`、`server_data/gamedata/.staging/` | 伺服器執行時產生 |
| `server_data/secret.key` | 秘密金鑰 |

如果不小心提交了含繼承碼的檔案，請立刻告知維護者；那些繼承碼一律視為外洩，不再使用。

### 3.2 圖片與大型檔案〔自動：CI〕

| 類型 | 規定 |
|---|---|
| **圖片素材** | **不放進 repo**。素材的授權無法逐一確認，而 repo 是公開的。缺少圖檔時，遊戲會畫線框佔位或縮小圖片區，不影響版面。唯一的例外是 `docs/images/` 中**自己繪製**的文件用圖，例如架構圖 |
| 大於 1 MB 的檔案 | 不放進 repo，改放 GitHub Releases。例外：`docs/images/` 的文件用圖與 `resources/test/golden_battle.log`（基準戰鬥紀錄）上限為 3 MB；文件用圖請先壓縮 |
| `out/`、`test_logs/` | 編譯與測試產物，不提交 |

### 3.3 開發過程的紀錄〔人工〕

更動清單、除錯筆記、和 AI 的對話整理、「現象→原因→修改過程」這類內容，**寫在 PR 的說明或留言裡，不提交成檔案**。需要長期保存的結論，濃縮後寫進 `CHANGELOG.md`（§10）。

---

## 4. 換行與編碼

### 4.1 換行

repo 根目錄的 `.gitattributes` 規定 checkout 時一律使用 LF（`.ps1` 為 CRLF），不需要調整個人的 Git 設定。請不要修改這份設定。

### 4.2 編碼〔人工〕

| 檔案 | 編碼 |
|---|---|
| `.java`、`.json`、`.md` | UTF-8，**不含 BOM** |
| `.ps1` | UTF-8 **含 BOM**（Windows PowerShell 5.1 讀取最穩定） |

### 4.3 畫面上的字元

所有會顯示在畫面上的文字（程式字串、遊戲資料的名稱與說明、手冊）**只能使用 Big5 字集內的字元**。Windows 預設字型缺字時，會顯示成方框。
- 手冊〔自動〕
- 程式字串、遊戲資料〔人工〕

| 想用的符號 | 改用 |
|---|---|
| `・`（U+30FB）、`•` | `-` 或 `‧`（U+2027） |
| `▸`、`▶`、`►` | `>` |
| `↩`、`−`（U+2212） | 文字或 `-` |
| `［］` | `[]` 或 `【】` |

不確定的符號，可以用 Python 測試：`'字'.encode('cp950')` 不出錯，就代表可以使用。

---

## 5. PR 規則

### 5.1 一個 PR 只做一件事〔人工〕

| 類型 | 可以改的範圍 |
|---|---|
| `fix` | 修一個 Bug，並加上能重現它的測試 |
| `feat` | 一個新功能，以及它的測試、手冊、CHANGELOG |
| `content` | **只改遊戲資料**（三個 JSON，Client 與 Server 兩份）；不改程式碼 |
| `refactor` | 不改變任何行為；測試的斷言數量不可減少 |
| `docs`、`test`、`chore` | 文件、測試、腳本與設定 |

- 只改這個 PR 目的需要的檔案。修 A 的時候發現 B 的問題，另外開 issue 或另一個 PR，不要順手一起改。
- 分配到的工作範圍以外的改動（例如負責內容填充，卻修改了效能或介面），要先開 issue 和維護者討論。

### 5.2 PR 規模

只計算 `src/` 中非 `check` 的程式碼增刪行數；測試、資料、文件不計。

| 類型 | 建議規模 |
|---|---|
| `fix` | 100 行以內 |
| 其他類型 | 300 行以內；超過時先開 issue 說明計畫，由維護者決定是否拆分 |
| `content` | 不受行數限制 |

這是建議值，不是強制上限。一個完整的功能如果拆成半成品，反而無法單獨驗證。

### 5.3 PR 說明

開 PR 時會自動帶入範本（`.github/pull_request_template.md`），請逐項填寫：目的、改動清單、驗證方式、GUI 改動的截圖、需要維護者決定的事項、AI 協作。範本中的「自我檢查」由提交者勾選。

### 5.4 合併條件

1. CI 全部通過（§9）。
2. 維護者核准。審查可能由維護者本人或 AI 交叉審查進行，最後由維護者確認。
3. 說明中「需要維護者確認」的事項都已回覆。

---

## 6. 程式碼規範

### 6.1 架構與依賴

| 規則 | 把關 |
|---|---|
| 嚴格 MVC：`entity`、`battle`、`effect`、`strategy`、`data` 不可依賴任何 GUI 類別 | 〔人工〕 |
| Client 不依賴 Server：`gui`、`net`、`battle`、`entity`、`effect`、`strategy`、`data` 不可 import `server.*` | 〔自動〕 |
| Server 借用 GUI 元件有白名單：只能使用 `DependencyCheck` 白名單中的類別 | 〔自動〕 |
| 無頭模式不載入 Swing：`server` 套件（不含 `server.gui`）不可使用 `javax.swing`、`java.awt` | 〔自動〕 |
| 儲存空間分離：Server 不讀取 `resources/` | 〔自動〕 |
| 儲存空間分離：Client 不讀寫 `server_data/` | 〔人工〕 |
| Client 的預設資料路徑（`defaultClientDataDir()`）只有 Client 端程式可以呼叫 | 〔自動〕 |
| 共用套件沒有可變靜態狀態：`static` 欄位必須是 `final` 且不可變 | 〔自動〕 |
| 程式碼中不可寫入秘密（金鑰、密碼） | 〔自動〕 |

### 6.2 確定性

Client 和 Server 對同一場戰鬥必須算出相同的結果，伺服器才能重播驗證成績。

| 規則 | 把關 |
|---|---|
| `battle`、`entity`、`effect`、`strategy` 不可使用 `Math.random()`、`new Random()`、`ThreadLocalRandom`、`System.currentTimeMillis()`、`System.nanoTime()`；隨機一律透過 `ctx.getRandom()` 或角色的 `rng()` | 〔自動：DeterminismCheck〕 |
| 上述套件不可建立 `HashMap`、`HashSet`、`IdentityHashMap`（走訪順序不固定），改用 `LinkedHashMap`、`EnumMap`、`List`。確實只做查詢、不走訪的情況，要加入 `DeterminismCheck` 的白名單並寫明理由；白名單內的檔案不可走訪任何 Map | 〔自動：DeterminismCheck〕 |
| **`if (ctx.isLogging()) { … }` 區塊內只能組字串與呼叫 `log`**，不可有任何會改變狀態或消耗亂數的程式。Server 重播驗證時不記錄（`BattleLogger.NONE`）；區塊內一旦有副作用，Client 與 Server 的結果就會不同，所有成績都會被拒絕 | 〔人工〕 |
| 戰鬥結果改變時，基準戰鬥紀錄的比對會失敗 | 〔自動：EffectCheck〕 |
| 刻意修改戰鬥規則時，要把 `GameVersion.RULES_VERSION` 加 1，並在**同一個 PR** 用 `GoldenBattleLog` 重新產生基準紀錄、說明原因 | 〔人工〕 |
| 只調整數值（JSON）不算修改規則，不用加版本號 | — |

### 6.3 程式風格〔人工〕

- `if`、`else`、`for`、`while` **一律加大括號**，包括只有一行的情況。
- 縮排 4 個空格，不用 Tab。
- 命名：類別 `PascalCase`、方法與變數 `camelCase`、常數 `UPPER_SNAKE_CASE`。
- 不留沒有使用的程式碼、被註解掉的程式碼、**除錯用**的 `System.out.println`。伺服器在無頭模式下的執行紀錄輸出（例如 `GameServer` 的啟動訊息）不在此限。
- 例外不可靜默吞掉；需要忽略時，註解寫明原因。

### 6.4 註解

| 規則 | 例子 |
|---|---|
| 只描述**目前的**邏輯與原因 | ✔ `// 放得下時，節點位置等於均分 (i+1)/(n+1)` |
| **不比較新舊版本**，也不描述修改經過〔人工〕 | ✘ `// 結果與原本相同`、`// 從 9999 下修` |
| 不寫開發階段與規格章節編號〔自動〕 | ✘ `// 第十六階段`、`// §3.5` |
| 說明「為什麼」，不重述程式碼本身 | ✘ `// i 加 1` |
| 每個 `public` 類別都要有類別說明：負責什麼、和誰合作、重要的不變條件或執行緒規則〔人工〕 | — |
| 參照其他類別的相同做法是允許的 | ✔ `// 圖示在建立時載入一次（同 CharacterIcon）` |
| 「原本」作為一般用詞是允許的 | ✔ `// 比玩家原本的紀錄更快` |

新舊比較、效能數據、等價證明，寫在 PR 說明裡。

### 6.5 快取、事件與共用工具〔人工〕

| 主題 | 規則 |
|---|---|
| 快取 | 每個快取都要在註解寫明**什麼時候失效**、由誰清除。快取改變了使用者看得到的行為時（例如換圖要重新進入畫面才會更新），要在 PR 說明中列為需要確認的事項 |
| 事件（例如 `GameController.GuideEvent`、`ServerEvent`） | 事件只用來通知；訂閱者丟出例外時，不可中斷戰鬥或伺服器流程；事件名稱描述流程，不夾帶規則判斷 |
| 共用工具 | 依**職責**分類，不在各處重寫：<br>- JSON 字串的解析與輸出：`data.Json`<br>- JSON 檔案的讀寫（含原子寫入）：`data.JsonFiles`<br>- 其他檔案系統操作（刪除資料夾、改名備份等）：`data.FileUtil`，還不存在時由第一個需要的人建立<br>- Markdown 轉 HTML：`gui.view.MarkdownLite` |

---

## 7. 遊戲資料規範

### 7.1 檔案與一致性

| 規則 | 把關 |
|---|---|
| 遊戲資料只有三個檔案：`cards.json`、`characters.json`、`levels.json` | — |
| `resources/data/` 與 `server_data/gamedata/` 的這三個檔案必須**逐位元組相同** | 〔人工〕 |
| 欄位與規則以 `server_data/manual/data_format.md` 為準 | 〔人工〕 |
| 清單類欄位不可有重複項目：`starterCards`〔自動〕；其他欄位〔人工〕（`defaultDeck` 與敵方的 `deckCardIds` 是牌組，同一張卡可以放多張） | 見左欄 |
| 資料必須能載入〔自動〕；載入警告（例如沒用到的卡）要在 PR 說明中解釋〔人工〕 | 見左欄 |

### 7.2 修改原則〔人工〕

| 規則 | 原因 |
|---|---|
| **不修改既有的 `id`** | 改 id 等於刪除後再新增：玩家會失去那張卡或角色，舊紀錄也對不上。只想改顯示名稱的話，改 `name` 即可 |
| 敵方專用卡標上 `enemyOnly: true` | 防止不小心被當成獎勵或初始卡 |
| 數值平衡的改動要附上理由 | PR 說明寫出改了什麼、為什麼、預期效果 |
| 引用模擬勝率時，要把模擬工具一起提交 | 放在 `check/tools/`，不在 `run_checks.ps1` 中執行，讓其他人可以重現 |
| 已上線關卡的難度有明顯改動時，說明是否需要清空該關的排行榜 | 新舊成績無法比較，而且伺服器會把榜單紀錄當作通關證明 |
| 新內容沒有圖檔時，在 PR 說明中列出缺圖的項目 | — |

### 7.3 新手教學

新手教學**完全獨立**於遊戲資料：
- 教學用的卡牌、角色、關卡放在 `resources/tutorial/` 的三個 JSON（格式和遊戲資料相同），用 `DataLoader.loadTexts` 載入；seed 寫在教學的程式中。
- **不可**放在 `resources/data/`，也不可讀取 `resources/data/` 的遊戲資料。資料同步只處理 `resources/data/` 的三個檔案，放在別的資料夾，伺服器更新資料時就不會影響教學。

- 原因：教學的說明文字、固定 seed 的示範情境，都依賴特定的數值，伺服器更新遊戲資料時不該跟著改變。
- 教學中的卡牌、角色可以和正式資料同名，但數值以教學自己的定義為準。

---

## 8. 測試規範〔人工〕

- 新行為要有測試；修 Bug 時要附上能重現它的測試。
- **不可刪除或放寬既有的斷言**。確實需要時，在 PR 說明中逐項列出原因與替代的檢查。
- **新寫的**斷言一個條件一個 `check`，不要寫成 `check(a && b && c, …)`，否則失敗時看不出是哪一項出錯。本規範生效前已經寫好的斷言（包括之後才搬進 `main` 的）不需要回頭修改。
- 檢查程式讀的是固定的測試資料 `resources/test/gamedata/`，不讀正式資料。只有在刻意改變測試基準時才修改它，並在 PR 說明中說明。
- GUI 測試的動畫一律加速；只有確認真實播放時間的那一項維持 1 倍速。
- 按鈕操作一律用 `Checker.click`（`doClick(0)`），不用 `doClick()`。
- 測試只使用暫存資料夾與系統分配的埠號，不寫入 `resources/`、`server_data/`，以確保可以平行執行。

---

## 9. 自動檢查與 CI

### 9.1 本機

提交 PR 前，在 `CardBattle/` 目錄執行：

```powershell
powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Parallel *> ..\run_checks_result.txt
```

`test_logs\summary.txt` 的最後一行必須是 `ALL PASSED`。

### 9.2 CI

每個 PR 都會在 GitHub Actions 的 Windows 環境上執行：
1. 檢查 repo 中沒有 §3.1、§3.2 列出的檔案。
2. 執行 `run_checks.ps1`。

任何一項失敗都不能合併。檢查結果會上傳為 Actions 的附件，可以下載 `test_logs` 查看。

### 9.3 本機通過、CI 失敗時

先確認是否有只存在本機的檔案，例如圖片、存檔，或本機有修改但沒有提交的檔案。**以 CI 的結果為準。**

---

## 10. 文件規範

| 文件 | 什麼時候要更新 |
|---|---|
| `CHANGELOG.md` | **每個會影響功能、規則、內容或操作的 PR**，都要在最後面的「未發布」段落加一行 |
| `resources/manual/client.md` | 玩家看得到的功能或規則有變更 |
| `server_data/manual/server.md` | 伺服器管理介面或流程有變更 |
| `server_data/manual/data_format.md` | 資料格式或驗證規則有變更；裡面的範例必須能通過驗證〔自動〕 |
| `README.md` | 功能概覽、執行方式、專案結構、設計模式有變更 |
| `docs/ARCHITECTURE.md` | 新增或移除主要類別、套件依賴、資料流程 |
| `docs/PROTOCOL.md` | 通訊協定的指令、欄位、錯誤碼有變更 |

文件只描述**目前的狀態**，不寫開發過程、階段名稱或規格章節編號〔README 為自動，其他為人工〕。

**CHANGELOG 格式：**

```markdown
## 未發布
- 新增：主畫面「新手教學」，以一場練習戰鬥逐步說明操作（#12）
- 內容：新增第 5～8 關、角色「弓手」「狂戰士」、15 張卡牌（#13）
- 調整：第一次獲得的角色在隊伍有空位時自動上陣（#14）
- 修正：……（#編號）
```

每行開頭是 `新增`、`調整`、`內容`、`修正`、`移除` 其中之一，句尾附上 PR 編號。

使用 AI 協作時，在 PR 範本的「AI 協作」欄位勾選並用一句話說明；各 PR 的 AI 協作紀錄以 PR 說明為準。`docs/AI使用報告.md` 記錄的是專案初版開發時的情況，之後不再更新。

---

## 11. 版本發布（維護者）

| 規則 | 說明 |
|---|---|
| 版本號 | `v主版本.次版本.修訂`。只修 Bug 加修訂號；新增功能或內容加次版本號 |
| 發布步驟 | ① 確認 `main` 的 CI 通過 → ② 把 CHANGELOG 的「未發布」改成版本號與日期，例如 `## v1.1.0（2026-12-20）` → ③ 建立 git tag → ④ 在 GitHub Releases 附上發布用的 zip |
| `RULES_VERSION` | 只在戰鬥規則改變時加 1（§6.2），和版本號無關 |
