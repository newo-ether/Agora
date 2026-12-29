# API 服務商 { #api-providers }

開啟**設定 → 服務商**，再選擇一個服務商編輯其端點、協定、認證資訊或本機模型。

## 內置服務商 { #built-in-providers }

Agora 包含 OpenAI、Anthropic、Google Gemini、DeepSeek、DashScope/通義千問、OpenRouter、OpenCode Go、TrustedRouter、Groq、Ollama 和本機模型。服務商的模型目錄和端點行為可能獨立變化。

對於遠端服務商，未儲存覆蓋值時，Base URL 輸入框會顯示目前生效的內置預設值。沒有內置端點的服務商可能只顯示占位提示；留空時會在存在預設值的情況下回到服務商預設位址。Base URL 編輯會在停止輸入 500 ms 後自動儲存，沒有單獨的儲存操作。

### 帳號登入 { #account-sign-in }

選擇 **ChatGPT Account** 或 **DeepSeek Account**，按提示登入相應服務。ChatGPT Account 始終使用 Responses API。可用模型、思考強度和服務檔位取決於服務商和模型。**Fast** 調整服務檔位，思考強度單獨設定。

## 自訂服務商 { #custom-providers }

自訂端點可選擇 OpenAI 相容、Google 或 Anthropic 協定。請設定與伺服器符合的 Base URL 和協定。模型同步按所選協定執行；無法發現時仍可手動新增模型。

**Responses API**會從 Chat Completions 切換到服務商的 `/responses` 端點。它僅用於內置 OpenAI 服務商，以及使用 OpenAI 相容協定的自訂服務商。

## OpenAI 提示詞快取 { #api-keys }

OpenAI 和 ChatGPT Account 會在同一對話的普通輪次和工具調用中，將相同的對話 ID 作為 `prompt_cache_key` 傳送。自訂 OpenAI 相容端點可以在**高級 → 快取**中控制這個欄位。關閉時省略該欄位，保留端點原有的系統訊息格式。

對於 GPT-6.2 及更高版本，Agora 會把可重複使用的提示詞放在開頭的開發者訊息中。OpenAI 和開啟快取的自訂端點在兩種 API 下都使用這一布局。能重複使用多少輸入由伺服器端決定，更換模型、調整工具或修改開頭的指令都可能減少快取命中。參見 [OpenAI 提示詞快取說明](https://developers.openai.com/api/docs/guides/prompt-caching)。

## API Key { #openai-prompt-caching }

同一服務商可儲存多個命名 API Key。選擇某個 Key 旁的單選按鈕即可將其設為該服務商的活動 Key；各 Key 可獨立新增、編輯和刪除。

API Key 儲存在偏好設定而非 Room 對話資料庫中。`SecretCrypto` 通常使用 Android Keystore AES-256-GCM 封裝；舊明文仍可讀取，加密失敗時會為避免丟失資料而回退為明文。請求只會在需要時把活動認證資訊傳送到已設定目的地。實際伺服器由 Base URL 決定，請仔細核對自訂端點。

## Anthropic 快取 { #anthropic-cache }

內置 Anthropic 服務商和使用 Anthropic 協定的自訂服務商，會在 API Key 下方顯示**高級**分組。**快取**預設開啟，開啟後可在**快取時長**中選擇 **5m** 或 **1h**，預設 **1h**。修改按服務商立即儲存。

關閉快取會省略 Agora 請求中的頂層 `cache_control` 標記，並保留已選時長供再次開啟時使用。這不會關閉中轉服務自行新增的快取。可讓時長與中轉策略保持一致，或在中轉管理快取時關閉 Agora 的標記。自訂服務商切換到其他協定後會隱藏這些控件，但不會清除已儲存的值。

## 本機模型 { #local-models }

**本機**服務商可從 GGUF 檔案匯入聊天模型。每個條目包含模型 ID、別名、上下文大小、Temperature、Top P 和最大輸出 Token。可選的視覺投影檔案（`.mmproj`）用於增加視覺能力，並會在模型行顯示標記。

在“高級”中使用**模型空閑保留**設定未使用的本機模型在卸載前繼續駐留記憶體的時間。刪除本機條目會刪除由應用持有的模型與投影檔案副本；編輯時替換或移除投影檔案，會清理舊的投影檔案副本。

匯出時可選擇包含服務商機密，但這些值在歸檔內部未加密。詳見[模型](models.md)、[本機模型](local-model.md)、[匯入與匯出](import-export.md)和[隱私與安全](privacy.md)。
