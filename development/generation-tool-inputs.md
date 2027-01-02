# Generation tool inputs

[Message generation](message-generation.md) owns admission, permission and settlement semantics.
This page maps the 64 former flat inputs to their current owners. It also records values removed
from the run snapshot. The rows describe the values to check when changing a feature.

## Ownership and lifetime

* `GenerationRequestBuilder.prepareGenerationInputs` prepares the request, tool grants and image
  transcription separately. The admission snapshot and automatic Compact each retain their
  resolved inputs. A preview keeps the transcription switch for attachment accounting and
  omits provider endpoints, CA handles, Web, embedding, image and transcription API keys.
  Shell preview targets hold names and types only. They never carry a device connection,
  authentication material or callback. Only the configured Web provider
  key is captured for execution. The prompt template owns the single frozen skill catalog.
* `ToolAdmission` belongs to the catalog, queue and dispatcher. The generic contract
  `ToolProvider<C>` permits only the input type C at definitions, direct execution, one-shot
  results and streaming calls. The app binds each provider to a closed `ToolProjection`.
  This keeps the heterogeneous registry type-safe without a current-context field, casts or
  global lookups. A new capability needs an explicit projection and its own denial tests.
* Definition and preview calls get no effect identity or child delegation. The mailbox
  authorizes the batch. `GenerationToolExecutor` checks the canonical name, complete
  arguments and session group, then `ScopedToolProvider.dispatch` supplies the per-call
  input. Only Phone, Ask User, Plan and Subagent inputs need the effect identity. Completion
  keeps the original batch and call IDs. Stop and deadline cancellation reach that attempt
  only. Progress and second completions after settlement are ignored.
* Memory, skills, Ask User, Phone, automation, MCP, Remote and Subagent receive their own grants.
  History receives search parameters and semantic input. Drawer and WebUI search construct
  the active embedding configuration and threshold. Shell filters devices at dispatch and after
  approval. Image reference reads use this capability privately. Image HTTP requests see
  only image endpoint, encoding and credential settings.
* `GenerationAdmissionSnapshot.managedExternally` controls foreground ownership. A worker
  keeps that responsibility through Compact. `ImageTranscription` is consumed by the
  transcription stage and the image-description callback. Tool providers cannot read that
  key. `PlanAccess` supplies only the admitted plan and replay controls to Compact projection.

## Permission changes

For a queued batch, the selected row supplies request configuration, endpoints and credentials.
Every captured row may further restrict ordinary and automatic Compact tool grants. Merge known
non-linked group denials, retain the selected row's stored unknown IDs and let linked Web and
Shell follow their own switches. Intersect configured Subagent candidates in the selected order.
A missing or empty list admits no spawn. Drop a recommendation outside the surviving set.
An automatic input keeps the entire batch subject to automatic Phone permission. Current device
identity, readiness and permission checks still run at the privileged operation.

The Subagent provider receives an opaque `ChildAdmission` for authorized delegation. Direct
launch and queued follow-up both apply it to a fresh child snapshot. Child identity and plan
come from that snapshot. Recursive delegation and history access stay disabled. Ordinary
Compact removes tool grants. Preserve Context retains declarations and refuses execution.

## Field migration

