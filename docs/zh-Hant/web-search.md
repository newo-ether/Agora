# 網頁搜尋 { #web-search }

開啟**設定 → 網頁搜尋**選擇後端和結果數。

輸入框選單也會根據模型顯示服務商托管的搜尋。**OpenAI Search** 使用 Responses，支援 ChatGPT Account。**DeepSeek Search** 支援 DeepSeek 和 DeepSeek Account。**Google Search** 使用 Gemini 的搜尋接地功能。帶服務商標籤的開關與通用的**網頁搜尋**工具分別控制。

## 搜尋服務商 { #providers }

支援 Brave、Kagi、Serper、Tavily、Exa、DeepSeek、SearXNG 與 DuckDuckGo。多數服務需要認證資訊；SearXNG 需要執行個體 URL。DuckDuckGo 與 Exa 不需要 API Key：DuckDuckGo 是預設的盡力而為抓取，Exa 走公開的 MCP 端點。

網頁搜尋預設開啟，結果數預設 5，可設定 1–10。

## DeepSeek { #deepseek }

DeepSeek 獨立搜尋需要 [API 金鑰](https://platform.deepseek.com/api_keys)。你可以另行輸入搜尋金鑰，或開啟**使用已儲存的 DeepSeek 金鑰**，使用 DeepSeek 服務商目前選用的金鑰。原先的搜尋金鑰會保留。若服務商金鑰無法使用，請關閉此選項以切回搜尋金鑰。僅登入 DeepSeek Account 無法取代 API 金鑰。

## Exa { #exa }

Exa 是神經搜尋 API，傳回網頁要點而不是普通摘要。查詢同時作為搜尋詞與排序目標，每條結果的要點成為模型看到的描述。

- **無需 Key。** 搜尋發往 Exa 的公開 MCP 端點（`https://mcp.exa.ai/mcp`），作為一次 `web_search_exa` 工具調用。端點以事件流傳回，文字塊按 `Title:`、`URL:`、`Published:`、`Author:`、`Highlights:` 列出每條結果，結果之間用 `---` 分隔。
- **帶 Key。** 在 [dashboard.exa.ai](https://dashboard.exa.ai) 取得 Key 後，該服務改用計費的 REST 端點（`https://api.exa.ai/search`），透過 `x-api-key` 直接以 JSON 請求 `highlights` 內容。

兩條路徑都會在本機把結果數截到設定的上限。

## 資料流向 { #data-flow }

查詢會直接傳送給所選搜尋服務。傳回的摘要和連結可作為工具資料儲存在對話中，並在代理迴圈中傳送給聊天模型。配額、政策和可用性由外部服務決定。
