# Android interface and integration guide

Follow the [workflow](README.md). Pick the narrowest existing route below.
A route points to the declaration that owns types, defaults and overloads.
Before adding a capability record product states, then its exact interface,
caller, integration, errors and compatibility with the [template](feature-template.md).
Add new routes here and link their owning contracts. Update the
[architecture map](../ARCHITECTURE.md) when a boundary moves.

## Chat and execution

| Extension | Entry and output | Ownership and rejection |
| --- | --- | --- |
| Chat interaction | [ChatViewModel](../app/src/main/java/com/newoether/agora/viewmodel/ChatViewModel.kt) exposes read-only selection, messages and indicators. [PhoneMessageCommands and PhoneConversationCommands](../app/src/main/java/com/newoether/agora/viewmodel/PhoneMessageCommands.kt) route mutations and [PhoneChatClient](../app/src/main/java/com/newoether/agora/viewmodel/PhoneChatClient.kt) receives runtime callbacks. They delegate to [controllers](../app/src/main/java/com/newoether/agora/viewmodel/MessageGenerationController.kt). For example, `compactManual(conversationId, request)` returns `CompactResult`. | Bind UI to the selected conversation. The controller submits work. A view never owns cancellation of accepted work just because it left composition. |
| Command or effect | [ConversationCommandMailbox.submit](../app/src/main/java/com/newoether/agora/viewmodel/ConversationCommandMailbox.kt) takes a command factory and optional cancellation command and returns `Transition`. Extend the [pure reducer](../core/model/src/main/kotlin/com/newoether/agora/model/ConversationRuntimeReducer.kt) and [effect routing](../app/src/main/java/com/newoether/agora/viewmodel/GenerationManager.kt) together. | Construct the command at admission. Return identified results. Handle an abandoned waiter even when its command won the race. Test both Stop orders using the [generation contract](message-generation.md). |
| Context or tool scope | [GenerationRequestBuilder](../app/src/main/java/com/newoether/agora/viewmodel/GenerationRequestBuilder.kt) assembles request inputs. [ToolAdmission](../app/src/main/java/com/newoether/agora/viewmodel/ToolAdmission.kt) scopes authorization with `forConversation` and `withoutTools`. | Capture coherent model, permissions and capability inputs. Child runs cannot inherit undeclared access. Consult [tool inputs](generation-tool-inputs.md) and [context](model-context.md). |
| Local composer | [ComposerDraft](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/ComposerDraft.kt) reads the selected field and ordered attachments when invoked. [Composer models](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/ComposerModels.kt) project controls for the selected owner. | Follow the [composer contract](composer-boundary.md). Let the submission controller decide acceptance and clearing. Check freeze and owner identity across attachment preparation. |
| Timeline and row | [MessageTimeline, MessageRun and MessageViewport](../app/src/main/java/com/newoether/agora/ui/chat/MessageTimeline.kt) feed [MessageList](../app/src/main/java/com/newoether/agora/ui/chat/MessageList.kt). [MessageCommands](../app/src/main/java/com/newoether/agora/ui/chat/MessageCommands.kt) binds gestures for [MessageItem](../app/src/main/java/com/newoether/agora/ui/chat/message/MessageItem.kt). | Choose Local or Remote at the host. An outgoing Remote frame without a binding stays read-only. Test delayed hydration, search during prepend, selection, and late edit acceptance. |
| Message action | [RunUiProjection](../core/model/src/main/kotlin/com/newoether/agora/model/RunUiProjection.kt) supplies local targets. [Message permissions](../app/src/main/java/com/newoether/agora/model/MessagePermissions.kt) and [Remote actions](../app/src/main/java/com/newoether/agora/remote/RemoteMessageActions.kt) feed the [presentation contract](chat-presentation-boundary.md). | Keep copy, visible position and allowed mutation separate. Check original grant, row identity and revision again at execution. |
| Remote notifications | [RemoteNotificationService](../app/src/main/java/com/newoether/agora/remote/RemoteNotificationService.kt) observes paired devices and owns [completion tracking](../app/src/main/java/com/newoether/agora/remote/RemoteTurnNotifications.kt). | Use read-only metadata. Test ordinary launch, active to completed, visibility, pending prompts and revoked pairing without a Remote screen. |
| Remote model tools | [Remote settings and operations](remote-tools.md) use the [v1 catalog](../app/src/main/resources/agora/remote/remote.v1.json). | Each selected pairing covers its harnesses and conversations. Discovery is optional. Bind targets and receipts to the local conversation and grant scope. Revalidate native state before writes. |
| Remote integration | [RemoteViewModel](../app/src/main/java/com/newoether/agora/remote/RemoteViewModel.kt) dispatches through the [Remote control boundary](../app/src/main/java/com/newoether/agora/remote/RemoteControl.kt). Extend [session behavior](remote-sessions.md) and [wire limits](encrypted-agent-transport.md). | [RemoteReadLoop](../app/src/main/java/com/newoether/agora/remote/RemoteReadLoop.kt) publishes verified heads. [RemoteHistoryPager](../app/src/main/java/com/newoether/agora/remote/RemoteHistoryPager.kt) loads older pages. Native sessions own their history. [RemoteReplyWait](../app/src/main/java/com/newoether/agora/remote/RemoteReplyWait.kt) bridges a delivered user tail to native activity for display only. For sibling selection and deletion, [RemoteBranchSwitch](../app/src/main/java/com/newoether/agora/remote/RemoteBranchSwitch.kt) joins the opaque cover, receipt and projected path by request ID. A session switch invalidates pending presentation. Never infer write authority from a cached history row. |

