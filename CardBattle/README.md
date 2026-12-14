# 骰子交鋒（Dice Clash）

> 參與開發前請先閱讀 [參與開發規範](https://github.com/A1134249-temp-code/finalProject2026OOP2/blob/main/CONTRIBUTING.md)。

## 1. 簡介
單人回合制的骰子對決卡牌遊戲：每回合擲速度骰決定行動順序，替每顆速度骰配置一張卡牌並指定目標，
雙方的戰鬥骰子依速度互相拼點。以純 Java 17+ 撰寫，只用 JDK 標準庫（GUI 用 `javax.swing` / `java.awt`，
網路用 `java.net`），不需要任何外部函式庫，用 `javac` 直接編譯。分成遊戲 Client 與 Server 兩個程式：
Server 保存權威的遊戲資料、全球排行榜與雲端存檔，並以確定性重播驗證每一筆成績。

## 2. 功能概覽
玩家端（詳見 [Client 手冊](resources/manual/client.md)）：
- 關卡樹：前置條件（且 / 或）、多波次敵人、通關獎勵卡牌與角色
- 戰前編隊（1～4 人）、隊伍整備（12 張牌組、同名最多 3 張）、木偶訓練場、新手教學（逐步提示操作的練習戰鬥）
- 戰鬥：速度骰、拼點、五種骰種、反擊池、卡牌與骰子效果、交鋒演出（自動 / 手動步進、倍速）、戰鬥紀錄、撤退
- 線上：全球排行榜、成績自動上傳與補傳、繼承碼與雲端存檔、遊戲資料自動同步、「檢查遊戲資料」與修復

伺服器端（詳見 [Server 手冊](server_data/manual/server.md)）：
- 無頭模式或管理介面（`--gui`）：總覽、事件日誌、遊戲資料、排行榜、雲端存檔
- 遊戲資料的編輯、驗證、套用與版本還原（保留最近 20 版）
- 成績驗證：格式、進度、確定性重播

## 3. 環境需求
- JDK 17 以上（`javac -version` 確認）。電腦沒有合適的 JDK 時，可以把可攜式 JDK 放在專案的 `java/` 資料夾，見 **編譯與執行**段落：**步驟 4**。
- 以 Windows 11 ＋ VSCode 終端機（PowerShell）為主要環境；其他平台也能編譯執行，但檢查腳本是 PowerShell。
- 手冊與介面文字只使用 Big5 字集內的字元，Windows 預設字型不會出現缺字方框。

## 4. 編譯與執行

本節所有操作皆以**專案根目錄**（看得到 `src`、`resources`、`server_data`、`README.md` 的那一層）為基準。

- **首次在陌生電腦操作**：請依序執行 **步驟 1 → 步驟 2 → 步驟 3 → 步驟 4**。
- **之後開新終端機視窗**（例如啟動第 2 個視窗開 Client，或視窗關閉後重開）：直接看 **步驟 5**，**不需重新檢查環境或重新編譯**。

> **Demo 前保險做法（建議）**
> 事先在自己電腦使用 `javac --release 17 -encoding UTF-8 -d out $files`（產生 `$files` 的方式見步驟 3）編譯好 `out` 資料夾並一起帶去。現場電腦只要有 Java 17 以上（即使沒有 `javac`），就能直接跳到 **步驟 4** 執行 `java -cp out ...`。
> *注意：`run_checks.ps1` 執行時會先刪除 `out` 重新編譯，現場若無 `javac` 請勿執行該腳本。*

---

### 步驟 1：解壓縮並進入專案根目錄

打開 `cmd` 或 PowerShell 時，預設路徑通常在 `C:\Users\使用者名稱`，直接執行指令會找不到檔案，請先確認已進入正確資料夾：

1. **先完整解壓縮**：將壓縮檔從隨身碟複製到電腦後，按右鍵「解壓縮全部」（勿直接在壓縮檔預覽視窗內執行）。
2. **確認專案路徑與層級**：
   - 使用「解壓縮全部」常會多包一層資料夾（例如 `桌面\壓縮檔名稱\CardBattle\`），請進到**看得到 `src`、`resources`、`server_data`、`README.md` 的那一層**。
   - **建議放在短路徑且不含空白與中文的位置**，例如 `C:\demo\CardBattle`。桌面路徑常包含中文使用者名稱或位於 OneDrive 底下（如 `C:\Users\王小明\OneDrive\桌面`），會導致 `cmd` 編譯失敗。
3. **在專案根目錄開啟終端機**（任選一種）：
   - **方法一（Windows 11 推薦）**：檔案總管進到專案根目錄 → 在空白處按右鍵 →「在終端機中開啟」（預設為 PowerShell）。
   - **方法二**：檔案總管進到專案根目錄 → 點擊上方網址列，直接輸入 `powershell` 或 `cmd` 後按 Enter。
   - **方法三（VSCode）**：點擊「檔案 → 開啟資料夾」選擇專案根目錄 → 開啟「終端機 → 新增終端機」。
   - **方法四（已開啟終端機）**：輸入 `cd ` 後，將專案資料夾從檔案總管**拖進終端機視窗**自動帶入路徑，再按 Enter：
     ```powershell
     # PowerShell（路徑有空白時需加引號，拖曳資料夾通常會自動加上）
     cd "C:\demo\CardBattle"
     ```
     ```bat
     :: cmd：專案在 C 槽以外（如 D 槽）時務必加上 /d 才會切換磁碟
     cd /d "D:\demo\CardBattle"
     ```
4. **驗證目前位置**：
   ```powershell
   # PowerShell：四個結果皆須為 True
   Get-Location
   Test-Path src, resources, server_data, README.md
   ```
   ```bat
   :: cmd：畫面需看得到 src、resources、server_data、README.md
   cd
   dir /b
   ```

*註：後續產生的 `env_check.txt`、`out` 與 `test_logs` 都會建立在此目錄下。*

---

### 步驟 2：確認環境（或啟用可攜式 JDK）

本專案需要 **JDK 17 以上**，且 `java` 與 `javac` 必須指向同一個 JDK。執行以下指令檢查並將結果存至 `env_check.txt`：

```powershell
# PowerShell（注意：PowerShell 內建的 where 是別的指令，務必寫 where.exe）
java --version   >  env_check.txt
javac -version   >> env_check.txt
where.exe java   >> env_check.txt
where.exe javac  >> env_check.txt
Get-Content env_check.txt
```
```bat
:: cmd
(java --version & javac -version & where java & where javac) > env_check.txt 2>&1
type env_check.txt
```

#### 檢查結果判讀

| 看到的結果 | 代表狀況 | 處理方式 |
|---|---|---|
| `java` 與 `javac` 皆為 17 以上，且 `where` 第一行位於同一個 JDK 資料夾 | 環境正常 | 直接進入 **步驟 3** |
| 顯示「無法辨識 `javac`」或「不是內部或外部命令」 | 僅安裝 JRE 或未安裝 Java | 執行下方 **設定專案內建可攜式 JDK** |
| 版本低於 17（如 `11.0.x`；Java 8 會顯示 `Unrecognized option: --version`） | JDK 過舊，編譯會出現 `records are not supported` | 執行下方 **設定專案內建可攜式 JDK** |
| `java` 與 `javac` 版本不一致 | PATH 內有多個 Java（常見 `Oracle\Java\javapath` 排在前面） | 執行下方 **設定專案內建可攜式 JDK** |
| 想使用 `cmd` 而非 PowerShell | 環境切換 | 參考 **4.1 替代方案 A**（可與可攜式 JDK 併用） |
| 執行 `run_checks.ps1` 出現「已停用指令碼執行」 | PowerShell 執行原則受限 | 參考 **4.1 替代方案 B** |

#### 設定專案內建可攜式 JDK（免安裝）
若電腦環境不符，可將解壓縮好的 JDK 17 以上（官方 zip 版即可）放入專案根目錄的 `java/` 資料夾，結構須如下（若解壓縮後多一層 `jdk-17.0.x/`，請將內部檔案移至 `java/` 底下，確保 `java\bin\javac.exe` 存在）：

```text
CardBattle/
├─ java/
│  ├─ bin/        # java.exe、javac.exe 須在此層
│  ├─ lib/
│  └─ ...
├─ src/
├─ resources/
└─ server_data/
```

接著在專案根目錄執行以下指令，將可攜式 JDK 排到**目前終端機視窗**的 `PATH` 最前面（僅影響此視窗，關閉即恢復，不更動系統設定）：

```powershell
# PowerShell
$env:Path = "$PWD\java\bin;$env:Path"
```
```bat
:: cmd
set "PATH=%CD%\java\bin;%PATH%"
```

設定完成後，重新執行一次上方的環境檢查指令，確認 `where` 的第一行已指向專案內的 `java\bin\java.exe` 即可繼續。（若不想修改 `PATH`，後續指令也可直接寫完整路徑執行，例如 `.\java\bin\javac.exe` 或 `.\java\bin\java.exe -cp out gui.GuiMain`。）

---

### 步驟 3：編譯專案

在專案根目錄（PowerShell）執行：

```powershell
$files = Get-ChildItem -Path src -Recurse -Filter *.java | ForEach-Object { $_.FullName }
javac -encoding UTF-8 -d out $files
```

- **將編譯訊息存檔（選用）**：可在 `javac` 加入 `-Xstdout build_log.txt`（無錯誤時該檔案為空）。
- **使用 `cmd` 編譯**：請見下方 **4.1 替代方案 A**。
- **何時需要重新編譯**：僅在 `out` 資料夾不存在、修改過 `src` 程式碼，或執行 `run_checks.ps1` 導致重新編譯失敗時才需要重編。

---

### 步驟 4：啟動 Server 與 Client

請開啟**兩個終端機視窗**分別執行（開啟第二個視窗時，請先依 **步驟 5** 進入專案根目錄並載入路徑）：

#### 終端機 1：啟動伺服器（Server）
```powershell
# 預設位址 127.0.0.1:18888
java -cp out server.GameServer

# 若預設埠號被占用，可指定其他埠號
java -cp out server.GameServer --port 19999

# 啟動管理介面（無螢幕環境會自動改用無頭模式）
java -cp out server.GameServer --gui
```

**Server 其他常用參數**：
- `--host <位址>`：指定監聽位址。
- `--store <資料夾>`：設定存檔目錄（預設 `server_data`）。
- `--data <資料夾>`：設定遊戲資料目錄（預設 `server_data/gamedata`）。
- `--query-limit <次數>`：每個 IP 每分鐘的查詢上限（預設 `60`；若在教室共用同一對外網路時可調高）。

#### 終端機 2：啟動遊戲（Client）
```powershell
# 連線至預設伺服器（127.0.0.1:18888）
java -cp out gui.GuiMain

# 若 Server 改用其他埠號或位址
java "-Dcardbattle.server=127.0.0.1:19999" -cp out gui.GuiMain
```

> **離線遊玩支援**：Server 未啟動時仍可正常遊玩，成績會先保存在本機個人紀錄，待日後連線至 Server 時自動補傳。

---

### 步驟 5：開新終端機視窗時（啟動第 2 個視窗或重開後）

新開啟的終端機視窗**不會保留**前一個視窗的工作目錄與 `PATH` 設定，但**已解壓縮或編譯好的檔案都會保留**：

| 會保留在硬碟（不需重做） | 不會保留（每個新視窗都需執行） |
|---|---|
| 解壓縮好的專案、`java` 資料夾、編譯好的 `out`、`env_check.txt`、`test_logs` | 目前所在資料夾（會回到 `C:\Users\使用者名稱`）、可攜式 JDK 的 `PATH` 設定 |

在新的終端機執行以下三行（若已用 **步驟 1** 的方式在專案資料夾內直接開啟終端機，可省略第 1 行 `cd`）：

```powershell
# PowerShell
cd "C:\demo\CardBattle"                                                   # 1. 進入專案根目錄
if (Test-Path java\bin\java.exe) { $env:Path = "$PWD\java\bin;$env:Path" }  # 2. 若有內建 java 資料夾則自動載入
Test-Path out                                                             # 3. 顯示 True 代表已編譯，可直接啟動
```
```bat
:: cmd
cd /d "C:\demo\CardBattle"
if exist java\bin\java.exe set "PATH=%CD%\java\bin;%PATH%"
if exist out (echo 已編譯，可以直接啟動) else (echo 還沒編譯，請先編譯)
```

確認後即可直接執行 **步驟 4** 的啟動指令。

---

### 4.1 特殊環境替代方案

#### 替代方案 A：在 `cmd`（命令提示字元）編譯與執行
`cmd` 沒有 `Get-ChildItem`，改用 `dir` 產生原始檔清單。
**注意**：`dir` 產生的路徑清單不會自動加引號，因此**專案路徑絕對不能包含空白或中文**（請先移至如 `C:\demo\CardBattle`）。

```bat
:: 1. 編譯（訊息輸出至 build_log.txt，無錯誤時為空檔）
if exist out rmdir /s /q out
dir /s /b src\*.java > sources.txt
javac -Xstdout build_log.txt -encoding UTF-8 -d out @sources.txt
type build_log.txt

:: 2. 終端機 1：啟動伺服器
java -cp out server.GameServer
java -cp out server.GameServer --gui

:: 3. 終端機 2：啟動遊戲（cmd 中 -D 參數不需加引號）
java -cp out gui.GuiMain
java -Dcardbattle.server=127.0.0.1:19999 -cp out gui.GuiMain
```

#### 替代方案 B：`run_checks.ps1` 執行被擋住時
1. **解除檔案封鎖**：從網路或 zip 取得的腳本會被 Windows 標記為「來自其他電腦」，先執行以下指令解除封鎖後再執行第 5 節的 `run_checks.ps1`：
   ```powershell
   Unblock-File .\run_checks.ps1
   ```
2. **群組原則鎖定時的替代做法**：若仍被擋住，可執行 `Get-ExecutionPolicy -List` 檢查；當 `MachinePolicy` 或 `UserPolicy` 不為 `Undefined` 時（常見於學校電腦），即使加上 `-ExecutionPolicy Bypass` 也無效。此時請改用 **替代方案 A** 在 `cmd` 完成編譯後，直接於 `cmd` 執行以下指令批次跑完所有檢查：
   ```bat
   if not exist test_logs mkdir test_logs
   if exist test_logs\cmd_summary.txt del test_logs\cmd_summary.txt
   for %c in (EffectCheck RulesCheck ClashLogParserCheck DataCheck GuiFlowCheck AppFlowCheck NetCheck DeterminismCheck DependencyCheck ReplayCheck ProgressionCheck SyncCheck ServerAdminCheck) do @(java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Djava.awt.headless=true -cp out check.%c > test_logs\%c.txt 2>&1 && echo %c PASS || echo %c FAIL) >> test_logs\cmd_summary.txt
   type test_logs\cmd_summary.txt
   ```
   - 完整輸出會存放在 `test_logs\<檢查名稱>.txt`（若寫入 `.bat` 批次檔執行，須將指令中的 `%c` 改為 `%%c`）。
   - 檢查 log 預設為 UTF-8，但在 JDK 17 下執行可能輸出為 Big5；若用 VSCode 開啟出現亂碼，請點擊右下角編碼按鈕，選擇「以編碼重新開啟」→ `Big5`。

---

### 4.2 常見錯誤排解

| 錯誤訊息 / 狀況 | 原因與處理方式 |
|---|---|
| `UnsupportedClassVersionError ... class file version 61.0` | 執行用的 `java` 版本比編譯用的 `javac` 舊。請依 **步驟 2** 檢查並設定可攜式 JDK 讓兩者一致。 |
| `records are not supported` / `invalid source release` | `javac` 版本低於 17，請依 **步驟 2** 改用可攜式 JDK 17 以上。 |
| `java.net.BindException: Address already in use` | 埠號被占用（通常是上一次的 Server 尚未關閉）。請關閉舊的 Server，或啟動時加上 `--port 19999`（Client 端同步加上 `-Dcardbattle.server=127.0.0.1:19999`）。查詢占用程式：`netstat -ano \| findstr 18888`。 |
| `錯誤: 找不到或無法載入主要類別` / `ClassNotFoundException` | 未在專案根目錄執行（見 **步驟 1**），或尚未編譯（缺少 `out` 資料夾，見 **步驟 3**）。 |
| `cmd` 編譯時找不到檔案 | 專案路徑包含空白或中文，請將資料夾移至如 `C:\demo\CardBattle` 後重試（見 **替代方案 A**）。 |
| 啟動 Server 時跳出 Windows 防火牆視窗 | Server 預設僅監聽 `127.0.0.1`，同一台電腦本機 Demo 不需要外部連線權限，直接按「取消」即可。 |

## 5. 自動化檢查
```powershell
powershell -ExecutionPolicy Bypass -File .\run_checks.ps1              # 編譯 + 13 個檢查依序執行
powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Quick       # 只跑不需要 GUI 的 11 個檢查
powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Parallel    # 最多 4 個同時執行
powershell -ExecutionPolicy Bypass -File .\run_checks.ps1 -Verbose     # 印出每一項 PASS（參數可合併）
```
終端機每個檢查一行（例如 `DataCheck  272/272  2.0s`），最後一行 `ALL PASSED` 就是全部通過，否則是 `FAILED: n`
並列出失敗的項目。各檢查的完整輸出在 `test_logs\`，彙整在 `test_logs\summary.txt`。判斷依據是每個程序的結束碼。
個別執行：`java "-Dstdout.encoding=UTF-8" "-Dstderr.encoding=UTF-8" -Djava.awt.headless=true -cp out check.DataCheck`（加 `-v` 印出每一項）。

| 檢查 | 保護什麼 |
|---|---|
| `EffectCheck` | 效果的觸發順序與次數、骰子修正、狀態、對象；固定 seed 的戰鬥紀錄和基準紀錄逐行相同 |
| `RulesCheck` | 戰鬥規則：速度、傷害、拼點、閃避、反擊池、多波次 |
| `ClashLogParserCheck` | 交鋒演出所用的戰鬥紀錄解析 |
| `DataCheck` | 三個資料檔與存檔的載入、驗證規則、格式轉換與錯誤訊息 |
| `GuiFlowCheck` | 戰鬥畫面的操作：配置、鎖定、Tab、空白鍵、交鋒演出、效果顯示 |
| `AppFlowCheck` | 場景流程與實際通關（錄製 → 上傳 → 伺服器重算 → 上榜） |
| `NetCheck` | 通訊協定、限流、名稱與繼承碼、排行榜與雲端存檔 |
| `DeterminismCheck` | 戰鬥程式不使用不確定的亂數、時間或走訪順序 |
| `DependencyCheck` | 套件依賴方向、靜態狀態、秘密、註解與文件中沒有開發過程的紀錄 |
| `ReplayCheck` | 重播的錄製、編解碼與伺服器重算 |
| `ProgressionCheck` | 伺服器以榜單紀錄判斷前置關卡、角色與卡牌 |
| `SyncCheck` | 資料同步、熱重載、檢查遊戲資料與修復 |
| `ServerAdminCheck` | 管理介面的資料編輯、衝突保護、版本資訊與還原 |

所有檢查讀取的遊戲資料是測試專用的 `resources/test/gamedata/`（調整正式資料的數值不會讓檢查失敗），並使用暫存資料夾與系統分配的埠號，不會動到 `resources/data` 與 `server_data`。

## 6. 專案結構
```
src/
├─ battle / entity / strategy / effect   Model：戰鬥規則（不含 GUI 與網路）
├─ data       資料層：JSON 讀寫、GameData、存檔、排行榜與個人紀錄的資料結構
├─ net        Client 與 Server 共用的協定；Client 端的連線、背景同步與離線快取
├─ server     GameServer、權威遊戲資料、排行榜、雲端存檔、成績驗證、限流（不含 Swing）
│  └─ gui     Server 管理介面（Swing，只在 --gui 時載入）
├─ gui        Client 的 View / Controller（Swing）
└─ check      自動化檢查
resources/    Client 端資料、圖片、手冊（見 resources/README.md）
server_data/  Server 端資料：gamedata/、gamedata_versions/、leaderboard.json、cloud_saves.json、manual/
java/         （選用）可攜式 JDK，電腦沒有安裝 JDK 17 以上時使用（見 4.1 做法 B）
```
Client 只讀寫 `resources/`，Server 只讀寫 `server_data/`，兩邊沒有共用的檔案；Server 不會讀 Client 的資料夾。

## 7. 架構重點
**嚴格 MVC 與依賴方向**：Model（battle / entity / strategy / effect）不認識 GUI 與網路，透過 `CommandSource`
取得指令、透過 `BattleLogger` 輸出紀錄。`gui` 只呼叫 Model 的公開介面；`server` 不依賴 Client 的 `gui`
（只借用少數外觀元件），`data` 與 `net` 不依賴 `server`。這些規則由 `DependencyCheck` 自動檢查。

**確定性重播**：戰鬥的所有亂數都來自同一個以 seed 建立的 `Random`，選牌不消耗亂數。
`ReplayRecorder` 只記每回合「確認開打」時的最終配置；同一個 seed 加上依序重新配置，就能重演出同一場戰鬥。
成績上傳時附上重播，伺服器用錄製當時的資料版本重算一次，結果相同才上榜。

**資料同步與熱更新**：Server 的 `server_data/gamedata/` 是唯一的權威來源。Client 以正規化 JSON 的指紋比對，
不一致時下載到暫存資料夾、整組驗證、備份、再逐檔取代；在主畫面或選關畫面時不關視窗重建場景。
本機被修改過的資料會先詢問，選擇保留時成績只記在本機。

**伺服器驗證順序**：由便宜到昂貴：有無重播 → 重播結構與上限 → 規則版本 → 資料版本 → 成績格式 →
進度（以伺服器上的通關紀錄為證明）→ 重播重算。任一關不過就回傳對應的錯誤碼（見 Server 手冊）。

（通訊協定文件與架構圖另行整理後連結於此。）

## 8. 設計模式
| 模式 | 所在類別 | 用途 |
|---|---|---|
| State | `PrepareState`、`SelectionState`、`ClashState`、`EndTurnState`（`BattleState`）；Context 為 `BattleContext` | 戰鬥回合的四個階段，各自處理規則並切換到下一個階段 |
| Strategy | `DiceStrategy` 與 `StandardAttackStrategy`、`GuardStrategy`、`EvadeStrategy` | 每種骰子的結算規則：勝負結果、落敗減傷、閃避保留、反擊池行為 |
| Strategy | `CommandSource` 與 `ConsoleCommandSource`、`AutoCommandSource`、`GuiCommandSource`、`ReplayCommandSource` | 同一套戰鬥邏輯可由 Console、自動測試、GUI 或伺服器重播提供指令 |
| Strategy | `ScoreVerifier` 與 `StandardVerifier`、`FormatOnlyVerifier`；`BattleLogger` 與 `CombatLogRecorder` | 成績驗證方式與戰鬥紀錄輸出可以替換，不必修改呼叫端 |
| Decorator | `ReplayRecorder` 包裝 `CommandSource` | 不改變指令來源的行為，在確認開打時錄製最終配置 |
| Proxy | `RemoteLeaderboard`（與 `LeaderboardStore` 同樣實作 `LeaderboardService`） | Client 透過 Socket 存取伺服器上的排行榜，呼叫方式與本機實作相同 |
| Facade | `OnlineService` | Client 端所有網路功能的單一入口：雲端備份、成績上傳與補傳、排行榜、資料同步 |
| Observer | `GameServer.addEventListener`（`ServerEvent`）；`OnlineService.DataSyncListener`；`StateAPanel.Listener`、`StateBPanel.Listener` | 管理介面與日誌訂閱伺服器事件；GUI 接收資料同步與畫面操作的通知 |
| Flyweight | `EffectAction` 的實作（由 `EffectRegistry` 共用的單例）；`DiceStrategies` 的骰種策略；`ResourceManager` 的圖片快取 | 共用無狀態的邏輯物件與圖片；數值與對象等外在狀態由呼叫端傳入 |
| Singleton | `ResourceManager.getInstance()` | 全遊戲共用一個圖片資源管理器；檢查程式可用 `setInstance()` 換成暫存資料夾 |
| Factory | `DiceStrategies.of()`、`EffectSpec.of()`、`AppFactory.create()` | 依骰種取得策略物件、建立效果定義、組裝整個 GUI 的場景與控制器 |

架構層級另使用：MVC（`battle` / `entity` 為 Model、`gui.view` 為 View、`GameController` 為 Controller）、
生產者與消費者（`GuiCommandSource` 以 `BlockingQueue` 連接 EDT 與戰鬥執行緒）、
Repository（`GameDataRepository` 管理權威資料與版本快照）、建構子注入（`BattleContext` 注入 `Random`、`BattleLogger`、`CommandSource`）。

## 9. 版本相容
- `data.GameVersion.RULES_VERSION`：戰鬥規則或資料格式有不相容的變更時加 1。規則版本不同時，Client 不同步資料、
  Server 不接受成績，並提示更新程式。重新產生 `resources/test/golden_battle.log` 時也必須同時加 1。
- 存檔格式版本（`DataLoader.SAVE_VERSION`，目前為存檔格式 v2）：`player_save.json` 的欄位有變動時加 1，
  並在載入時把較舊的格式轉換後寫回。
- 協定版本 `pv`（`Protocol.PROTOCOL_VERSION`，目前為 2）：請求或回應的格式有不相容的變更時加 1。

## 10. 文件索引
- [Client 使用手冊](resources/manual/client.md)（遊戲內主畫面「說明」也能閱讀）
- [Server 管理介面手冊](server_data/manual/server.md)（管理介面「說明」頁籤）
- [資料格式說明](server_data/manual/data_format.md)：cards / characters / levels 的欄位、效果系統、驗證規則
- [resources/README.md](resources/README.md)：Client 端資料夾與檔案
- [CHANGELOG.md](CHANGELOG.md)：功能與規則的變更紀錄