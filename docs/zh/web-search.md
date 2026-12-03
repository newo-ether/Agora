# 网络搜索

打开**设置 → 网络搜索**选择后端和结果数。

支持 Brave、Kagi、Serper、Tavily、Exa、SpecStream、SearXNG 与 DuckDuckGo。多数服务需要凭据；SearXNG 需要实例 URL。DuckDuckGo 与 Exa 不需要 API Key：DuckDuckGo 是默认的尽力而为抓取，Exa 走公开的 MCP 端点。

网络搜索默认开启，结果数默认 5，可设置 1–10。

## Exa

Exa 是神经搜索 API，返回网页要点而不是普通摘要。查询同时作为搜索词与排序目标，每条结果的要点成为模型看到的描述。

- **无需 Key。** 搜索发往 Exa 的公开 MCP 端点（`https://mcp.exa.ai/mcp`），作为一次 `web_search_exa` 工具调用。端点以事件流返回，文本块按 `Title:`、`URL:`、`Published:`、`Author:`、`Highlights:` 列出每条结果，结果之间用 `---` 分隔。
- **带 Key。** 在 [dashboard.exa.ai](https://dashboard.exa.ai) 取得 Key 后，该服务改用计费的 REST 端点（`https://api.exa.ai/search`），通过 `x-api-key` 直接以 JSON 请求 `highlights` 内容。

两条路径都会在本地把结果数截到配置的上限。

## SpecStream

SpecStream 是网页搜索 API，每条结果返回摘要与来源 URL。需要在 [specstream.ai](https://specstream.ai) 取得 API Key。

- 搜索以 GET 请求发往 `https://api.specstream.ai/v1/web-search`，带 `Authorization: Bearer <key>`，用 `num` 请求配置的结果数，并用 `speed=fast` 选择快速档。
- 结果从 `data.sources` 读取。每条来源的 `snippet` 成为模型看到的描述；摘要为空时改用拼接后的 `highlights`。
- 出错时把 API 返回的 `error.message`（例如 Key 无效或余额不足）交给模型。

查询会直接发送给所选搜索服务。返回的摘要和链接可作为工具数据保存在对话中，并在代理循环中发送给聊天模型。配额、政策和可用性由外部服务决定。
