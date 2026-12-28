# 网络搜索

打开**设置 → 网页搜索**选择后端和结果数。

输入框菜单也会根据模型显示提供商托管的搜索。**OpenAI Search** 使用 Responses，支持 ChatGPT Account。**DeepSeek Search** 支持 DeepSeek 和 DeepSeek Account。**Google Search** 使用 Gemini 的搜索接地功能。带提供商标签的开关与通用的**网络搜索**工具分别控制。

支持 Brave、Kagi、Serper、Tavily、Exa、DeepSeek、SearXNG 与 DuckDuckGo。多数服务需要凭据；SearXNG 需要实例 URL。DuckDuckGo 与 Exa 不需要 API Key：DuckDuckGo 是默认的尽力而为抓取，Exa 走公开的 MCP 端点。

网络搜索默认开启，结果数默认 5，可设置 1–10。

## DeepSeek

独立的 DeepSeek 搜索 API（`https://api.deepseek.com/v1/tools/search`）需要 [DeepSeek 平台](https://platform.deepseek.com/api_keys) 的密钥。可在**设置 → 网页搜索**中单独填写，也可开启**使用已保存的 DeepSeek 密钥**，复用 DeepSeek 提供商当前选中的密钥。开启后，单独填写的密钥会保留。若提供商密钥不可用，需关闭复用才能重新使用单独填写的密钥。仅登录 DeepSeek Account 无法代替 API 密钥。

作为通用的网络搜索提供商，它适用于任意聊天模型。输入框菜单中的 **DeepSeek Search** 开关则是仅在 DeepSeek 模型上可用的提供商托管服务端工具。DeepSeek 按成功的搜索 API 请求计费；价格与查询运算符见 [DeepSeek 搜索与抓取指南](https://api-docs.deepseek.com/zh-cn/guides/search/)。

## Exa

Exa 是神经搜索 API，返回网页要点而不是普通摘要。查询同时作为搜索词与排序目标，每条结果的要点成为模型看到的描述。

- **无需 Key。** 搜索发往 Exa 的公开 MCP 端点（`https://mcp.exa.ai/mcp`），作为一次 `web_search_exa` 工具调用。端点以事件流返回，文本块按 `Title:`、`URL:`、`Published:`、`Author:`、`Highlights:` 列出每条结果，结果之间用 `---` 分隔。
- **带 Key。** 在 [dashboard.exa.ai](https://dashboard.exa.ai) 取得 Key 后，该服务改用计费的 REST 端点（`https://api.exa.ai/search`），通过 `x-api-key` 直接以 JSON 请求 `highlights` 内容。

两条路径都会在本地把结果数截到配置的上限。

查询会直接发送给所选搜索服务。返回的摘要和链接可作为工具数据保存在对话中，并在代理循环中发送给聊天模型。配额、政策和可用性由外部服务决定。
