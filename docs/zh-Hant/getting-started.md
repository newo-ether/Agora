# 快速開始 { #getting-started }

Agora 支援 Android 8.0 及更高版本。首次使用時可選擇線上服務商或本機模型。

## 安裝 { #install }

可從 F-Droid、Google Play 或 GitHub Releases 安裝。不同分發渠道的功能可能不同；整合 Alpine 沙盒只在 F-Droid 建置中提供。

## 首次設定 { #first-setup }

1. 開啟對話抽屜並進入**設定**。
2. 開啟**服務商**。可以登入 **ChatGPT Account** 或 **DeepSeek Account**，填寫 API 服務商的認證資訊，或[設定本機模型](local-model.md)。歡迎頁也支援帳號登入。
3. 開啟**模型**，同步服務商模型並啟用需要的模型。
4. 回到對話，在底欄選擇模型。
5. 傳送訊息。

請求會直接發往所選服務商設定的端點。參見[服務商](provider.md)、[模型](models.md)和[隱私與安全](privacy.md)。

## 從原始碼建置 { #build-from-source }

目前專案目標為 Android SDK 36，並按儲存庫工作流使用 JDK 21。請安裝 Android Studio 及所需 SDK/NDK 元件，並使用根目錄建置腳本，不要沿用舊的 SDK/JDK 基線。

## 選用設定 { #optional-setup }

- 在[上下文](context.md)中設定上下文與 Compact。
- 在[工具調用](tools.md)中啟用外部工具。
- 在[本機模型](local-model.md)中匯入 GGUF 模型。
- 在[外觀](appearance.md)和[語言](language.md)中調整顯示方式與介面語言。
