# Web Search Product Contract

Status: authoritative, 2026-12-23.

This contract owns Agora's generic Web Search provider settings and execution, plus the boundary
between that feature and provider-hosted native web search.

## 1. Terms and product boundary

Agora has two distinct capabilities:

- Generic Web Search is a tool executed by `WebSearchToolProvider` using the provider selected on
  the Web Search settings page. Its DeepSeek provider uses DeepSeek's standalone Search API with
  its own key by default and works regardless of the selected chat model.
- Native provider-hosted search uses the selected model provider's transport.
  OpenAI, ChatGPT Account and compatible Responses endpoints use `web_search`.
  DeepSeek and DeepSeek Account use `deepseek_web_search`. Gemini uses Google Search grounding.

Native provider-hosted search is not a generic Web Search provider. It must not gain a second
standalone provider row, credential, base URL, request adapter, or compatibility path.
Native DeepSeek server tools and the generic DeepSeek Search API remain separate.
The generic tool calls the standalone endpoint even when the user opts in to sharing a key.

### DeepSeek Chat Completions

Both DeepSeek transports use the same [web tool protocol](https://api-docs.deepseek.com/guides/web_tools/).
Expose the native switch on `deepseek-flash`. The composer keeps the saved preference but shows
it inactive with a Thinking prerequisite when Thinking is off. Preserve local tools and the
selected thinking mode. The final serializer must never mix client functions with the type-only
`{"type":"deepseek_web_search"}` declaration in non-thinking mode. The protocol also accepts
server-only search without thinking. The model decides whether to search.

Associate `choices[].server_tool_event` progress by call ID. The terminal
`delta.server_tool_calls` snapshot supplies replay state and can reconstruct missing progress.
Project one display-only `deepseek_search` segment per call and normalize `delta.annotations`
from Unicode code points to UTF-16 anchors. Never authorize a client call from server events.
Keep raw steps separate from visible results and scope replay to the originating provider and
model. Preserve step reasoning inside its step and only the trailing reasoning on the answer.

## 2. Generic provider contract

The generic provider dialog must expose providers in this exact order:

1. DuckDuckGo
2. Brave
3. Kagi
4. Serper
5. Tavily
6. Exa
7. DeepSeek
8. SearXNG

DeepSeek uses the standalone Search API (`POST https://api.deepseek.com/v1/tools/search`) with
the Web Search `Authorization: Bearer` key, sends `query` and the clamped `count`, and maps
`results` in order up to the configured count. `summary` supplies the model-facing `description`
(or `snippet` when summary is absent); `snippet` remains available for display. A missing key
fails through the provider-specific `no_api_key` path. The DeepSeek row can opt in to
using the active DeepSeek API key from Provider settings, or its sole key when there is
no active ID. Resolve this at request admission. Never use DeepSeek Account credentials,
an unrelated provider, another base URL or a service tier. Preserve the dedicated key
when reuse is on. A missing or ambiguous selection must not silently switch credentials.
Read the opt-in flag, Provider address, active ID and keys from one preferences revision.
An unset address uses the built-in default. An explicit address must resolve to the official
HTTPS base `https://api.deepseek.com` or its `/v1` form. Reject a relay address or unreadable
selection data even when there is only one stored key.

OpenAI must not appear in the generic provider set, provider dialog, API-key settings surface,
localized provider resources, or `WebSearchToolProvider` transport/normalization branches.
Exa is the deterministic default. DuckDuckGo stays the first visible option.

## 3. Compatibility and persistence

- Normalize stored provider values case-insensitively against the current supported set.
- Normalize removed legacy `openai` values and all unknown values to `exa`.
- New writes may contain only a provider from the current supported set.
- Do not destructively purge an inert encrypted legacy credential merely to remove the executable
  provider surface. Inert legacy data must never reactivate or expose the retired provider.

Compatibility does not authorize restoring retired UI or execution paths. Any material change to
this product boundary or provider order requires explicit user confirmation and a contract update.

## 4. Ownership

- `SettingsContracts.kt` owns supported-value normalization and the default.
- `WebSearchPreferences` owns persisted choices and dedicated credentials. `WebSearchSettings`
  publishes `apiKeys` through the existing initial-load barrier. A preview reads neither this
  key map nor the SearXNG address. A real request captures only the selected key.
- `SettingsWebSearchPage.kt` owns generic provider presentation and exact visible order.
  Collect the dedicated key editor only while the page is active. A provider change resets
  the secret field to masked. Revealing one provider's key never reveals another's.
- The SearXNG address editor saves typing after 500 ms and flushes pending input on disposal.
  A write checks the persisted address inside the edit. An imported or cleared address takes
  precedence over an older pending draft. Acknowledgments preserve newer typing and selection.
- `WebSearchToolProvider.kt` owns generic provider execution, including the standalone DeepSeek
  Search API request and normalization path.
- Provider configuration, OpenAI-native search availability, `BaseOpenAiProvider`, and
  `GeminiProvider` own their separate provider-hosted search paths.

No owner may infer the other capability from a matching company name or legacy stored value.

## 5. Native provider-hosted availability, request, and presentation

- An official OpenAI Provider or a custom Provider selected as OpenAI-compatible, together with
  Responses API enabled, is sufficient to show `OpenAI Search` in the conversation UI. No
  model-name allowlist, capability probe, local capability table, or extra relay declaration may
  hide it. The paired Service Tier availability and request contract belongs to
  `message-generation.md`.
- When the user enables OpenAI Search, the immutable generation snapshot carries that choice and the
  existing OpenAI-compatible Responses request includes the native `web_search` tool. Do not create
  another transport, tool Provider, or request adapter.
- If the official service, model, or relay rejects the tool or request, persist its bounded ordinary
  generation error and display the shared neutral text-only generation terminal presentation. Do not
  silently fall back to generic Web Search or Chat Completions, auto-disable the setting, or use a
  Snackbar-only error path.
- Every OpenAI Responses `web_search_call` output item must appear in the ordinary message
  timeline as one `OpenAI Search` tool block.
- Gemini candidate `groundingMetadata` must become one completed durable `google_search` hosted-tool
  block. Its result keeps the full grounding metadata and normalized source `results`, but the exact
  `google_search` segment is excluded at the shared UI presentation boundary: it renders no search
  card and contributes nothing to `Called x tools`. It must not call `WebSearchToolProvider` or reuse
  generic search settings. Generic `web_search`, OpenAI `openai_search`, Code Execution, and all other
  tool segments remain visible.
- Provider-hosted calls are display-only. They must never become a local `ToolCallRequest`, execute
  through `WebSearchToolProvider`, consume generic provider credentials, or start a tool
  continuation round.
- The added/done events for one provider call must update the same stable block. Completed and
  failed provider statuses must settle that block terminally; Stop settles an incomplete block as
  stopped through the standard generation lifecycle.
- Hosted search answer citations follow the complete lifecycle in
  [citations.md](citations.md): structured Provider metadata is durable answer metadata and renders
  as numbered answer/source references. Hiding Gemini's `google_search` presentation never removes,
  replaces, or executes its durable hosted-tool block.
- Visible generic and provider-hosted search results share one clean result-list presentation in the
  tool detail sheet. Result title, snippet, and URL/source must form three unambiguous semantic tiers:
  the 16 sp-equivalent SemiBold title is dominant, the 13 sp Normal snippet is subordinate, and the
  11-12 sp URL/source is tertiary in primary color. Rows use deliberate internal spacing and subtle
  separators rather than equal-weight filled cards. Presentation must preserve result order and the
  existing title, URL, and snippet fallback data without changing search execution or settlement.
  Every result whose URL passes the shared HTTP(S) citation-safety policy is one full-row activation
  target. Its Material ripple is bounded and clipped to one 12 dp rounded rectangle, and
  activation opens the safe URL through the Compose URI handler without haptics or a separate Intent
  path. A missing or unsafe URL stays non-clickable. Only the Web Search result host reduces the
  conventional sheet-side outer inset from 24 dp to 16 dp, so every card, divider, ripple, and
  activation target extends 8 dp toward both screen edges. Title, snippet, and URL content stay on
  the established 24 dp text line through an 8 dp alignment inset inside that expanded host, while
  each row keeps 12 dp vertical padding. The rounded boundary must not add a fill or elevation,
  change any other tool-detail inset, or replace the existing separator treatment.
- A visible Web Search Tool Segment specializes only EMPTY/COMPLETED result content. FAILED and
  STOPPED remain on the shared Thinking Tool terminal path and use the same neutral gray body text as
  ordinary message terminal content, with no error/stopped bar, card background, or rounded container.

## 6. Failure and security behavior

- Generic search and web fetch use Agora's shared three-retry budget with five-second spacing silently for transient network
  and HTTP failures, including body reads. Exhaustion follows their existing result/error path;
  retries add no UI wording. Authentication, permanent client errors and cancellation do not retry.
- API-backed generic providers fail with provider-specific missing-credential errors.
- SearXNG validates and uses its configured URL; DuckDuckGo uses its existing public-search path.
  Exa accepts an optional API key and falls back to its keyless public MCP endpoint when blank.
- Unsupported values fail closed through normalization to Exa; they must not silently call
  an official OpenAI endpoint.
- The explicit DeepSeek choice in section 2 is the sole exception to separate generic search
  credentials. Generic search never reuses a model URL or service-tier setting.
- Native search must use the selected conversation provider's established configuration and
  transport, not a hidden generic-search credential.

## 7. Required verification

Changes touching this subsystem must verify:

1. the exact visible provider order and Exa default;
2. the generic DeepSeek provider's request key/count, response mapping and limit, missing-key
   error, and availability in chats using any model provider;
3. absence of a generic OpenAI provider, resources, settings branch, and transport branch;
4. legacy `openai` and unknown-value fallback to Exa;
5. official and custom OpenAI-compatible Providers show OpenAI Search whenever Responses is enabled,
   without a model capability lookup or extra relay declaration;
6. an enabled search serializes the native `web_search` tool in the actual Responses request;
7. Provider rejection persists bounded error text and renders the shared neutral text-only message
   terminal presentation without silent fallback, auto-disablement, or a Snackbar-only path;
8. `web_search_call` added/done lifecycle renders one terminal `OpenAI Search` display-only block
   without local execution;
9. Gemini grounding metadata renders one `Google Search` display-only block with normalized sources
   and retained full metadata, without generic-search execution or credentials;
10. provider changes remask credentials, SearXNG edits preserve newer input and restored addresses,
    and opted-in DeepSeek credentials cannot cross a relay boundary or fall back to a manual key
    after an unreadable selection record.
11. relevant resource contracts, focused tests, the complete scoped diff, and the project full build.

Compilation alone is not proof of visible order or correct capability ownership.
