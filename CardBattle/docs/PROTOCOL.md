# 《骰子交鋒（Dice Clash）》Socket 通訊協定規格書

* **協定版本（`PROTOCOL_VERSION`）**：`2`
* **預設伺服器位址**：`127.0.0.1:18888`（支援透過 `--host`、`--port` 與 `-Dcardbattle.server` 調整）
* **適用對象**：遊戲客戶端（`net` / `gui`）與權威伺服器（`server.GameServer`）



---

## 1. 傳輸層與封包規範

本協定建立於標準 TCP Socket（`java.net.Socket` / `ServerSocket`）之上，採「請求－回應（Request–Response）」同步文字協定，並支援單一 TCP 長連線連續收發多筆請求：

* **字元編碼**：一律使用 `UTF-8`。
* **訊息分幀（Framing）**：採用單行 JSON 格式（Line-delimited JSON），每筆請求與回應皆為單一完整 JSON 物件，並以換行符 `\n` 作為結尾。
* **封包大小上限**：單行輸入上限為 **1 MB**，超過上限之異常封包將被伺服器拒絕並斷開連線。
* **版本向下相容判定**：請求中未攜帶 `pv` 欄位時，伺服器一律視為 `pv = 1`。自 `pv = 2` 起強制啟用確定性重播驗證機制，舊版客戶端（`pv < 2`）呼叫 `submit` 時將被拒絕並回傳 `replay_required`。

---

## 2. 通用訊息結構與全域資料版本機制

### 2.1 請求基本格式

所有客戶端請求皆為 JSON 物件，且必須包含字串欄位 `op` 以指定操作類型：

```json
{
  "op": "<操作指令名稱>",
  "pv": 2
}

```

### 2.2 回應基本格式

伺服器針對每筆請求皆會回傳包含布林欄位 `ok` 與字串欄位 `dataVersion` 的 JSON 物件：

* **成功回應**：`"ok": true`，並依指令附帶對應的結果欄位。
* **失敗回應**：`"ok": false`，並固定附帶錯誤識別碼與可讀說明：

```json
{
  "ok": false,
  "error": "錯誤代碼",
  "message": "給人看的說明",
  "dataVersion": "<伺服器目前資料版本>"
}

```

### 2.3 全域 `dataVersion` 熱更新觸發機制

無論請求成功或失敗，伺服器在**每一筆回應**中都會隨附 `"dataVersion"`（目前線上的權威遊戲資料版本指紋）。客戶端收到任何回應時，若比對發現該值與本機當前載入的資料版本不一致，便會自動在背景執行緒觸發資料同步流程，使線上的客戶端無須重啟程式即可取得最新遊戲資料。

---

## 3. 安全防護、限流與驗證流程

### 3.1 身分識別與存取控制

* **繼承碼（Inheritance Code）**：玩家以本機存檔配發之固定繼承碼（格式為 `CB-XXXX-XXXX`）作為雲端存檔與榜單身分的識別憑證。
* **免憑證公開指令**：`manifest` 與 `fetch_file` 不需要攜帶繼承碼即可呼叫。
* **檔案下載白名單**：`fetch_file` 僅允許讀取伺服器權威目錄（`server_data/gamedata/`）內的指定核心檔案，拒絕任何路徑穿越或非授權檔名（回傳 `forbidden_file`）。



### 3.2 速率限制（Rate Limiting）

* `top`、`manifest` 與 `fetch_file` 共用查詢限流器，預設限制為**單一 IP 每分鐘最多 60 次請求**（可透過伺服器啟動參數 `--query-limit` 調整）；成績上傳亦有獨立頻率保護。
* 觸發限流時伺服器回傳 `rate_limited`，客戶端會將該筆待上傳紀錄保留為 `PENDING` 狀態，待稍後自動重試。

### 3.3 成績上傳（`submit`）七階段驗證管線

為防範竄改數值或偽造封包刷榜，伺服器收到 `submit` 請求後，依「運算成本由低到高」執行七道連續檢查，任一關卡失敗即刻中止並回傳對應錯誤碼：

1. **重播存在性檢查**：確認協定版本 `pv >= 2` 且附帶 `replay` 物件（否則回傳 `replay_required`）。
2. **重播結構與規模上限檢查**：驗證 JSON 結構合法，且總回合數 $\le 200$（否則回傳 `replay_too_long`）、每回合指令數 $\le 32$（否則回傳 `replay_invalid`）。
3. **戰鬥規則版本檢查**：比對 `replay.rules` 與伺服器目前之 `RULES_VERSION` 是否一致（否則回傳 `client_outdated`）。
4. **資料版本有效性檢查**：確認 `replay.dataVersion` 屬於伺服器現行版本或保留中的歷史快照（最多保留最近 20 版，否則回傳 `data_version_unknown`）。