| Input | Source and timing | Consumer | Further checks and scope |
| --- | --- | --- | --- |
| `phoneEnabled` | Build support, phone switch and phone setup | PhoneToolDefinitions and session group | Phone readiness, lease and live permissions |
| `phoneMode` | Phone setup mode | PhoneToolProvider and definitions | The live phone mode must match |
| `phoneAllowAutomation` | Phone setup | PhoneToolDefinitions | Automation caller gate |
| `phoneReady` | Support, mode, caller and low-context readiness | PhoneToolDefinitions | PhoneToolProvider verifies actual readiness again |
| `automationCaller` | Calling path | PhoneToolDefinitions | Automatic queue sources remain automatic |
| `conversationId` | Current conversation | Ask User, Shell, history, images, automation and plan tools | Executed call retains its admitted owner |
| `subagentToolsEnabled` | Subagent switch and parent status | SubagentToolProvider and SubagentManager | Children have no subagent tools |
| `subagentDeleteEnabled` | Separate deletion switch | SubagentToolProvider and SubagentManager | Also requires subagent access |
| `enabledModelIds` | Enabled catalog at capture | GenerationRequestBuilder | Intersect once with configured candidates. No duplicate global list or fallback remains in the admission |
| `subagentModelIds` | Configured subset intersected with enabled models | SubagentToolProvider and SubagentManager | Spawn checks current membership too |
| `subagentRecommendedModel` | Recommendation within admitted subset | SubagentToolProvider descriptions | Explicit valid choices take precedence |
| `todoEnabled` | Todo preference | TodoToolProvider, CompactPlan and session group | Check tool identity on update |
| `goalEnabled` | Plan preferences | GoalToolProvider, CompactPlan and session group | Check tool identity and todo group |
| `planAfterCompact` | Plan preferences and low-context gate | CompactPlan | Apply current admitted group and permissions when projecting |
| `plan` | Conversation snapshot | CompactPlan | Render only selected-path records |
| `disabledToolGroups` | Conversation overrides | GenerationToolExecutor, SessionToolCatalog, CompactPlan | Ignore unknown and linked IDs for filtering, retain persistent IDs |
| `toolEffectIdentity` | Mailbox-authorized batch | ToolProjection at dispatch | Exact owner, run, pass and effect are absent from admission and preview |
| `accessSavedMemories` | Saved memory switch | MemoryToolProvider and session group | Session permissions |
| `accessActiveMemory` | Active memory switch | MemoryToolProvider and session group | Session permissions |
| `skillReadAccess` | Skill switch and catalog inclusion | SkillToolProvider and session group | Read access gates modification |
| `skillModifyAccess` | Read access and modify switch | SkillToolProvider and session group | Session permissions |
| `skillCatalog` | SkillManager at prompt capture | GenerationPromptTemplate | Render the same frozen catalog on retries and tool continuations |
| `accessPastConversations` | History switch and parent status | HistorySearchAccess and session group | History queries enforce branch and caller visibility |
| `modelSearchMethod` | Model search setting | RagToolProvider | Use semantic ranking only with a configured embedding model |
| `activeEmbeddingConfig` | RAG manager active model | SemanticSearchInput | Local model readiness and exact index model ID |
| `embeddingApiKey` | Bound to the active embedding configuration | Removed as a separate semantic input | Resolve the current model and its credential together |
| `ragThreshold` | Search settings | Bounded semantic selector and RagToolProvider | Applied to query scores |
| `searchMatchLimit` | Search settings | RagToolProvider | Clamp per-call limit |
| `searchContextWindow` | Search settings | RagToolProvider | Clamp context expansion |
| `webSearchEnabled` | Conversation or default switch | WebSearchAccess and session group | Linked switch controls definitions |
| `webSearchApiKeys` | Configured Web provider and key map | GenerationRequestBuilder | Store only the selected key in WebSearchAccess. Preview omits it |
| `webSearchProvider` | Web preference | WebSearchAccess | Normalize once per projection |
| `webSearchNumResults` | Web preference | WebSearchToolProvider | Same bound for schema and execution |
| `webSearchBaseUrl` | Web preference | WebSearchToolProvider | SearXNG path only |
| `imageGenEnabled` | Image switch and usable model | ToolAdmission.imageEnabled | Retain the chosen image configuration when a queue denial suppresses the tool |
| `askUserEnabled` | Ask User preference | AskUserToolProvider and session group | Authorize exact batch |
| `askUserTimeoutMinutes` | Ask User preference | AskUserToolProvider | Controller owns the deadline |
| `imageGenApiKey` | Selected image provider | ImageGenerationSettings | Build protocol-specific headers |
| `imageGenBaseUrl` | Selected image provider | ImageGenerationSettings | Validate endpoint |
| `imageGenProviderName` | Registry lookup | ImageGenerationSettings | Endpoint-specific handling |
| `imageGenUserCa` | Provider trust selection | ImageGenToolProvider | HTTP transport checks the selected host |
| `imageGenProtocol` | Custom protocol or built-in mapping | ImageGenerationSettings | Same protocol for schema, request and response |
| `imageGenModel` | Resolved API model | ImageGenerationSettings | Require a selected model |
| `imageGenSize` | Image preference | ImageGenerationApi | Per-call image options |
| `automationToolsEnabled` | Automation preference | AutomationToolProvider and session group | Session permissions |
| `foregroundServiceManagedExternally` | Task execution owner | GenerationAdmissionSnapshot.managedExternally and AutomaticCompactConfig | Worker ownership reaches GenerationManager separately from grants |
| `shellEnabled` | Conversation or default switch | ShellToolDefinitions and image references | Linked switch, live grant checks |
| `remoteRevision` | Local phone, Task or Loop admission and [Remote scope](remote-tools.md) revision | RemoteToolProvider and session group | Current policy, chat switch, pairing, binding and native capabilities. Children do not inherit access. Queued snapshots must agree. |
| `mcpToolsEnabled` | MCP preference | McpToolProvider and session group | Registry checks the current server and tool after permission |
| `shellDevices` | Enabled entries captured at admission | ShellGrant | Require an exact unique current match before use |
| `sandboxEnabled` | Sandbox setting | Shell backends and image reference handling | Require installed local backend |
| `sandboxSharedStorageEnabled` | Storage setting | ShellGrant and queue intersection | A narrowed snapshot never enables this flag. The sandbox manager checks its live storage setting and Android permission when mounting. The Play implementation has no such mount |
| `imageTranscriptionEnabled` | Feature switch and selected generation model | GenerationTranscriptionStage, GenerationManager and GenerationApiPathBuilder | Current UI model never changes an admitted run |
| `imageTranscriptionModel` | Configured transcription model | GenerationRequestBuilder | Resolve to provider and API model. No duplicate raw model is retained |
| `imageTranscriptionBatchSize` | Preference only | No generation reader | Removed the unused capture without changing batching |
| `imageTranscriptionPrompt` | Transcription preference | GenerationTranscriptionStage and TranscriptionManager | Same generation owner |
| `transcriptionProviderName` | Resolved transcription provider | GenerationTranscriptionStage and TranscriptionManager | Pass-local provider selection |
| `transcriptionUserCa` | Provider trust selection | GenerationTranscriptionStage and TranscriptionManager | HTTP transport checks the selected host |
| `transcriptionModelId` | Resolved API model | GenerationManager and transcription stage | Reject missing model before dispatch |
| `transcriptionApiKey` | Resolved transcription credential | TranscriptionManager | Transcription request only |
| `transcriptionBaseUrl` | Resolved transcription endpoint | TranscriptionManager | Transcription request only |
| `transcriptionAnthropicCacheEnabled` | Cache switch for the transcription provider | TranscriptionManager | Transcription request only |
| `transcriptionAnthropicCacheTtl` | Cache TTL for the transcription provider | TranscriptionManager | Transcription request only |
| `toolTimeoutMs` | GenerationDefaults or explicit context | GenerationToolExecutor and durable Shell job wait limit | Image generation and Ask User have dedicated deadlines |
| `currentShellDevices` | Live callback captured at admission | ShellGrant | Check on dispatch and after approval, including both transfer endpoints |
