# 嵌入 / RAG { #embedding-rag }

嵌入模型把對話文字轉換為向量，供語義對話搜尋使用。請在**設定 → 對話搜尋**中設定。

## 服務商與預設 { #providers-and-presets }

目前預設包括：

- OpenAI：`text-embedding-3-small`、`text-embedding-3-large`、`text-embedding-ada-002`
- Mistral：`mistral-embed`
- Voyage AI：`voyage-3-large`、`voyage-3-lite`、`voyage-code-3`
- SiliconFlow：`BAAI/bge-m3`、`BAAI/bge-large-en-v1.5`
- OpenRouter 的 OpenAI 嵌入模型路由
- Ollama、本機嵌入模型或自訂端點

遠端嵌入使用所選服務商的認證資訊和 Base URL，待嵌入文字會離開裝置；本機嵌入留在裝置上。

## RAG 控制 { #rag-controls }

- 上下文範圍：4–32 個對話步驟，步長 4
- 結果數：5–30，步長 5
- 相似度閾值：0–1，預設 0.5

更換嵌入模型後，舊索引可能需要重新生成。詳見[對話搜尋](search.md)和[隱私與安全](privacy.md)。
