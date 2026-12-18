# 骰子交鋒（Dice Clash）

> **專案狀態：已完成，不再維護。** 這是 2026 年的物件導向程式設計 II 課程期末專案，最終版本為 [v1.1.0](https://github.com/A1134249-temp-code/finalProject2026OOP2/releases/tag/v1.1.0)。repo 已封存，只能瀏覽。

單人回合制的骰子對決卡牌遊戲，分成 Client 與 Server，以純 Java 17+ 撰寫，只用 JDK 標準庫。

- 遊戲說明、編譯與執行：[CardBattle/README.md](CardBattle/README.md)
- 版本紀錄：[CardBattle/CHANGELOG.md](CardBattle/CHANGELOG.md)
- 系統架構：[CardBattle/docs/ARCHITECTURE.md](CardBattle/docs/ARCHITECTURE.md)
- AI 使用報告：[CardBattle/docs/AI使用報告.md](CardBattle/docs/AI使用報告.md)

## 開發過程
初版完成後放上 GitHub，之後的修改都透過 Pull Request 進行：

- **開發規範**：[CONTRIBUTING.md](CONTRIBUTING.md) 規定分支與合併方式、不可提交的檔案、PR 的範圍、程式碼與遊戲資料的規則、測試規則。
- **自動檢查**：每個 PR 都會在 GitHub Actions（Windows）上檢查有沒有提交個人資料或大型檔案，並執行 13 支檢查程式（`CardBattle/run_checks.ps1`）。
- **審查與拆分**：組員一次提交了 15 項改動的 PR #1，依「一個 PR 只做一件事」拆成 #4～#13，逐項審查、補上測試後合併。每個 PR 的說明都記錄了目的、改動、驗證方式與決定。

## 授權與聲明
- 本專案為課程作業，程式碼與文件的著作權屬於作者群，**僅供瀏覽與學習參考**；未經作者同意，請勿複製、修改或散布，也請勿作為課程作業繳交。
- 遊戲的速度骰與拼點機制參考 Project Moon 的《廢墟圖書館》（Library of Ruina）。本專案為非官方的致敬作品，與 Project Moon 無任何關係；《廢墟圖書館》的名稱與相關權利屬於原權利人。卡牌、角色、關卡與文字皆為本專案原創。
- 圖片素材因授權無法逐一確認，不包含在 repo 與發布檔案中。