## Shared runtime contracts

Use [generation behavior](message-generation.md) and the [comparison cases](agent-loop-parity.md#alignment-with-android)
before changing these routes.

| Change | Entry and boundary |
| --- | --- |
| Queued input | [QueuedGuidanceDrainExecutor](../app/src/main/java/com/newoether/agora/viewmodel/QueuedGuidanceDrainExecutor.kt) claims under the owner lock and launches the selected batch. Preserve one row per input and one fresh Run. Compare the final retained selection and rollback order. |
| Interrupted provider pass | [ProviderPassRunner.run](../app/src/main/java/com/newoether/agora/viewmodel/ProviderPassRunner.kt) consumes typed events. The provider owns eligibility and backoff. A `Retrying` event resets speculative state and carries the diagnostic for Stop. Preserve accepted tool rounds. |
| Open after interruption | [ConversationRepository.recoverOpenedConversationFamily](../app/src/main/java/com/newoether/agora/data/repository/ConversationOpenRecovery.kt) takes the selected ID and execution coordinator. Check owner and family membership in each recovery transaction. No global enumeration, generation or delivery on open. |

## Add a provider or tool

1. Implement [LlmProvider](../core/contracts/src/main/java/com/newoether/agora/api/LlmProvider.kt). `generateResponse(messages: List<ChatMessage>, config: ProviderConfig)`
   returns `Flow<StreamEvent>`. Keep endpoint resolution and model discovery
   with the [registry](../app/src/main/java/com/newoether/agora/viewmodel/ProviderRegistry.kt) and
   [process composition](../app/src/main/java/com/newoether/agora/di/AppContainer.kt). `getInstanceOrNull` may
   return null. Test unsupported models, cancellation, malformed input, final
   usage and premature EOF against [provider output](provider-output.md).
2. For tools implement [ToolProvider](../core/contracts/src/main/java/com/newoether/agora/tool/ToolProvider.kt). Expose
   `definitions(ctx)` for the admitted scope and `execute(name, arguments, ctx)`
   for a string result. Use `executeOneShotResult` for explicit error metadata,
   or `executeEvents` for streaming with a single terminal completion. Register
   the definition and executor for the same capability. Test invalid arguments,
   revocation and duplicate completion. Follow [MCP](mcp-tools.md) and
   [skills](skills.md) as applicable. Every tool and every new operation behind a
   search/call router must complete the [tool presentation checklist](tool-presentation.md#required-workflow-for-adding-a-tool)
   in the same change. Include localized titles, streaming selector lookup, lifecycle
   summaries, formatted errors, details and native/WebUI replay tests.
3. Extend shared provider fixtures where behavior overlaps Desktop. Keep Android
   capabilities such as [local inference](local-model-runtime.md) and
   [phone control](phone-use.md) behind their own availability checks.

## Built-in display terminology

Use the same term across settings, model pickers, tool titles, summaries, errors and
WebUI. In simplified Chinese use `提供商` for the model provider, `显示提供商名称`
for the model editor switch, `ChatGPT 账号` for the built-in account and `远程` for
Remote controls. In traditional Chinese follow the settings label `服務商` and use
`遠端` for Remote. Keep translated labels separate from provider IDs, credential keys,
protocol fields and custom names. Verify existing and new conversations after changing
language. Do not use a global replacement on stored text.

## Data, configuration and surfaces

| Extension | Integration route | Invariant and test |
| --- | --- | --- |
| Setting or preference | Add the record to the feature store composed by [SettingsManager](../app/src/main/java/com/newoether/agora/data/SettingsManager.kt). Expose its projection via [SettingsRepository](../app/src/main/java/com/newoether/agora/data/repository/SettingsRepository.kt). | Workers await `awaitInitialLoad()`. Preserve unknown keys and compare long-lived forms with the current record. Test cancellation, failed writes and concurrent edits. |
| Backup and import | [AutoBackupSettings](../app/src/main/java/com/newoether/agora/viewmodel/AutoBackupSettings.kt) serializes changes. `setAutoBackupMaxCount(count: Int)` accepts positive counts. Update [archive selection and restore](import-export.md). | A custom count uses the same setter as a preset. Reject zero without saving. Reconcile scheduling through the owner. Never prune after failure. Startup and workers share the `AutoBackupManager` recovery pause. `SandboxHomeArchive` restores selected v7 Home files into a fresh directory; see [safety rules](import-export.md#sandbox-home-and-recovery-safety). |
| History or migration | [ConversationRepository](../app/src/main/java/com/newoether/agora/data/repository/ConversationRepository.kt) adapts the [Room DAO](../data/database/src/main/kotlin/com/newoether/agora/data/local/ChatDao.kt). Update schema, migration and [replica adapter](../data/database/src/main/kotlin/com/newoether/agora/sync/RoomSyncStore.kt) when a durable field changes. | Keep ancestry and branch changes atomic. Test upgrade, rollback, export and [peer convergence](cross-device-sync.md). Invalidate [restart proofs](cross-device-sync.md#unchanged-conversations-after-process-restart) on any new projection dependency. |
| Automation | [TaskExecutionEngine](../app/src/main/java/com/newoether/agora/automation/TaskExecutionEngine.kt) uses the admitted headless route. Check task identity and occurrence at the worker and write boundary. Apply [Loop controls](message-generation.md#conversation-loop-controls) and [Remote settings](remote-tools.md#integration-and-recovery) to both execution routes. | Test replacement with the same due time and foreground handoff. No second Run for the same occurrence. |
| Existing-chat sync in WebUI | [WebUiSync](../app/src/main/java/com/newoether/agora/webui/WebUiSync.kt) routes `conversation_sync` to one [WebConversationSync](../app/src/main/java/com/newoether/agora/webui/WebConversationSync.kt) per connection. [PeerSyncService.changeChatSync](../app/src/main/java/com/newoether/agora/sync/PeerSyncService.kt) rechecks the offer under the grant lock. | Follow [the command and response](webui-chat-sync.md). A drawer row may differ from the open target. Verify regrant during a wait, disconnect, retry eligibility and revocation in `WebConversationSyncTest` and `WebUiConversationMenuTest`. |
| Browser history and details | The [asset tree](../app/src/main/assets/webui/) supplies both hosts. Keep visible rows, expanded details and hit targets consistent with [long-trace behavior](webui-long-traces.md). | Compare an append, a replacement with an unchanged summary and an inactive sheet. Keep rendering measurements separate from server timings. |
| Page, custom control or WebUI | Use the [component guide](ui-components.md), [application UI](application-ui.md) and [settings guide](settings-ui-ux.md). Browser assets live under [WebUI](../app/src/main/assets/webui/). | Provide immutable state, typed events, disabled reasons, localization and lifetime. Test keyboard, touch, theme, scaling, long content and restoration. Use [browser checks](README.md#8-development-completion-gate). |

## Acceptance for an extension

Trace one real caller through registration, invocation, publication and disposal.
Test unavailable, cancelled and delayed completion alongside success. Show which
object validates the target after suspension and which transaction or decision
makes the result durable. Verify a caller can distinguish rejection, acceptance
and completion where these differ. Keep unknown fields and prior defaults when
older peers or stored records can return. Include the [client comparison](cross-client-parity.md)
and [regression record](operations.md#required-closeout-for-every-task).

For dependencies, build tasks, docs, translations, platform integrations or a
new domain with no interface yet, use [operations](operations.md). Define inputs,
outputs, environment, authority, installation and rollback at the smallest
responsible entry point. Do not create a general-purpose registry or a new base
class just to fit this table.

## Scope of access

Use the [settings route map](settings-capabilities.md) and the
[chat consumer and lifetime rules](chat-consumers.md) when selecting a UI dependency.
Review the [architecture gate](architecture-enforcement.md) when moving a boundary.

All UI changes must pass the [English capitalization rules by role](operations.md#english-capitalization-by-ui-role) and the full localization gate before commit.

## Optional Tailcat transport

The per-device selector keeps IP/URL as default. SSH and legacy pairing
stay unchanged. A masked Tailcat address is a secret independent of API keys.
Use a compact region-index address with PSK, never DNS, redirects, proxies,
logs or tool output. Keep the credential in the private device profile.
Only explicit use starts networking. No IP fallback on errors.
Conch 14216 and Filo 7435 use their existing authenticated protocols.
Do not delegate a Tailcat endpoint to a file-transfer peer.
Desktop offers LAN or Tailcat for pairing. Android recognizes the invitation
and connects to Desktop on virtual 39453 with the same pinned TLS, comparison
and approval. Cancel closes pending connections. Old Filo lacks the route
and requires an update and explicit configuration.
Test missing capability, malformed codes, private state, cancellation and
old LAN flows separately from active tunnel and relay/direct path evidence.
