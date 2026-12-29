# Generation tool inputs

[Message generation](message-generation.md) owns admission, permission and settlement semantics.
This table tracks the fields in `GenerationContext` in declaration order. Unless stated otherwise,
`GenerationRequestBuilder.buildGenerationPair` captures values at admission. Preview takes an
independent snapshot. The queue intersects grants, Compact and child scopes can narrow them, and
the executor supplies the exact batch identity only after authorization.

The extension contract still accepts an admitted context. `ScopedToolProvider` projects it at
each call into a private set of inputs for Shell, history, Web or image generation. The same
provider instance can serve several conversations. It never retains a current projection.
`SemanticSearchService` constructs just the three ranking inputs for drawer and WebUI search.
Image reference reads use the admitted Shell grant without exposing the device list to the
image HTTP adapter.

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
| `enabledModelIds` | Sorted enabled models | Admission snapshot and SubagentMessageQueue | Copied for child admission, never used as fallback candidates |
| `subagentModelIds` | Configured subset intersected with enabled models | SubagentToolProvider and SubagentManager | Spawn checks current membership too |
| `subagentRecommendedModel` | Recommendation within admitted subset | SubagentToolProvider descriptions | Explicit valid choices take precedence |
| `todoEnabled` | Todo preference | TodoToolProvider, CompactPlan and session group | Check tool identity on update |
| `goalEnabled` | Plan preferences | GoalToolProvider, CompactPlan and session group | Check tool identity and todo group |
| `planAfterCompact` | Plan preferences and low-context gate | CompactPlan | Apply current admitted group and permissions when projecting |
| `plan` | Conversation snapshot | CompactPlan | Render only selected-path records |
| `disabledToolGroups` | Conversation overrides | GenerationToolExecutor, SessionToolCatalog, CompactPlan | Ignore unknown and linked IDs for filtering, retain persistent IDs |
| `toolEffectIdentity` | Executor copies the authorized batch identity at execution | Todo, Goal, Ask User, Phone and Subagent consumers | Exact owner, run, pass and effect at execution |
| `accessSavedMemories` | Saved memory switch | MemoryToolProvider and session group | Session permissions |
| `accessActiveMemory` | Active memory switch | MemoryToolProvider and session group | Session permissions |
| `skillReadAccess` | Skill switch and catalog inclusion | SkillToolProvider and session group | Read access gates modification |
| `skillModifyAccess` | Read access and modify switch | SkillToolProvider and session group | Session permissions |
| `skillCatalog` | SkillManager catalog if readable | Admission snapshot | Prompt rendering uses its own frozen prompt template |
| `accessPastConversations` | History switch and parent status | HistorySearchAccess and session group | History queries enforce branch and caller visibility |
| `modelSearchMethod` | Model search setting | RagToolProvider | Use semantic ranking only with a configured embedding model |
| `activeEmbeddingConfig` | RAG manager active model | SemanticSearchInput | Local model readiness and exact index model ID |
| `embeddingApiKey` | Resolved embedding credential | SemanticSearchInput | Remote model credential takes precedence |
| `ragThreshold` | Search settings | Bounded semantic selector and RagToolProvider | Applied to query scores |
| `searchMatchLimit` | Search settings | RagToolProvider | Clamp per-call limit |
| `searchContextWindow` | Search settings | RagToolProvider | Clamp context expansion |
| `webSearchEnabled` | Conversation or default switch | WebSearchAccess and session group | Linked switch controls definitions |
| `webSearchApiKeys` | Copied key map | WebSearchAccess | Select only the normalized provider key |
| `webSearchProvider` | Web preference | WebSearchAccess | Normalize once per projection |
| `webSearchNumResults` | Web preference | WebSearchToolProvider | Same bound for schema and execution |
| `webSearchBaseUrl` | Web preference | WebSearchToolProvider | SearXNG path only |
| `imageGenEnabled` | Image switch and selected model | ImageToolAccess and session group | Require enabled and a conversation |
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
| `foregroundServiceManagedExternally` | Worker ownership at task admission | GenerationManager | Preserve worker foreground ownership |
| `shellEnabled` | Conversation or default switch | ShellToolDefinitions and image references | Linked switch, live grant checks |
| `mcpToolsEnabled` | MCP preference | McpToolProvider and session group | Registry checks the current server and tool after permission |
| `shellDevices` | Copy of enabled entries | ShellToolAccess | Match exact admitted device with a unique current entry |
| `sandboxEnabled` | Sandbox setting | Shell backends and image reference handling | Require installed local backend |
| `sandboxSharedStorageEnabled` | Storage setting | QueuedGuidancePermissions and Compact restrictions | A narrowed snapshot cannot enable the grant |
| `imageTranscriptionEnabled` | Feature switch and selected generation model | GenerationTranscriptionStage, GenerationManager and GenerationApiPathBuilder | Current UI model never changes an admitted run |
| `imageTranscriptionModel` | Configured transcription model | Retained admission setting | Execution uses the resolved model ID |
| `imageTranscriptionBatchSize` | Transcription preference | Retained admission setting | No additional dispatch behavior in the tool executor |
| `imageTranscriptionPrompt` | Transcription preference | GenerationTranscriptionStage and TranscriptionManager | Same generation owner |
| `transcriptionProviderName` | Resolved transcription provider | GenerationTranscriptionStage and TranscriptionManager | Pass-local provider selection |
| `transcriptionUserCa` | Provider trust selection | GenerationTranscriptionStage and TranscriptionManager | HTTP transport checks the selected host |
| `transcriptionModelId` | Resolved API model | GenerationManager and transcription stage | Reject missing model before dispatch |
| `transcriptionApiKey` | Resolved transcription credential | TranscriptionManager | Transcription request only |
| `transcriptionBaseUrl` | Resolved transcription endpoint | TranscriptionManager | Transcription request only |
| `transcriptionAnthropicCacheEnabled` | Cache switch for the transcription provider | TranscriptionManager | Transcription request only |
| `transcriptionAnthropicCacheTtl` | Cache TTL for the transcription provider | TranscriptionManager | Transcription request only |
| `toolTimeoutMs` | GenerationDefaults or explicit context | GenerationToolExecutor and durable Shell job wait limit | Image generation and Ask User have dedicated deadlines |
| `currentShellDevices` | Live settings callback captured at admission | ShellToolAccess | Read on dispatch and after approval, including both transfer endpoints |
