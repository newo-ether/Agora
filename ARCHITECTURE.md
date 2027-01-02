# Agora Architecture

This document describes the current repository architecture. It intentionally avoids
line counts and exhaustive file inventories because those became stale faster than the
contracts they were meant to explain.

Start at the [development workflow](development/README.md) for any change.
[Operations](development/operations.md) defines when to update this map and how
to close a task. Keep diagrams, dependency directions, mutation owners, lifetime
and verification routes synchronized in the same change. Follow the
[interface guide](development/interfaces.md) to the declarations and the
[component catalog](development/ui-components.md) for rendering. Check
[shared behavior](development/cross-client-parity.md) and the
[agent loop](development/agent-loop-parity.md) against Desktop. The
[generation contract](development/message-generation.md) owns Android details.

## 1. System shape

Agora is a multi-module Android application built with Kotlin, Jetpack Compose,
coroutines, Room, DataStore, WorkManager, OkHttp, and a small native layer.

```text
LocalChatFrame / LocalChatMessages / LocalChatComposer
  -> ChatViewModel -> PhoneMessageCommands / PhoneConversationCommands -> feature controllers
  <- selected projections and PhoneChatClient callbacks
                                    |
Foreground / scheduled work -> conversation mailbox -> pure runtime reducer
                                    |                   |
                                    |<-- identified effects and results
                                    v
                        GenerationManager -> providers and admitted tools
                                    |
                       ConversationRepository -> Room graph
SettingsRepository -> feature stores via SettingsManager -> DataStore
Remote views -> RemoteViewModel -> verified Filo session -> native owner
```

AppContainer owns process-scoped dependencies. Foreground-open automation bridges into the
controller and joins the exact generation Job. Headless automation enters the same direct-only
conversation mailbox and accepted-input graph transaction, while `TaskExecutionEngine` remains a
bounded adapter for headless request building, Provider-effect execution, and the external
body of mailbox-approved Compact effects. Both routes use the same process-owned Remote
provider and snapshot its loaded device scope at admission. Remote checks live policy at dispatch.

The project uses manual dependency injection through `di/AppContainer.kt`. Shared
providers, repositories, automation coordinators, and the local inference engine are
created once per process. A foreground `ChatViewModel` and headless automation reuse
those instances instead of building competing stacks.

## 2. Source layout

| Path | Responsibility |
|---|---|
| `app/src/main/java/.../ui` | Compose screens, message rendering, settings, tasks, media |
| `app/src/main/java/.../viewmodel` | Conversation state, message generation, branching, import/export |
| `core/model` | Shared message, tool, model and usage types |
| `core/contracts` | Provider request and streaming contracts |
| `core/presentation` | Shared message segment grouping and display rules |
| `data/database` | Room entities, DAO declarations, migrations and transaction boundaries |
| `provider/cloud` | Cloud protocols, request validation, stream parsing and usage mapping |
| `app/src/main/java/.../remote` | Filo access, session controls, native history and media hydration |
| `app/src/main/java/.../speech` | Capture, speech detection, turn boundaries and playback support |
| `app/src/main/java/.../tool` | Memory, RAG, web, shell, image, and automation tools |
| `app/src/main/java/.../data` | Room, DataStore, backup, import/export, attachment ownership |
| `app/src/main/java/.../mcp` | MCP transports, protocol client, server registry, and tool discovery |
| `app/src/main/java/.../automation` | Tasks, loops, scheduling, execution serialization |
| `app/src/main/java/.../service` | Foreground generation and WorkManager entry points |
| `app/src/main/java/.../sandbox` | Shared PRoot runtime, storage and attachment access |
| `app/src/fdroid` | Phone Use implementation and device-control permissions |
| `app/src/play` | Play distribution without Phone Use |
| `app/src/main/cpp` | llama.cpp chat/embedding JNI and PRoot bridge |
| `thirdparty` | Vendored/submodule native dependencies |
| `build-logic` | Android bytecode compatibility transform, deterministic o200k asset packing and repository source-size policy |
| `server` | Optional Agora-related server components; not part of the APK runtime |
| `docs` | User-facing MkDocs documentation |

There are two store flavors, `fdroid` and `play`. The application currently targets
Android API 36, supports API 26 and newer, and builds arm64 native artifacts.

## 3. State ownership

### 3.1 Conversation state

`ChatViewModel` is the UI-facing coordinator, but generation state is no longer a
single global mutable slot:

- `ConversationStateRegistry` owns one `ConversationGenerationState` per conversation.
- `MessageGenerationController` accepts sends, edits, regenerations, stops, and queue
  transitions.
- `ConversationGenerationMirror` projects only the selected conversation's live state
  into UI flows.
- The optional generation service owns its foreground notification and lease count.
  A platform denial or dataSync timeout retires that service without restarting
  on outstanding owners. Generation settlement still releases each owner once.
  See [platform resources](development/platform-resources.md).
