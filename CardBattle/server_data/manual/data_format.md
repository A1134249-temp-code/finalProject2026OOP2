# 資料格式說明

## 總覽
遊戲資料由三個 JSON 檔組成，放在 `server_data/gamedata/`：

| 檔案 | 內容 |
|---|---|
| `cards.json` | 卡牌全集：費用、戰鬥骰子、效果 |
| `characters.json` | 我方角色、敵方角色、共用預設牌組、初始卡池 |
| `levels.json` | 關卡：前置條件、敵人（可分多波）、通關獎勵 |

Server 的 `gamedata/` 是唯一的權威來源。Client 的 `resources/data/` 裡也有同名的三個檔案，連線時會自動和 Server 同步。

修改流程：在管理介面「遊戲資料」頁籤的編輯區修改，按「驗證」檢查（不寫任何檔案），通過後按「套用」上線。
也可以直接修改 `gamedata/` 的檔案，再按「重新載入資料」；內容不合法時維持目前的線上版本。
三個檔案會一起驗證，所以跨檔案的修改（例如刪除一張卡，同時拿掉引用它的關卡獎勵）可以一次通過。

本文件中標記為 cards、characters、levels 的 JSON 範例都會被自動化檢查加進對應的陣列並驗證，保證可以直接使用。

## cards.json
格式：`{ "cards": [ 卡牌, 卡牌, ... ] }`

| 欄位 | 必填 | 型別與範圍 | 預設值 | 說明 |
|---|---|---|---|---|
| `id` | 是 | 字串，不可重複 | | 其他檔案用它引用這張卡 |
| `name` | 是 | 字串，不可為空 | | 顯示名稱 |
| `cost` | 是 | 整數，0 以上 | | 使用時消耗的 Cost |
| `iconPath` | 否 | 字串 | 空字串 | 相對於 `resources/images/` 的圖片路徑；沒有圖片時顯示佔位框 |
| `enemyOnly` | 否 | true / false | false | 敵方專用卡，玩家拿不到 |
| `effects` | 否 | 效果陣列 | 沒有效果 | 卡牌層級的效果（見「效果系統」） |
| `dice` | 是 | 骰子陣列，至少 1 顆 | | 戰鬥骰子，由上而下依序使用 |

骰子欄位：

| 欄位 | 必填 | 型別與範圍 | 預設值 | 說明 |
|---|---|---|---|---|
| `type` | 是 | `SLASH` / `PIERCE` / `BLUNT` / `GUARD` / `EVADE` | | 斬擊、突刺、打擊為進攻骰；防禦、閃避為防禦型 |
| `min`、`max` | 是 | 整數，1 <= min <= max | | 擲骰的點數範圍 |
| `counter` | 否 | true / false | false | 反擊骰：交鋒開始時進入反擊池，被單方面攻擊時迎擊 |
| `effects` | 否 | 效果陣列 | 沒有效果 | 骰子層級的效果 |

範例：一顆斬擊骰，命中時讓下一顆骰子點數 +2。

```json cards
{ "id": "sample_slash", "name": "範例斬", "cost": 1, "iconPath": "cards/light_slash.png",
  "dice": [
    { "type": "SLASH", "min": 2, "max": 4,
      "effects": [ { "trigger": "ON_HIT", "action": "power", "value": 2, "target": "NEXT_DICE" } ] },
    { "type": "SLASH", "min": 2, "max": 4 }
  ] }
```

## 效果系統
一條效果 = 時機 × 動作 × 數值 × 對象（× 篩選）：

```json example
{ "trigger": "ON_HIT", "action": "power", "value": 2, "target": "NEXT_DICE", "filter": "ATTACK" }
```

- `trigger`、`action`、`value` 必填；`target` 省略時用動作的預設對象；`filter` 只能搭配骰子對象。
- 列舉值不分大小寫。

觸發時機 `trigger`：

| 值 | 意義 | 卡牌層級 | 骰子層級 |
|---|---|---|---|
| `ON_COMBAT_START` | 戰鬥開始時 | 可 | 不可 |
| `ON_USE` | 卡牌確定執行時 | 可 | 可 |
| `ON_CLASH` | 拼點時（擲骰前） | 可 | 可 |
| `ON_UNOPPOSED` | 單方面攻擊時（擲骰前） | 可 | 可 |
| `ON_HIT` | 命中後 | 可 | 可 |
| `ON_KILL` | 擊殺後 | 可 | 可 |
| `ON_CLASH_WIN` | 拼點勝利後 | 不可 | 可 |
| `ON_CLASH_LOSE` | 拼點落敗後 | 不可 | 可 |