5. **成績與編隊格式檢查**：驗證關卡存在（`invalid_level`）、出戰隊伍為 1～4 名合法我方角色、牌組符合 12 張與同名上限規範、回合數介於 1～200（`invalid_score`），以及玩家名稱未被他人佔用（`name_taken`）。
6. **進度與解鎖條件檢查**：以伺服器排行榜上的既有通關紀錄為依據，驗證玩家是否已通關前置關卡，且隊伍與牌組中未包含尚未取得的角色或卡牌（否則回傳 `progress_locked`）。
7. **確定性重播無頭重算**：伺服器以錄製當時的遊戲資料版本、玩家陣容與 `replay.seed` 建立無頭戰局，依序灌入 `replay.turns` 指令重算整場戰鬥，驗證所有指令皆合法（`replay_illegal`）、單場運算不超過 3 秒（`replay_timeout`），且最終結果必為我方勝利、總回合數與上傳值完全一致、無多餘未消耗指令（`replay_mismatch`）。



---

## 4. 指令規格明細

### 4.1 `submit` — 上傳通關成績與確定性重播

將通關紀錄連同戰鬥隨機種子與每回合最終指令序列上傳至伺服器進行重播驗證與排榜。

* **請求格式**：

```json
{
  "op": "submit",
  "pv": 2,
  "code": "CB-1A2B-3C4D",
  "entry": {
    "levelId": "level_1",
    "playerName": "勇者",
    "turns": 4,
    "party": [
      { "characterId": "hero", "deck": ["slash_basic", "..."] }
    ]
  },
  "replay": {
    "v": 1,
    "rules": 1,
    "seed": 847291045123456,
    "dataVersion": "a3f8c9...（64 位十六進位 SHA-256 指紋）",
    "turns": [
      [
        [0, 0, "slash_basic", 0],
        [1, 2, "guard_basic", 0]
      ]
    ]
  }
}

```

* **`replay` 欄位定義（`data.ReplayCodec`）**：

| 欄位 | 型別 | 說明 |
| --- | --- | --- |
| `v` | `int` | 重播編碼格式版本（目前為 `1`）。 |
| `rules` | `int` | 錄製時的戰鬥規則版本（`GameVersion.RULES_VERSION`）。 |
| `seed` | `long` | 本場戰鬥初始化的單一亂數種子。 |
| `dataVersion` | `string` | 錄製當時所使用的遊戲資料正規化 SHA-256 指紋（64 位十六進位字串）。 |
| `turns` | `array` | 二維動作陣列；外層為各回合，內層為該回合確認交鋒時的最終速度骰配置清單，每筆配置固定為 `[我方骰索引, 手牌編號, 卡牌id, 敵方骰索引]`。 |

* **成功回應範例**：

```json
{
  "ok": true,
  "result": "ADDED",
  "verified": true,
  "dataVersion": "a3f8c9..."
}

```

---

### 4.2 `top` — 查詢關卡排行榜與個人名次

查詢指定關卡的前 $N$ 名排行榜，並同時取得請求者（依 `code` 識別）的目前名次與最佳紀錄。

* **請求格式**：

```json
{
  "op": "top",
  "levelId": "level_1",
  "limit": 10,
  "code": "CB-1A2B-3C4D"
}

```

* **成功回應範例**（榜單中每筆紀錄皆附帶 `verified` 標記是否經過重播驗證）：

```json
{
  "ok": true,
  "top": [
    {
      "rank": 1,
      "playerName": "勇者",
      "turns": 4,
      "verified": true,
      "dataVersion": "a3f8c9...",
      "party": [ "..." ]
    }
  ],
  "myRank": 1,
  "mine": {
    "rank": 1,
    "playerName": "勇者",
    "turns": 4,
    "verified": true
  },
  "dataVersion": "a3f8c9..."
}

```

---

### 4.3 `backup` — 雲端存檔備份

將本機玩家存檔（`player_save.json` 內容）上傳至伺服器，並綁定於指定的繼承碼下。

* **請求格式**：

```json
{
  "op": "backup",
  "code": "CB-1A2B-3C4D",
  "save": {
    "inheritanceCode": "CB-1A2B-3C4D",
    "playerName": "勇者",
    "clearedLevels": ["level_1"],
    "unlockedCharacters": ["hero"],
    "unlockedCards": ["..."],
    "activePartyIds": ["hero"],
    "decks": { "..." : ["..."] }
  }
}

```

* **成功回應範例**：

```json
{
  "ok": true,
  "dataVersion": "a3f8c9..."
}

```

---

### 4.4 `restore` — 雲端存檔還原

透過繼承碼從伺服器取回先前備份的最新雲端存檔，用於跨裝置或重裝後還原遊戲進度。

* **請求格式**：

```json
{
  "op": "restore",
  "code": "CB-1A2B-3C4D"
}

```

* **成功回應範例**：

