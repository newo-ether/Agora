# 常見問題 { #frequently-asked-questions }

## Agora 是否經過自有伺服器轉發聊天？ { #does-agora-operate-a-chat-relay }

不會。對話儲存在本機，聊天請求由裝置直接發往你設定的服務商或端點。更新檢查、主動提交評分或當機報告、網頁搜尋、MCP、嵌入、圖片服務和遠端 Shell 等可選功能會存取各自的目標，詳見[隱私與安全](privacy.md)。

## API 金鑰儲存在哪裡？ { #where-are-api-keys-stored }

機密設定通常使用 Android Keystore 支援的 AES-256-GCM 封裝；舊值可按明文讀取，加密失敗時會為避免丟失資料而回退為明文。備份中明確包含的機密也會在歸檔內部以未加密形式儲存。

## 支援哪些介面語言？ { #which-interface-languages-are-available }

你可以沿用系統語言，也可以在**設定 → 語言**中選擇波蘭語等[支援的語言](language.md)。手冊中缺少譯文的頁面會顯示英文原文。

## 為什麼找不到模型？ { #why-is-a-model-missing }

開啟**設定 → 模型**，同步服務商並啟用模型；也可手動新增自訂模型。請確認服務商認證資訊和 Base URL 有效。

## Compact 會刪除歷史訊息嗎？ { #how-does-compact-affect-my-history }

不會。Compact 增加可見的摘要邊界，原訊息保留。它屬於標準生成，期間傳送的訊息會排入佇列；刪除膠囊會恢復前一個邊界。詳見[上下文](context.md)。

## Conch 是否始終端到端加密？ { #is-conch-always-end-to-end-encrypted }

只有設定 API Key 時才有應用層加密。空 Key 伺服器接收明文 JSON；若 URL 為 HTTPS，則只依賴 TLS。詳見[Shell 設定](shell.md)。

## 所有版本都支援 Alpine 沙盒嗎？ { #are-local-models-available-in-every-build }

支援。Google Play 和 F-Droid 版都支援本機模型，也都可以安裝 [Linux 沙盒](sandbox.md)。只有 F-Droid 版能將共用儲存空間掛載到沙盒中。

## 如何備份？ { #how-do-i-back-up-data }

使用**設定 → 資料控制**。`.agora` 是 ZIP 歸檔，可選擇類別並可選包含機密。詳見[匯入與匯出](import-export.md)。