卡牌層級的效果每種時機至多觸發 1 次；骰子層級的擲骰前時機（使用時、拼點時、單方面時）每顆骰子每回合 1 次，擲骰後時機每次發生都觸發。

動作 `action`：

| 值 | 效果 | value | 對象領域 | 預設對象 |
|---|---|---|---|---|
| `power` | 點數修正，持續整個交鋒結算 | 不可為 0，可為負 | 骰子 | `THIS_DICE` |
| `strength` | 下回合獲得強壯（進攻骰點數 + 層數） | 1 以上 | 角色 | `SELF` |
| `bleed` | 施加流血（擲進攻骰時受傷，之後減半） | 1 以上 | 角色 | `OPPONENT` |
| `restore_cost` | 恢復 Cost（不超過上限） | 1 以上 | 角色 | `SELF` |
| `draw` | 抽牌 | 1 以上 | 角色 | `SELF` |

對象 `target`：

| 值 | 領域 | 意義 | 限制 |
|---|---|---|---|
| `SELF` | 角色 | 自己 | |
| `OPPONENT` | 角色 | 對手 | `ON_COMBAT_START` 不可用（沒有對手），請改用 `ALL_ENEMIES` |
| `ALL_ALLIES` | 角色 | 我方全體 | |
| `ALL_ENEMIES` | 角色 | 敵方全體 | |
| `THIS_DICE` | 骰子 | 這顆骰子 | 只限骰子層級 |
| `NEXT_DICE` | 骰子 | 同一張卡的下一顆骰子 | 只限骰子層級 |
| `AFTER_DICE` | 骰子 | 同一張卡之後的所有骰子 | 只限骰子層級 |
| `CARD_DICE` | 骰子 | 本卡所有骰子 | `ON_COMBAT_START` 只能用這個骰子對象 |
| `OPP_THIS_DICE` | 骰子 | 對手的這顆骰子 | 骰子層級的 `ON_USE`、`ON_CLASH`、`ON_CLASH_WIN`、`ON_CLASH_LOSE` |
| `OPP_NEXT_DICE` | 骰子 | 對手的下一顆骰子 | 骰子層級，上一列的時機加上 `ON_HIT` |
| `OPP_CARD_DICE` | 骰子 | 對手本卡所有骰子 | 卡牌層級的 `ON_CLASH`、`ON_HIT`；骰子層級同上一列 |

骰子篩選 `filter`：`ANY`（預設）、`ATTACK`（只限進攻骰）、`DEFENSE`（只限防禦型）。
「下一顆」類的對象是先篩選、再取第一顆。對象不存在時（例如已經沒有下一顆骰子）不做事，戰鬥紀錄寫一行「[無效]」。

想要的效果與寫法：

| 想要的效果 | 寫法（放在哪一層） |
|---|---|
| 命中後抽 1 張牌 | 骰子：`{ "trigger": "ON_HIT", "action": "draw", "value": 1 }` |
| 命中後施加 2 層流血 | 骰子：`{ "trigger": "ON_HIT", "action": "bleed", "value": 2 }` |
| 拼點勝利後下回合強壯 1 層 | 骰子：`{ "trigger": "ON_CLASH_WIN", "action": "strength", "value": 1 }` |
| 使用時恢復 1 點 Cost | 卡牌：`{ "trigger": "ON_USE", "action": "restore_cost", "value": 1 }` |
| 拼點時這顆骰子 +3 | 骰子：`{ "trigger": "ON_CLASH", "action": "power", "value": 3 }` |
| 單方面攻擊時本卡所有骰子 +1 | 卡牌：`{ "trigger": "ON_UNOPPOSED", "action": "power", "value": 1, "target": "CARD_DICE" }` |
| 拼點時對手這顆骰子 -2 | 骰子：`{ "trigger": "ON_CLASH", "action": "power", "value": -2, "target": "OPP_THIS_DICE" }` |
| 命中後下一顆進攻骰 +2 | 骰子：`{ "trigger": "ON_HIT", "action": "power", "value": 2, "target": "NEXT_DICE", "filter": "ATTACK" }` |
| 戰鬥開始時敵方全體流血 1 層 | 卡牌：`{ "trigger": "ON_COMBAT_START", "action": "bleed", "value": 1, "target": "ALL_ENEMIES" }` |
| 擊殺後我方全體抽 1 張牌 | 卡牌：`{ "trigger": "ON_KILL", "action": "draw", "value": 1, "target": "ALL_ALLIES" }` |