```json
{
  "ok": true,
  "save": {
    "inheritanceCode": "CB-1A2B-3C4D",
    "playerName": "勇者",
    "clearedLevels": ["level_1"]
  },
  "dataVersion": "a3f8c9..."
}

```

---

### 4.5 `manifest` — 查詢權威遊戲資料清單

客戶端於啟動、手動點擊「檢查遊戲資料」或偵測到 `dataVersion` 變更時呼叫，取得伺服器當前規則版本、整體資料版本與各設定檔的指紋清單。

* **請求格式**：

```json
{
  "op": "manifest",
  "pv": 2
}

```

* **成功回應範例**：

```json
{
  "ok": true,
  "pv": 2,
  "rulesVersion": 1,
  "version": "a3f8c9...",
  "files": [
    { "name": "cards.json", "hash": "4f21b0...", "size": 4155 },
    { "name": "characters.json", "hash": "91c4e2...", "size": 2048 },
    { "name": "levels.json", "hash": "7d08a1...", "size": 3120 }
  ],
  "dataVersion": "a3f8c9..."
}

```

---

### 4.6 `fetch_file` — 下載權威遊戲資料檔

當客戶端比對 `manifest` 發現特定檔案雜湊值不一致時，依白名單檔名下載該檔案之完整內容，驗證雜湊無誤後原子寫入本機並執行熱重載。

* **請求格式**：

```json
{
  "op": "fetch_file",
  "name": "cards.json"
}

```

* **成功回應範例**：

```json
{
  "ok": true,
  "name": "cards.json",
  "hash": "4f21b0...",
  "content": "{ ... 完整 JSON 檔案字串內容 ... }",
  "dataVersion": "a3f8c9..."
}

```

---

## 5. 錯誤代碼與重試策略總表

當伺服器回傳 `"ok": false` 時，客戶端依據 `error` 欄位判斷該錯誤是否屬於暫時性問題（`RETRYABLE`）：**可重試**之錯誤在成績上傳失敗時會保留為 `PENDING` 狀態，待下次連線或冷卻後自動補傳；**不可重試**之錯誤則直接標記拒絕並向玩家顯示 `message` 說明。

| 錯誤代碼（`error`） | 可重試 | 觸發時機與原因說明 |
| --- | --- | --- |
| `bad_request` | 否 | 請求非合法 JSON 格式、缺少必要欄位或欄位型別錯誤。 |
| `bad_code` | 否 | 繼承碼格式不符規範（非 `CB-XXXX-XXXX`）。 |
| `code_mismatch` | 否 | `backup` 請求中，存檔內容記載的繼承碼與外層請求的 `code` 不一致。 |
| `not_found` | 否 | `restore` 查詢的繼承碼在伺服器端找不到對應的雲端存檔。 |
| `invalid_level` | 否 | `submit` 或 `top` 指定的 `levelId` 在伺服器遊戲資料中不存在。 |
| `invalid_score` | 否 | 成績基本格式驗證失敗（出戰人數非 1～4 人、牌組不符 12 張或同名上限規則、回合數不在 1～200 範圍內）。 |
| `name_taken` | 否 | 上傳的玩家名稱已被其他繼承碼帳號註冊使用。 |
| `rate_limited` | **是** | 單一 IP 於一分鐘內的請求次數超過伺服器設定之速率上限。 |
| `replay_required` | 否 | `submit` 請求未攜帶 `replay` 物件，或協定版本 `pv < 2`。 |
| `replay_invalid` | 否 | `replay` 內部結構缺失、型別錯誤，或單一回合記錄超過 32 筆配置指令。 |
| `replay_too_long` | 否 | `replay` 記錄的總回合數超過 200 回合上限。 |
| `replay_illegal` | 否 | 伺服器重算時發現手牌索引與 `卡牌id` 不符，或該指令違反戰鬥規則（如 Cost 不足、目標無效）。 |
| `replay_mismatch` | 否 | 伺服器重算結束後，結果並非我方勝利、實際回合數與上傳值不同，或尚有未消耗的剩餘指令。 |
| `replay_timeout` | 否 | 單場重播無頭重算執行時間超過 **3 秒** 上限。 |
| `data_version_unknown` | 否 | `replay.dataVersion` 既非伺服器目前線上版本，也不在保留的歷史快照範圍內。 |
| `progress_locked` | 否 | 伺服器榜單中查無前置關卡的通關紀錄，或隊伍／牌組使用了尚未解鎖的角色與卡牌。 |
| `client_outdated` | 否 | `replay.rules` 與伺服器當前的戰鬥規則版本（`RULES_VERSION`）不相符，需更新客戶端程式。 |
| `server_busy` | **是** | 伺服器同時進行重播驗證的執行緒佇列已滿，無法立即處理。 |
| `forbidden_file` | 否 | `fetch_file` 請求的檔案名稱不在允許下載的白名單內。 |
| `server_error` | **是** | 伺服器處理請求期間發生未預期的內部例外狀況。 |

---