- `ConversationExecutionCoordinator` serializes the main foreground/background generation lease
  per conversation while allowing different conversations to proceed independently.
- UI/persistence tokens and Run/pass guards reject some stale callbacks.

The pure reducer is the single authority for in-process Run state. The controller, generation
manager, Stop finalizer, task engine, and Room transactions execute identified effect bodies but
cannot release or retarget a Run without returning the exact result command. A few graph-building
and guidance-storage adapters remain outside the pure core; their bounded ownership is recorded in
`development/baselines/conversation-runtime-refactor-baseline.md`.

Room remains the durable source of truth. The live message is an overlay for the
currently selected branch; it does not become a second durable message graph.

### 3.2 Message tree and branches

Messages form a tree through `parentId`. A conversation stores selected child choices
so the UI can derive one visible path. Tool request/result rows are synthetic graph
nodes and are hidden as standalone chat bubbles.

Branch operations must preserve these invariants:

1. A selected path includes the complete synthetic tool/result closure for each turn,
   including parallel result siblings.
2. Forks copy file-backed attachments into fork-owned storage.
3. Deletion removes a file only after Room confirms that no message or draft still
   references it.
4. Orphan cleanup covers normal message storage and `fork-attachments`.

`ConversationBranchPath`, `ConversationForkShareService`, and
`MessageAttachmentCloneSession` implement these rules.

### 3.3 Orchestration source ownership

The runtime decomposition keeps one directional control path while separating effect bodies:

| Surface | Ownership |
|---|---|
| `ConversationCommandMailbox` | Bounded, sequential command admission for one conversation. |
| `ConversationRuntimeReducer` | Pure transition and effect authority; owns no Android, Room, Provider, Tool, or UI dependency. |
| `ConversationGenerationState` | Applies accepted transitions and owns the per-conversation runtime resources and read-only projections. |
| `GenerationManager` | Routes mailbox-authorized Provider, tool, checkpoint, finalization, and notification effects; returns identified result commands. |
| `MessageGenerationController` | Adapts external Send, Stop, queue, edit, regenerate, Compact, and lifecycle requests to the mailbox/effect contract. |
| `ChatViewModel` | Stable Compose facade over feature controllers and immutable UI projections; it does not decide Run transitions. |

Extracted controllers and executors receive explicit inputs and own only their named side effect or
UI projection. They do not hold a writable `RunState`, release a conversation slot, or call the
reducer directly. `ConversationStateRegistry` owns the process lifetime and deterministic disposal
of the per-conversation runtime state.

## 4. Generation pipeline

`GenerationRequestBuilder` prepares provider configuration, context, tools, memory,
attachments, and optional transcription. `ProviderMessageProjector` is the lossless Room-to-
provider projection for durable text, attachments, and synthetic tool rows; both generation and
Compact consume it. `ConversationContextProjector` uses that same projection plus fixed system/tool
costs for the UI token estimate and roll-out boundary, so the indicator does not maintain a second
message-count model. A Provider owns retry and semantic termination for one stream.
GenerationRetryPlan applies the frozen condition set to connection, HTTP and stream
failures. Explicit rejection classes require individual opt-in. A certificate retry
repeats ordinary verification and cannot grant trust.
`ProviderPassRunner` collects exactly one such stream and closes it as an identity-bearing
`CompletedText`, `CompletedToolCalls`, `Truncated`, `Failed`, or `Cancelled` outcome. Before network
execution, the mailbox must emit the exact `StartProviderPass` effect; the closed outcome returns as
`ProviderPassCompleted`, and only the reducer's exact `ProviderPassAccepted` effect may be consumed.
Live events may update the streaming overlay, but only an accepted completed-tool outcome can send
`ToolBatchRequested` into the same mailbox. The reducer emits the identified
`ExecuteToolBatch`, `CommitToolRound`, and (only after durable success) `ContinueProviderPass`
effects. The runner adds fail-closed tool metadata validation; it does not replace or weaken
Provider-specific termination validation and retry. `GenerationManager` executes those effect
bodies. Normal Run completion enters `Finalizing`; a mailbox-emitted `FinalizeRun` is executed with
bounded retry and its exact Room result returns as `FinalizationCompleted`, while
`GenerationFinalizer` owns durable Stop finalization and its retry path.

The migrated conversation-runtime slice is authoritative for ordinary foreground/headless Send,
memory-guidance placement, the in-process generation slot, Provider-pass acceptance, normal/Stop
finalization barriers, tool-round gates, and slot release. Pure `ConversationCommand`, `RunState`,
`RunEffect`, and `ConversationRuntimeReducer` types decide
`Idle`/`Recovering`/`Preparing`/`Active`/`Finalizing`/`Stopping`, coroutine settlement, durable
settlement, and continuation. Compact does not own a parallel runtime state: it enters the same
ordinary fresh-Run continuation, Provider, streaming, Stop, settlement, recovery, and queue path.
`ConversationGenerationState` retains the legacy per-conversation monitor, tokens, Job, streams,
and UI flows as an adapter, but its former `SlotPhase` and Stop-barrier Booleans no longer exist.
Every Stop-finalization result echoes conversation, Run, pass, owner, and effect identity; stale
and duplicate results are rejected before either slot or overlay mutation.