舊格式：骰子上的 `effectIds`（`draw_on_hit`、`bleed_on_hit`、`strength_on_clash_win`、`restore_cost`）仍可讀，
載入時自動轉換成相同行為的 `effects`。同一顆骰子不可以同時有 `effectIds` 與 `effects`；新資料請一律用 `effects`。

## characters.json
格式：

```json example
{ "defaultDeck": [ 12 個卡牌 id ],
  "starterCards": [ 卡牌 id, ... ],
  "players": [ 我方角色, ... ],
  "enemies": [ 敵方角色, ... ] }
```

| 欄位 | 規則 |
|---|---|
| `defaultDeck` | 所有我方角色共用的預設牌組（新角色、重設牌組都用它）。必須符合組牌規則：剛好 12 張、同名最多 3 張、只能用 `starterCards` 裡的卡、不可有敵方專用卡 |
| `starterCards` | 初始卡池，玩家一開始就擁有。每種卡只寫一次（不可重複；每種卡放幾張是在 `defaultDeck` 設定）、不可有敵方專用卡 |
| `players` | 我方角色。不可寫 `faction` 與 `deckCardIds`（陣營由所在陣列決定，牌組由玩家編輯）。至少 1 名 |
| `enemies` | 敵方角色。必須有 `deckCardIds`（敵方牌組），引用的卡牌必須存在 |

`players` 與 `enemies` 的 id 不可重複。沒有出現在任何關卡 `rewardCharacterIds` 中的我方角色就是初始角色，至少要有 1 名。

角色欄位：

| 欄位 | 必填 | 型別與範圍 | 預設值 |
|---|---|---|---|
| `id`、`name` | 是 | 字串（name 不可為空） | |
| `hp` | 是 | 整數，1 以上 | |
| `speedMin`、`speedMax` | 是 | 整數，1 <= speedMin <= speedMax | |
| `diceCount` | 是 | 整數，1 以上（每回合的速度骰數量） | |
| `slashRes`、`pierceRes`、`bluntRes` | 否 | 數字，0 以上（受到該屬性傷害的倍率） | 1.0 |
| `maxCost`、`startCost`、`costRegen` | 否 | 整數 | 5、3、2 |
| `iconPath` | 否 | 字串 | 空字串 |
| `deckCardIds` | 敵方必填 | 卡牌 id 陣列 | |

範例：新增一名我方角色（沒有放進任何關卡獎勵，所以是初始角色）。

```json characters
{ "id": "sample_archer", "name": "弓手", "iconPath": "characters/hero.png",
  "hp": 26, "speedMin": 3, "speedMax": 6, "diceCount": 3,
  "slashRes": 1.0, "pierceRes": 1.2, "bluntRes": 1.0 }
```

範例：新增一名敵方角色（有 `deckCardIds` 的範例會加進 `enemies`）。

```json characters
{ "id": "sample_dummy", "name": "稻草人", "hp": 20, "speedMin": 1, "speedMax": 4, "diceCount": 2,
  "deckCardIds": [ "puppet_swing", "puppet_swing", "puppet_swing", "puppet_smash", "puppet_smash", "puppet_smash" ] }
```

## levels.json
格式：`{ "levels": [ 關卡, 關卡, ... ] }`

| 欄位 | 必填 | 說明 |
|---|---|---|
| `id`、`name` | 是 | 關卡 id 不可重複 |
| `prerequisites` | 否 | 前置條件，省略或 `[]` 表示一開始就能玩 |
| `enemies` | 與 `waves` 擇一 | 只有一波時的敵方清單 |
| `waves` | 與 `enemies` 擇一 | 多波次：每個元素是一波的敵方清單 |
| `rewardCardIds` | 否 | 通關獎勵卡牌（不可有敵方專用卡） |
| `rewardCharacterIds` | 否 | 通關獎勵角色（只能是 `players` 裡的角色） |

前置條件：外層陣列是「且」，每個元素可以是一個關卡 id，或「由關卡 id 組成的陣列」表示「擇一」。

