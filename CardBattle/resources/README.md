# resources 說明

Client 端的資料夾。全球排行榜與雲端存檔屬於 Server，放在專案根目錄的 `server_data/`，不在這裡。

```
resources/
├─ images/characters/   角色圖示（對應 characters.json 的 iconPath）
├─ images/cards/        卡牌圖示（對應 cards.json 的 iconPath）
├─ manual/client.md     使用手冊（主畫面「說明」顯示的內容；不在資料同步範圍內）
├─ tutorial/            新手教學專用的 cards / characters / levels（格式同 data/；不在資料同步範圍內）
├─ test/                自動化檢查用的基準檔案（遊戲本身不讀）
│  ├─ gamedata/                  檢查專用的 cards / characters / levels（檢查只讀這份，不讀 data/）
│  ├─ golden_battle.log          固定 seed 的基準戰鬥紀錄（以 test/gamedata 產生）
│  └─ legacy_effect_cards.json   使用舊 effectIds 格式的測試卡（驗證舊格式轉換）
└─ data/
   ├─ cards.json        卡牌全集                           ┐
   ├─ characters.json   我方角色／敵方角色／共用預設牌組   ├ 會和 Server 的官方版本同步
   ├─ levels.json       關卡                               ┘
   ├─ sync_state.json   上次從 Server 取得的官方版本與各檔指紋（自動產生，不要手動修改）
   ├─ backup/           同步或修復前自動備份的舊檔（backup/yyyyMMdd-HHmmss/，只保留最近 10 份）
   ├─ player_save.json         玩家存檔
   ├─ personal_history.json    本機個人紀錄
   └─ leaderboard_cache.json   全球排行榜的本機快取
```
請在專案根目錄（有 `resources` 的那一層）執行遊戲。也可以用
`-Dcardbattle.data=資料夾`／`-Dcardbattle.images=資料夾` 指定位置。

`tutorial/` 是新手教學自己的資料：教學的說明文字與固定 seed 的示範情境都依賴這裡的數值，
所以和 `data/` 分開，伺服器更新遊戲資料時不會影響教學。修改後要確認 `AppFlowCheck` 的新手教學檢查仍然通過。

`test/gamedata/` 是檢查的固定基準：調整正式的 `data/` 不會讓檢查失敗，檢查只確認正式資料能正常載入。
只有要改變檢查的基準時，才同時修改 `test/gamedata/` 與對應的檢查。

`golden_battle.log` 只有在刻意改變戰鬥規則、同時把 `RULES_VERSION` 加 1 時，才可以用 `check.GoldenBattleLog` 重新產生；
其他時候和它不同，就代表規則被意外改變了。

## 三個遊戲資料檔
`cards.json`、`characters.json`、`levels.json` 會和 Server 的官方版本同步。欄位、效果系統與驗證規則請看
[資料格式說明](../server_data/manual/data_format.md)。

自己修改這三個檔案做測試是正常的：遊戲啟動時會詢問「同步官方資料」（先備份到 `backup/`）或「保留本機資料」。
選擇保留時照常遊玩，只是成績只記在本機、不會上全球榜。主畫面右下的「檢查遊戲資料」可以逐檔檢查並修復。

## player_save.json（玩家存檔）
遊戲自動讀寫；刪掉就是全新存檔，會重新配發 Tag 與繼承碼。
- `playerName`（1～12 字，不可含 `#`）、`playerTag`（4 位數字，建立時隨機配發）：顯示為 `名稱#Tag`。
- `transferCode`：固定繼承碼 `CB-XXXX-XXXX`，建立存檔時產生，之後永遠不變。
- `clearedLevels`、`unlockedCardIds`、`unlockedCharacterIds`：通關紀錄與已解鎖的卡牌、角色。
  `starterCards` 永遠視為已解鎖；載入時依已通關的關卡補發獎勵角色。
- `decks`：每個角色的 12 張牌組。`activePartyIds`：出戰角色（1～4 人，不可重複）。
- 每次變更都先寫本機檔，再在背景備份到 Server 的雲端存檔（以繼承碼為鍵）。
- 內容不合法的部分在載入時改用預設值並提示；存檔格式 v1 載入時自動轉換成存檔格式 v2 並寫回。

## personal_history.json（本機個人紀錄）
`{"entries": [{id, owner, levelId, turns, timestamp, uploadState, uploadNote, party, replay}]}`
正式關卡每次通關都記一筆（不去重、不覆蓋）。`owner` 是當時存檔的繼承碼，換存檔只看得到自己的紀錄。
- `replay`：seed、每回合的最終配置、資料版本、規則版本，Server 用它重算驗證。
- `uploadState`：`PENDING`（待上傳，之後自動補傳）、`SYNCED`（已上傳）、`REJECTED`（被 Server 拒絕，原因在 `uploadNote`）、
  `LOCAL_ONLY`（只留在本機：本機資料非官方、遊戲程式過舊，或紀錄沒有重播）。
- 只有 `synced` 布林值的紀錄格式：`true` 轉成 `SYNCED`、`false` 轉成 `LOCAL_ONLY`，並寫回目前的格式。

## leaderboard_cache.json（全球排行榜快取）
`{"levels": {"level_1": {"top": [...], "me": {"<繼承碼>": {"rank": 3, "entry": {...}}}}}}`
每次成功向 Server 查詢就覆寫該關；連不上 Server 時改讀這份資料。壞掉或不存在就當作沒有快取。