Normal finalization and Job completion are independent barriers, just like Stop finalization. A
bound durable Run never becomes Idle from `CoroutineSettled` alone. Either barrier may arrive first;
only the command observing both emits `ReleaseSlot`. If the terminal Room transaction exhausts its
bounded retries, `Finalizing` remains occupied. A later explicit Stop may then take over that failed
finalization and use the STOPPED transaction to restore a consistent durable terminal state.

Each process-scoped conversation state now also owns a bounded 64-entry sequential command
mailbox.
Foreground and headless ordinary Send enter as `SendRequested`: `Idle` becomes `Preparing` and
emit one identified
`PersistAcceptedInput`; the Room transaction returns the exact `InputPersisted` command before the
Run becomes `Active`, while a failed transaction returns `InputPersistenceFailed` and retains
ownership until its coroutine settles. Cancellation before the controller receives the direct
claim emits an exact `SendLaunchAbandoned` command, so an unstarted Send cannot strand the slot.
Another Send while the current Send is preparing or active is accepted by the reducer as
memory-only guidance. At the next legal tool/final/Stop boundary, the origin Run is terminal before
one explicit FIFO guidance lease enters the same normal
`SendRequested` → `PersistAcceptedInput` → `InputPersisted` contract with a fresh Run id. One Room
transaction creates that Run, every guidance item as a distinct USER row, one MODEL placeholder,
and the matching selections. The last retained input supplies the generation
snapshot. Preserve separate identities even for identical text. See the
[queue, retry and recovery routes](development/interfaces.md#shared-runtime-contracts).
The lease transfers attachment ownership to Room only after that
transaction commits; a pre-commit failure returns the exact batch to the front, while runtime
disposal deletes only files that never became durable. The removed same-Run append/pass-claim
transactions no longer exist.

User Stop enters the same mailbox as `StopRequested`. The accepted transition first revokes the
old UI/persistence tokens, marks the overlay STOPPED, and retains `Stopping` ownership; only then
are that conversation's stream handles and generation Job cancelled. Only the installed Job's
completion hook may report `CoroutineSettled`; reaching a coroutine `finally` is not sufficient.
Job completion re-enters as `CoroutineSettled`, and the identified `GenerationFinalizer` Room
result re-enters as `PersistenceSettled`. Either order is valid, but only the command that observes
both barriers emits `ReleaseSlot`. These handoffs run on the conversation-owned scope and are
non-cancellable once
accepted, so caller/lifecycle cancellation cannot drop a terminal result. Conversation deletion is
separate runtime disposal and does not fabricate a durable user-Stop effect.

If Stop wins while an accepted-input or replacement Room transaction is still committing, the
late exact Run identity is adopted by the existing `Stopping` state. That transition emits one
identified `FinalizeStop`; the coroutine and persistence barriers still both have to settle. The
normal commit race therefore cannot bypass the mailbox or attach work to the stopped Run.

Manual, automatic, and Recompact generation are ordinary fresh-Run continuations. Compact freezes
only its declared model/generation parameters, disables tools and haptics, supplies the Compact
system prompt and message presentation, and then delegates durable graph admission, context/API
path construction, Provider execution, streaming/checkpoints, Stop, settlement, recovery, and
queue release to the ordinary generation owners. Recompact uses the same pipeline from the
target's existing parent and atomically moves only that Compact row to a fresh Run; suffix message
rows remain unchanged.

After a durable tool result, continuation ownership is `Compact -> FIFO queue -> loop`. The queue
pending/claimed check and no-input loop admission are linearized so guidance cannot be duplicated
or lost at Compact settlement. Each admitted operation gets a fresh Run ID; Provider passes and
tool rounds inside that admitted generation retain the same Run. Direct-only automation receives
busy and creates no input.

Interactive startup and the drawer leave unopened families dormant.
[Explicit open](app/src/main/java/com/newoether/agora/data/repository/ConversationOpenRecovery.kt)
is the shared native and WebUI recovery boundary. Validate the selected owner
first, then the direct children of its proven family one at a time. Opening
a child leaves the parent Run alone. Skip active and delegated owners.
Check membership and the exact live Run inside each repair transaction.
`Recover` and `RecoverDurableRun` settle an interrupted Run as
`STOPPED/PROCESS_RECOVERED`. Repair only the child's derived status beside
that settlement. Preserve completion bodies, result IDs and delivery receipts.
A failed child repair rolls back independently. Never replay a tool or request
while opening a conversation.

Headless request building/Provider execution remains a bounded Task effect adapter after mailbox admission.
Guidance storage/lease execution remains a bounded controller adapter, but it has no
alternative Run-placement or durable append authority: every drain is a fresh mailbox-approved
normal Send. State-backed foreground and headless tool execution/commit authorization uses the
mailbox. A bounded 256-entry runtime
trace records only sequence, conversation-id digest, Run/pass/effect identity, state/command/effect
types, and timestamp.

```text
accepted send
   │
   ├── optional TRANSCRIBING
   ▼
SENDING
   │
   ├── text delta ───────────────► answer segment
   ├── thought delta ────────────► thought segment / THINKING
   ├── tool-call delta ──────────► one live tool segment / TOOL_CALLING
   │                                  │
   │                                  └── completed request queued
   └── provider stream boundary
                                      │
                                      ▼
                         mailbox-authorized tool batch
                                       │
                                       ├── streamed progress/output
                                       └── authoritative final result
                                       │
                         atomic Room protocol-round commit
                                       │
                         mailbox-authorized provider continuation

terminal: SUCCESS | STOPPED | ERROR
```

The visible message status values are:

`TRANSCRIBING`, `SENDING`, `THINKING`, `TOOL_CALLING`, `SUCCESS`, `STOPPED`, and
`ERROR`.

### 4.1 Streaming contract

All provider adapters normalize their wire protocol into `StreamEvent`:

- `TextChunk`
- `ThoughtChunk`
- `ToolCallUpdate`
- `ToolCallRequest` / `ToolCallsRequest`
- `UsageUpdate`
- `Retrying`
- `Error`

`ToolCallUpdate` contains the accumulated name and arguments known at that point and a
stable `streamKey`. The first delta immediately creates the existing
`Calling tool…` segment. Later deltas update that same segment. There is no separate
pre-tool status.

OpenAI-compatible text responses are also inspected incrementally when tools were
offered. Tagged `<tool_call>` payloads and supported bare JSON tool calls are diverted
into the same streaming tool-call path instead of flashing as answer text or being
lost at end-of-stream.

A completed tool request is executed only after the current provider stream reaches its validated
boundary and the conversation reducer accepts its full effect identity. The complete result batch
must then be accepted before Room can commit the assistant request plus every result, and the next
Provider request requires the matching successful commit result. This keeps parsing, execution,
durability, and continuation as separate owners and prevents a terminal chunk, `[DONE]`, EOF,
duplicate result, or parallel tool call from racing the collector.

### 4.2 Tool execution contract

`ToolProvider.executeEvents()` emits:

- `TargetResolved` for the concrete execution target;
- `Progress` or `OutputDelta` for bounded user-visible streaming output;
- exactly one `Completed` value as the model-facing result.

One-shot tools inherit an adapter that emits only `Completed`. Tool segment lifecycle
uses the existing states:

```text
CALLING → RUNNING → SUCCEEDED | EMPTY | FAILED | STOPPED | BACKGROUND_RUNNING
```

The UI is updated at most every 50 ms for ordinary stream and tool content, with first and terminal
changes emitted immediately. Durable checkpoints are best-effort and cannot cancel a healthy
provider stream.

### 4.3 Stop and terminal ownership

Stopping cancels the active Run and preserves queued guidance. The in-process slot enters
`STOPPING` and remains occupied until both the generation coroutine has unwound and the durable
Stop transaction has succeeded. Either barrier may complete first; only the second releases the
slot. Guidance then enters a fresh Run rather than attaching to the terminal Run. Pending UI
animation work cannot replay after `STOPPED`.

## 5. Rendering and interaction

Follow [long native traces](development/compose-long-traces.md) for append checkpoints,
formula invalidation, source mapping and the isolated memory benchmark. Native text
keeps one selection owner. Only possible links allocate tap state and only parsed
image occurrences trigger preloading. Compose receives immutable `ChatMessage` snapshots. Streaming markdown uses a
latest-wins two-buffer renderer:

- the current snapshot stays fully visible;
- one incoming snapshot is prepared offscreen;
- updates arriving during the 90 ms fade replace a single pending snapshot;
- promotion and alpha reset happen atomically;
- alpha animates in the graphics layer, so markdown subtrees are not recomposed every
  animation frame;
- a terminal update settles immediately, avoiding a delayed flash after Stop.

The streaming message is rendered once. There is no second tail renderer competing
with the Room-backed list.

Haptics follow interaction meaning:

- direct taps and long presses use discrete feedback where appropriate;
- conversation selection and target-load completion remain separate events;
- generation retains a quiet, low-duty continuous feedback pattern;
- ordinary stream ticks, tool state transitions, and terminal cleanup do not stack
  duplicate pulses on top of it.

### Main chat and Remote

RemoteNotificationService owns interaction and completion alerts for paired devices
from ordinary app resume. Remote screen visibility suppresses its own alerts.
Explicit catalog refresh awaits device discovery in the same read generation.
RemoteSubmission publishes a newly delivered user tail with RemoteReplyWait in
the same frame while awaiting native activity. Only native runtime owns control.
Remote topology keeps each source’s active empty assistant after its user input,
including a regenerated turn, so the shared assistant activity slot has one stable owner.

For Remote sibling selection and message deletion, RemoteBranchSwitch ties a
single request to the mounted ChatSwitchingOverlay. RemoteControl revalidates
the grant after opacity is acknowledged. The verified path supplies a display
target to ChatScrollCoordinator, which waits for the target bodies and layout
before release. Session opening still owns bottom positioning.

RemotePresentation keeps the last model label and a bounded in-memory list of
conversation tool previews. Only admitted history updates populate these fields.
Rendering a preview grants no control or navigation. See [Remote sessions](development/remote-sessions.md).


The [local composer](development/composer-boundary.md) binds `ComposerDraft`
to one selection. `ComposerRun` projects button priority. `ComposerModelCatalog`
and `ComposerSettingsEditor` supply the model menu. `ChatBottomBar` owns layout
and transient interaction, while the voice host keeps attachment dialogs alive
across surface changes. Submission and draft controllers own acceptance and
clearing.

`MessageTimeline` distinguishes visible stubs, authoritative detail and the full
branch tree. `MessageRun` projects the active stream. `MessageViewport` reuses
the host scroll coordinator, and `MessageList` keeps anchoring, branch fade and
search positioning in Compose. `MessageItem` receives resolved actions and row
state. `MessageEditor` isolates pending edits by conversation and revision.

[Message action presentation](development/chat-presentation-boundary.md) binds
RunUiProjection and external grants to one visible row. Compose receives the
presentation and emits events. RemoteMessageActionBinding checks the original
grant again on dispatch. A retained RemoteHistoryFrame keeps its own row display
lookup behind the cover with no command binding. A selected sibling or cached
menu confers no authority.

The two screens share a presentation layer. Their sources of truth differ.

| UI | Main chat | Remote |
|---|---|---|
| Timeline | Selected local branch and live Run | Verified Filo session, groups of native message IDs and revisions |
| Ask User | Local pending requests | Current native question and turn, with replies bound to that request |
| Todo | Conversation checklist | Optional structured plan for the current turn |
| Goal | Conversation objective and status | Independent thread objective and status |

`ConversationInteractionHost` owns drafts, paging, folding and reveal events.
`ConversationToolsRow` measures the floating controls above the composer and reports
the space needed for messages and the scroll button. Both progress capsules use
`ConversationTodoBar` and its sheet. A Goal can outlive multiple turn plans.

Room 51 adds an optional conversation goal. Goal and Todo writes share the active Run/pass
check and the Plan permission group. The next Run can project its frozen plan immediately
after the last successful summary. This projection never changes the stored summary.
Remote uses the ordering of each authoritative overlapping packet, including delayed
messages. Its window estimate alone cannot identify compacted messages.

Only an outstanding question can submit an answer. An earlier structured reply
becomes a read-only `MessageSource.askUser` after its fragments are joined.

`RemoteReadLoop` owns a single subscription and its disconnect grace.
`RemoteReadLifetime` distinguishes a paused open conversation from page exit.
During resubscription, the last verified Stop target and Send eligibility survive
in memory until the next page or failure. RemoteSubmission holds a draft tap until
a fresh page confirms the same access owner, native turn and Send permission.
`RemoteHistoryPager` shares the head mutation lock and hydration cache with the
selected conversation. Read before acquiring that lock, then revalidate
generation and cursor. `RemoteInputBar` owns the field and animations.
[Send availability](app/src/main/java/com/newoether/agora/remote/RemoteSendAvailability.kt)
is pure. It distinguishes a queued acknowledgement from a direct delivery.
Only the command layer can admit a send, stop or queue removal.

`RemoteViewModel` binds control operations to the selected access path. History
access and live control are separate capabilities. `RemoteMessageHydration` checks
the payload owner and revisions before reusing cached content. Generated images
use the native tool image reader when the card appears. A remote path in a tool
result is display metadata. See [Remote sessions](development/remote-sessions.md).

### WebUI

Android owns the browser [asset tree](app/src/main/assets/webui/) used by both
hosts. `WebUiSync` binds one `WebUiChatSession` to a connection and serializes
outbound events. Keep drawer search independent of the open conversation.
Use [long-trace checks](development/webui-long-traces.md) when changing summaries,
details, viewport behavior or sheet input handling.

[Existing-chat sync](development/webui-chat-sync.md) uses a serial command
consumer per connection. `WebConversationSync` binds an inspection to the
current open sequence, named chat, pair and durable grant. `PeerSyncService`
revalidates the offer under the grant lock. Re-read the committed state for
the reply. A delivery status or drawer preview cannot authorize a mutation.
New Chat keeps its own draft policy.

[Peer history](development/cross-device-sync.md#unchanged-conversations-after-process-restart)
uses Room 60 transaction triggers to invalidate per-family inventory proofs.
`PeerProtocol` checks live authorization before reuse. Only identical,
acknowledged file-free manifests can take the short path across restarts.

### Voice calls

Both speech recognition (Sherpa JNI) and Smart Turn use one Maven ONNX Runtime per ABI.
The pinned Linux build owns the JNI binaries. Local and CI assembly must reject stale
static AARs and embedded runtime copies before packaging.
Release builds use R8 code and resource shrinking together. Keep explicit resource references
for app-owned assets. If introducing dynamic name lookup, declare the necessary keep rules
and compare packaged locale coverage, fonts, media and offline capabilities with shrink off.

For streaming capture, `StreamingVadStateMachine` buffers audio before speech
confirmation and applies stricter detection during playback. Smart Turn evaluates
candidate endpoints only when ready. After duplex capture reaches listening, the session
observer prepares the verified private model off the audio path. Silero and the existing
silence deadline remain active throughout. See [voice resources](development/platform-resources.md). `VoiceTurnAssembler` serializes recognition, joins speech
that resumes during transcription and withholds incomplete turns on failure.
`VoiceChatController` coordinates the playback hold, transcript classification
and decision to resume reading or send the interruption. System speech recognition
uses a separate loop. Keep the session check at asynchronous boundaries so an
old callback cannot submit into a later call.

Read-aloud and streaming playback share the speech preprocessor. It removes private
citation markers before speech chunking. Streaming holds incomplete markers, consumes
symbol-only spans without enqueueing them and preserves the remaining audio queue when
a cloud engine explicitly reports that a fragment cannot be synthesized.

## 6. Providers and tools

GenerationRequestBuilder assembles input from the captured admission snapshot.
ToolAdmission scopes capabilities for a conversation, child or tool-free pass.
[Remote tools](development/remote-tools.md) use a device allowlist for manual
Android chats. Settings stores the switch, selected pairing identities and action
policies. RemoteToolStore keeps a display snapshot of names and pairing keys
across page visits, updated on pairing revisions. The tool directory independently
resolves selected pairings and verified native scopes
at dispatch. Verified child names flow through list, search, status, history,
approval and in-memory receipt presentation without becoming routing keys.
Filo owns the remote turn. Tool access never drives the browser.
MCP and Remote share a bounded router argument reader for streaming card titles.
RemoteToolSession pages visible text through negotiated Filo body reads or bounded legacy history scans. Display paging stays separate.
RemoteToolProvider validates the closed catalog on every call. Search is optional.
RemoteToolStore separates scope and action epochs from settings edit revisions.
RemoteToolSession binds opaque references and receipts to the calling conversation
and scope, with separate send and stop epochs for mutation checks.
RemoteToolProvider supplies the catalog operation as display metadata, independent
of dispatch. Android and WebUI share [title rendering](development/tool-presentation.md).
Keep configuration, tool access and live execution resources separate. A new
tool receives only its named inputs. See [tool inputs](development/generation-tool-inputs.md).


`LlmProvider` implementations cover OpenAI-compatible endpoints, Anthropic, Gemini,
Ollama, and on-device llama.cpp. Provider-specific parsing stays inside each adapter;
generation code consumes only normalized events. `ProviderPassRunner` is the common one-request
closure boundary: its result carries conversation, owner, Run, durable pass, and effect identity,
and malformed or duplicate completed tool metadata cannot authorize execution.

### OpenAI-family request boundaries

`GenerationApiPathBuilder` supplies the conversation ID as `prompt_cache_key`
for OpenAI and ChatGPT Account. A custom OpenAI endpoint follows its cache switch.
For GPT-6.2 and later, OpenAI and opted-in relays use a leading developer message
on Chat Completions and Responses. ChatGPT Account applies its own stateless
Responses adapter. GPT-5.6+ Responses requests keep automatic history reuse
and mark the end of the leading developer block where supported. ChatGPT Account
on GPT-6.3 Astra sends the key alone. Other explicit marker rejections are remembered
per provider, endpoint and model for six hours in process. Room stores the requested and
reported service tiers and retention alongside usage when available. Keep
guidance once, preserve tool order and count reported cache reads separately from writes. See [provider output](development/provider-output.md)
and the request captures in `McpPromptCacheWireTest`.

Tool providers are capability-oriented:

- memory file operations;
- conversation search/RAG;
- web search and fetch;
- remote shell and file operations, including durable Conch jobs;
- discovered MCP server tools;
- image generation;
- persistent Task and conversation Loop automation controls.

Provider signatures are opaque protocol state. A segment records the originating
provider, and signatures must never be replayed into another provider protocol.

## 7. Persistence

SettingsRepository exposes feature owners and initial readiness. SettingsManager
assembles their stores. Add keys and atomic updates to the appropriate feature
store, keeping scheduling with AutoBackupSettings. See [settings ownership](development/README.md#settings-ownership).


The [Room schema](app/schemas/com.newoether.agora.data.local.ChatDatabase/50.json)
at version 50 covers chat and automation, settings transfer, semantic indexing,
attachment ownership, maintenance work and usage accounting.

Room stores Run ancestry/status/pass state, the conversation graph, selected message and Run
branches, durable streaming checkpoints, automation state, and embedding metadata. The unique
`(conversationId, activeSlot)` index prevents two durable live Runs for one conversation.
`appendToolRoundToRun` is one protocol-atomic transaction: it accepts only the current ACTIVE slot
and expected pass, validates a one-to-one ordered request/result batch, and treats only an exact
complete replay of the same message ids as idempotent. Partial or conflicting replay fails closed.
Migrations are explicit and schema snapshots are committed under `app/schemas`; v16→v17
introduced Runs. `ChatDatabase.CURRENT_VERSION` identifies the active schema.

The local persistence declarations are split by responsibility without creating competing DAOs:

- `ChatEntities.kt` contains Room entities, converters, query projections, and pure tool-round
  validation;
- `ChatDao.kt` is the sole `@Dao`, inherits specialized query interfaces and owns
  common graph/Run/embedding/export declarations plus cross-domain transactions;
- `ChatContextCompactDao.kt` owns only atomic same-row fresh-Run Recompact substitution, target-only
  Compact deletion, necessary graph rewiring, and their narrow declarations;
- `ChatAutomationDao.kt` owns the inherited Task and Loop row declarations.
  Loop queries keep prompts up to 256 KiB inline. Larger values are read as bounded
  byte slices in one transaction and decoded together to preserve split UTF-8 sequences.
  Export reuses its existing deferred read snapshot for all slices.
- `ChatDatabase.kt` owns Room composition, migrations and transaction dispatch.

The [semantic index](development/semantic-search.md) tracks pending work and
progress per model. Stop pauses that model locally and cancels its work chain.
Stored vectors, pending work and the global auto-cache setting survive. Manual
Cache resumes missing entries. Re-cache requests a rebuild.

DataStore holds user settings, provider/model configuration, API-key references, appearance,
generation defaults, tool toggles, backup settings, and per-conversation overrides. `SecretCrypto`
normally wraps secrets with an Android Keystore AES-256-GCM key, but legacy plaintext is accepted
and encryption failure deliberately falls back to plaintext to avoid data loss; security/privacy
documentation must not describe the envelope as an unconditional invariant.

The filesystem holds processed attachments, fork-owned attachment copies, memory
Markdown files, local models, sandbox files, imports, exports, and backups. File
deletion is intentionally reference-aware because older imports or forks can contain
aliased paths.

Automatic title generation uses compare-and-set against the title observed when work
started. A manual rename or a newer generator always wins.

## 8. Automation

Long-lived Task, Loop and alarm read observers retry database or table locks after
50, 100 and 200 ms. A second of healthy observation after the first successful read
restores the budget. Immediate snapshot replay cannot reset it.
After the retry budget is spent, or on another SQLite error, they
log only the owner and exception class and resume on the next foreground transition.
A failed read hides the selected timer and leaves existing schedules intact. Alarm
operations and writes stay outside the retry boundary. Awaited refreshes propagate failures.

WorkManager and alarms are scheduling entry points. Both Task and Loop acquire resources in the
same order: `AutomationExecutionGate` first, then the automation-priority
`ConversationExecutionCoordinator` lease. A foreground-open Loop delegates to the controller
through a direct-only call and joins its exact Job. Headless Tasks/Loops submit the same
`SendRequested` -> `PersistAcceptedInput` -> `InputPersisted` contract and share the ordinary
USER/MODEL/Run graph writer. Busy is a typed no-input/no-Run outcome; no bridge queues or falls back
to a second writer. Automatic Compact uses the same ordinary fresh-Run continuation and generation
tail in foreground and headless execution. `TaskExecutionEngine` still adapts headless request
construction and Provider-effect execution; Provider outcome acceptance and normal finalization use
the shared mailbox contract.

One-shot schedules preserve explicit past dates so validation can reject them. The
scheduler must not silently reinterpret an expired date as next year.

## 9. Native, sandbox, and remote shell

The native layer exposes:

- on-device chat generation;
- local embeddings;
- the F-Droid PRoot bridge.

The shared Play and F-Droid sandbox runs commands with concurrent output collection and an actual
wall-clock timeout.

Remote shell supports Conch HTTP jobs and direct SSH with host-key trust. Conch requests use signed ephemeral-key/AES-GCM application-layer protection when an API key is configured; blank-key servers receive plain JSON and rely on HTTPS for transport confidentiality. Commands start as durable jobs: foreground execution is a bounded wait
on the same process, and a timeout returns its job id instead of killing or replaying it. Separate
list/get/wait/stop/ack operations manage surviving jobs. Terminal jobs are acknowledged only after the
exact tool result is committed to Room; server retention remains the cleanup fallback when an
acknowledgement cannot be delivered. Android-compatible Base64 APIs are used on every supported
SDK.

## 10. Data portability and recovery

`.agora` export/import supports selective categories. Third-party importers support
ChatGPT and Claude exports. Auto backup uses WorkManager and configurable retention.
`AutoBackupManager` coordinates a durable recovery pause with startup before automatic
publication or retention. `SandboxHomeArchive` streams the optional v7 workspace and
publishes restored trees in fresh directories only. `PreservingOpenHelperFactory` and
read-only preflight abort on corruption before Android can replace the database.
See [archive compatibility and recovery](development/import-export.md#sandbox-home-and-recovery-safety).

Recovery rules:

- non-terminal messages are checkpointed during generation;
- interactive recovery is scoped to [explicit open](development/agent-loop-parity.md#alignment-with-android)
  and repairs each eligible owner atomically without replaying work;
- attachment cleanup occurs only after database ownership changes commit;
- fork cloning rolls back newly created files if graph insertion fails.

## 11. Build and regression gates

Use the repository scripts from the project root:

```powershell
.\build.ps1
```

`build.ps1` configures the Android SDK and runs the local test and build workflow.
After Gradle resolves the project compiler, run the PSI checks in
[verify-architecture.ps1](development/verify-architecture.ps1) and the handbook
check in [verify-docs.ps1](development/verify-docs.ps1). Review [routine budgets](development/extension-guide.md)
and use the [closeout table](development/operations.md#required-closeout-for-every-task)
to record behavior consistency and regression evidence separately.

For reproducible GitHub releases, use the signed `agora-fdroid-release` artifact
from [Build APK](.github/workflows/build.yml) at the release tag's exact commit.
Check package, version, signing certificate and file digest before distribution.
Deploy the same bytes to test a published release.

Every handwritten Kotlin source in main, test, flavor, and build-logic source sets is limited to
800 physical lines by `verifyKotlinFileSize`. The task is wired into Gradle `check`, Android
`preBuild`, `build.ps1`, and CI. Generated/build output, caches, and the vendored `thirdparty` tree
are excluded; the temporary migration baseline is empty. The exact counting and baseline rules are
documented in `development/kotlin-source-size-policy.md`.

High-risk changes require focused tests in addition to the full gate:

- provider termination and incremental tool-call parsing;
- generation ownership, queueing, stopping, and checkpointing;
- reducer legality, both Stop-barrier orders, and stale/duplicate effect rejection;
- latest-wins UI buffer behavior;
- branch path closure and attachment cloning/deletion;
- task schedule boundary behavior;
- API-24-compatible glob and process timeout behavior.

## 12. Architectural invariants

The following are review blockers:

1. Never create a second visible status for tool-call assembly; stream into the existing
   `Calling tool…` segment.
2. Never execute an incomplete tool call or discard a completed one merely because the
   provider used `stop`, `[DONE]`, or EOF.
3. Never allow two writers to finalize the same conversation/run identity.
4. Never render both a live tail and its Room counterpart.
5. Never restart an in-flight UI transition for every token; newest content wins.
6. Never block stream collection on attachment preprocessing or synchronous process
   output reads when avoidable.
7. Never delete attachment paths without querying remaining Room references.
8. Never overwrite a manual title with delayed automatic title generation.
9. Never use an Android API above `minSdk` without a guard or compatible implementation.
10. Never put a raw private origin address into client code or committed configuration.
11. Never treat Provider-pass completion as Run completion when a tool continuation remains;
    queued guidance closes the origin only at its legal boundary and continues through a fresh Run.
12. Never release a stopped Run before both coroutine and durable finalization barriers settle.
13. Never attach queued guidance to a terminal Run or persist it before a legal boundary.
14. Never accept an asynchronous result for an unexpected Run/pass/effect identity.
15. Never delete original messages during Context Compact or split a complete tool round.

## Generation, navigation and remote media

[GenerationExecution and GenerationAgentLoop](development/generation-ownership.md)
separate per-run settlement from provider and tool passes. Keep one owner
across direct submission, queue drain, checkpoint and cancellation.
[Remote scopes](development/remote-ownership.md) control connection access and read
invalidation. A [remote media read](development/remote-sessions.md) rechecks its
device and message slot on cache hits as well as downloads.
[Navigation](development/navigation-ownership.md), [settings](development/settings-presentation.md)
and [chat presentation](development/chat-presentation-boundary.md) define the UI lifetimes.

## UI capability ownership

SettingsScreen is the [settings assembly point](development/settings-capabilities.md).
A leaf receives its own preference domain, controller or operation. Two-pane
layout hosts the same destination. Chat routes bind [focused consumers](development/chat-consumers.md)
for input, scrolling, search, remote management and approvals. A process builder
holds at most one voice prompt registration. A late detach can only release its
own registration. The [architecture checks](development/architecture-enforcement.md)
track consumer paths and extensions independently of file size.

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

Build the bridge from `native/tailcat` using Go 1.27.4 and the checked-in tags.
Android uses the NDK API 26 arm64 toolchain. When cgo excludes the
upstream Android CLI fallback and the OS denies interface enumeration,
netmon queries kernel-selected UDP source addresses without sending data.
Validate the APK library separately from the UI using `development/tailcat-probe.py`.