| 寫法 | 意義 |
|---|---|
| `[]` | 沒有前置 |
| `["a"]` | 通關 a |
| `["a", "b"]` | a、b 都要通關 |
| `[["a", "b"]]` | a 或 b 任一個通關 |
| `["a", ["b", "c"]]` | a 必須通關，且 b、c 至少通關一個 |

前置關卡必須存在、不可以是自己、不可以形成循環；「擇一」的陣列不可以是空的。

敵方條目：`{ "characterId": "puppet", "name": "木偶A" }`。`characterId` 必須是 `enemies` 裡的角色；
`name` 省略時用角色名稱。每一波 1~4 隻，同一波內（連同我方角色）名稱不可重複，不同波可以重複使用。
關卡不可以覆寫敵方牌組，要不同的牌組請新增一名敵方角色。

我方的 HP、Cost、手牌、牌庫、狀態與回合數會跨波延續；最後一波全滅且我方有人存活才算勝利。

範例：兩波的關卡。

```json levels
{ "id": "sample_level", "name": "範例關卡", "prerequisites": ["level_1", ["level_2", "level_3"]],
  "waves": [
    [ { "characterId": "puppet", "name": "木偶A" }, { "characterId": "puppet", "name": "木偶B" } ],
    [ { "characterId": "puppet_heavy", "name": "木偶A" } ]
  ],
  "rewardCardIds": ["whirl_slash"] }
```

## 驗證規則與常見錯誤
錯誤訊息都帶有檔名與位置。常見的錯誤與實際的訊息：

| 規則 | 訊息範例 |
|---|---|
| JSON 語法 | `cards.json：JSON 語法錯誤（第 10 行第 8 欄）：字串沒有結尾的雙引號` |
| id 不可重複 | `cards.json 的卡牌 id 重複："light_slash"` |
| 骰子點數範圍 | `cards.json: 卡牌 "light_slash".dice[0] 點數範圍不合法：5~4（需 1 <= min <= max）` |
| 骰子屬性 | `cards.json.cards[0].dice[0].type 不合法的屬性 "DODGE"（可用：SLASH / PIERCE / BLUNT / GUARD / EVADE）` |
| 時機名稱 | `cards.json: 卡牌 "plunder_slash" 的 dice[0].effects[0].trigger 不合法的值 "ON_HITT"（可用：[...]）` |
| 動作名稱 | `cards.json: 卡牌 "plunder_slash" 的 dice[0].effects[0].action 未知的動作 id "heal"（可用：[power, strength, bleed, restore_cost, draw]）` |
| 預設牌組 | `characters.json 的 defaultDeck 不符合組牌規則（12 張、同名最多 3 張、只能使用 starterCards 裡的卡）：牌組必須剛好 12 張（目前 13 張）` |
| 初始卡池不可重複 | `characters.json 的 starterCards 有重複的卡牌 "light_slash"（初始卡池每種卡只寫一次；每種卡放幾張是在 defaultDeck 設定）` |
| 引用的卡牌 | `levels.json: 關卡 "level_1" 的 rewardCardIds 引用了不存在的卡牌 "no_such_card"` |
| 前置關卡 | `levels.json: 關卡 "level_2" 的前置關卡 "level_9" 不存在` |
| 每波人數 | `levels.json: 關卡 "level_4" 第 2 波 的敵方人數必須是 1~4 人（目前 5 人）` |

另外會有警告（不影響套用），例如某張卡沒有出現在預設牌組、初始卡池、任何關卡獎勵或敵方牌組中。

刪除某個 id 之前，可以先在編輯區用「檢查引用」找出所有引用它的地方。

## 修改對玩家的影響
- **修改數值**：已上榜的成績不受影響；之後的成績用新版本驗證。
- **刪除卡牌**：玩家同步後，這張卡從已解鎖清單移除；牌組裡有這張卡的角色改回預設牌組，並提示玩家。
- **刪除角色或關卡**：玩家存檔中不存在的 id 會被略過（角色從出戰名單移除、通關紀錄忽略）。已上榜的成績保留。
- **不要修改 id**：改 id 等於「刪除舊的、再新增一個」，玩家會失去原本的卡牌、角色或通關紀錄。要改顯示的名字請改 `name`。
- **版本保留**：每次上線的版本都保留在 `gamedata_versions/`，最多 20 版。玩家離線時錄製的成績，只要錄製時的版本還在保留範圍內就能補傳驗證。
- **還原**：管理介面的版本清單可以把任何保留中的版本重新上線，玩家會照常同步。
