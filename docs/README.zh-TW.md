# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · 繁體中文 · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

專為三星 One UI 主螢幕打造的 Vector / LSPosed 模組，可自訂主螢幕與應用程式抽屜文字色彩、最近使用的應用程式、動態桌布連動、音量面板配色及快速面板尺寸。

最新的已簽署正式版 APK 可從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) 下載。

安裝需要搭載 Android 15（API 35）以上的 64 位元（`arm64-v8a`）Galaxy 裝置。相容的 Android 15／16 裝置可使用解鎖動畫、動態桌布換頁通知與時鐘左側日期（Android 16 亦支援解鎖桌布動畫）；其餘完整功能面向 Android 17 以上。

主螢幕應用程式名稱與底部搜尋欄可依文字周圍背景明暗個別選用黑色或白色（同一頁明暗處互不影響），不變更狀態列色彩。自 0.21.52 起，玻璃效果已獨立移至 [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools)。Android 17+ 裝置另支援 **操作時優先 120 Hz**、啟動／關閉／手勢返回／最近應用程式即時卡片動畫輕量化，以及閒置快取釋放與低記憶體保活（初期改善請見 [0.21.235 發行說明](releases/0.21.235.md)）。

## 設定導覽

全新 Material 3 設定介面保留所有功能並整理為 4 個分頁：

| 分頁 | 可調整項目 |
|---|---|
| 主螢幕 | **標籤配色與桌布** 預覽、**動畫與行為**（返回資料夾、回主頁去模糊、解鎖動畫）、**最近使用**（即時顯示與焦點通知）、**DIY Home**（對齊儲存與診斷）、**記憶體與快取**（最近縮圖保留數 2–20，預設 5） |
| 顯示 | **快速面板版面** 與開啟 Galaxy Glass Tools、**System UI**（音量面板配色、日期位置、操作時 120 Hz）、**桌布與樣式** 動態預覽 |
| 狀態 | 檢視各目標程序運作狀態與 root 權限 |
| 設定 | 應用程式主題、**Material You**、語言切換、重啟／更新目標、重設當機保護、授權與說明 |

## 支援語言

應用程式介面支援以下 **10 種語言**：

- English (`en`)、日本語 (`ja`)、한국어 (`ko`)、简体中文 (`zh-CN`)、繁體中文 (`zh-TW`)、Русский (`ru`)、Português (Brasil) (`pt-BR`)、Bahasa Indonesia (`id`)、Türkçe (`tr`)、Español (`es`)

預設跟隨系統語言，可透過應用程式內 **設定 → 語言** 選擇器，或在 Android 13+ **設定 → 應用程式 → One UI Home Tweaks → 語言** 個別切換。

## 主要功能

| 功能 | 說明 |
|---|---|
| 主螢幕與抽屜文字色彩 | 依位置自動／桌布整體色自動／黑／白／One UI 預設；抽屜支援原廠自動、黑或白 |
| 防止鄰近圖示消失／回主頁去模糊 | 修正 Home Up 返回動畫誤隱藏圖示（預設開啟）；回主頁時關閉圖示與小工具模糊並保留桌布模糊（預設關閉） |
| 最近使用即時顯示與焦點通知 | Android 17 手勢下即時顯示最後一個應用程式（實驗性，預設關閉）；焦點通知支援預設／通知／不通知（不通知需搭配 MultiStar，無須逐一加入遊戲範圍） |
| 隱藏搜尋圈／隱藏主頁橫條 | 僅隱藏專用搜尋工作（預設開啟）；僅於手勢導覽時隱藏最近使用底條 |
| DIY Home 圖示對齊與保護 | 維持小工具／貼紙自由擺放同時將應用程式與資料夾對齊格線，支援儲存配置、避免重疊與旋轉保護／診斷記錄 |
| 資料夾返回與動態桌布連動 | 可選上滑返回原資料夾；頁碼通知（含 Home Up 自由模式）、桌布與樣式即時預覽、MultiplePictureWallpaper 直向鎖定 |
| 快速面板／音量面板／狀態列日期 | Android 16 風格共用背景與條／按鈕尺寸 25–200% 調整；音量面板主題（含 Sound Assistant）；將顯示中的日期移至時鐘左側 |

## 系統需求與安裝

- Android 15（`minSdk 35`）以上 `arm64-v8a` Samsung Galaxy（`targetSdk 37`，完整功能需 Android 17 / One UI 9+）。
- 支援 modern libxposed API 102 的 Xposed 環境（如 Vector，不支援 legacy API 82）。
- 應用程式內重新載入程序與重設當機保護需要既有 root 環境。從 One UI Live Colors 移轉請參閱 [移轉說明（日文）](package-migration.md)。

1. 從 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest) 安裝已簽署的正式版 APK。
2. 於 Vector 啟用模組並依需求勾選目標：
   - **One UI 主螢幕** (`com.sec.android.app.launcher`)：解鎖動畫、去模糊、120 Hz（主螢幕）、文字配色、換頁通知、DIY Home、最近使用即時顯示與隱藏橫條
   - **System UI** (`com.android.systemui`)：快速面板、音量面板、時鐘左側日期、120 Hz（通知列）
   - **桌布與樣式** (`com.samsung.android.app.dressroom`)：動態桌布預覽
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`)：直向鎖定與旋轉修正（選用）
   - **Android 系統** (`system`)：最近使用焦點通知、主螢幕／最近使用記憶體保留與縮圖上限（詳見 [設計與限制（日文）](recents-focus.md)）
3. 透過 **設定 → 重啟或更新目標** 重新載入目標程序，並於 **狀態** 確認生效。

正式版 APK 透過限定 `arm64-v8a`、R8 縮減程式碼與資源、依功能拆分 DexKit 設定檔及 `localeFilters`（僅保留 10 種語言）降低體積與記憶體占用。開發人員動畫倍率、個別應用程式音訊播放與原廠應用程式清單加速由 [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools) 負責。

## 疑難排解與授權

目標連續啟動當機時，`CrashGuard` 與 `SystemServerCrashGuard` 會自動暫停該目標 Hook（不含背景 ANR），版本變更時自動重設，亦可於 **設定 → 當機保護 → 重設當機保護** 手動解除。回報問題請至 [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues)。

原創程式碼採用 [MIT License](../LICENSE)，第三方函式庫授權詳見 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) 與應用程式內 **設定 → 授權**。

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
