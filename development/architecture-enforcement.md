# Architecture verification

## Scope and baseline

The frozen c4567be0d scan reads named declarations in a single class body.
A primary val or var can expose state without changing the recorded property
count. A member extension in another file can add behavior without changing the
receiver's budget. An imported alias or typealias can hide a screen dependency.

Keep all existing direct budgets unchanged unless a measured decrease allows
tightening. Track the additional surfaces separately. Resolve imported and
qualified names, typealiases and visible receiver declarations across production
files. Check explicit UI references to the complete ChatViewModel including
wrapped arguments. Use synthetic positive and negative fixtures and continue
checking routine exceptions by path and owner.

## Review procedure

Start with [operations](operations.md) and [design limits](extension-guide.md).
Verify against the frozen commit and the candidate with the same scanner.
Identify the capabilities, consumers and lifecycle effects before considering
an exception. Reject growth under an old allowance, retire unused permissions
and never copy a proposal over a reviewed inventory. Exercise the failing case
and an allowed counterpart. Review tests and behavior separately from metrics.
Roll back a rule together with its fixtures and only its own inventory changes.

## Running the check

From the repository root after resolving the Gradle compiler dependencies, run

~~~powershell
./development/verify-architecture.ps1 -SelfTest
./development/verify-architecture.ps1
~~~

The self-test uses the production PSI collector. An unrelated receiver must
stay uncounted. It checks nullable and aliased receivers across three files,
a generic typealias and class literal, visible versus private constructor
properties, companion and aliased launch calls and a long local function.
A wrapper outside the UI package still exposes a chat dependency.
Lowering four example allowances must produce four violations.

The normal check reads [direct limits](Architecture/limits.tsv), [additional
surfaces](Architecture/surfaces.tsv) and [routines](Architecture/routines.tsv).
For comparison only, use '-ProposeSurfaces <unused-path>' or '-ProposeRoutines
<unused-path>'. Use different files for the two revisions. The scripts refuse
to overwrite a proposal. In a separate directory export the production
sources and version catalog from the earlier commit and run the **same**
scanner there. Compare named entries and callers, keeping the two inventories
separate. Commit only the reviewed differences.

## Reading the result

A direct metric counts visible named methods, properties declared in the body,
all primary parameters, or literal launch calls in the class. The new ledger
independently counts visible constructor properties, secondary constructors,
companion members, aliased coroutine launches and extension declarations by
receiver, file and visibility. A receiver extension in a different owner
still consumes that receiver's allowance. The exact file is part of the
identity. Private helpers do not expand the public interface but can split
a feature's implementation across files.

The chat-ui and chat-source entries count explicit ChatViewModel references
inside and outside the UI packages, including wrappers and aliases. They do not measure runtime instances or the number of distinct
features. The PSI check uses production sources in the app, model, contracts,
presentation, database and cloud modules. It excludes test source sets. Kotlin
files must use the package of their pinned source path. Inspect inferred types,
generic type bounds, wildcard alias imports, delegated members, DI and
CompositionLocal lookups manually. A callback capturing the entire chat can
still retain it. Review its captures and test disposal across a screen change.
A file-count reduction without a capability reduction fails that review.

## Review of new surfaces

The c4567be0d snapshot contained 71 UI files with explicit chat references,
including 46 settings files. No previous per-file UI allowance existed.
SettingsScreen is the router. Its public entry and private destination select
the required domain before invoking a leaf. The leaf receives no full chat
allowance. Audit routes on both phone and two-pane layouts before adding a page.
Peer actions and management receive PeerChatCommands. Neither keeps a chat
allowance. Inspect the chat root, dialogs, navigation, onboarding and tasks
individually when any of their remaining entries changes. Ask which operation
requires the complete owner and remove the reference when a narrower operation
already exists.

Eight source files outside the UI packages expose 22 explicit references
in both revisions. MainActivity owns wiring and restoration. MainPreviewWindows,
MainApplicationDialogs and MainSnackbarHost bind the activity-level overlays.
AppContainer constructs the owner and ChatViewModelFactory creates the scoped
instance. Check recreation and owner disposal before modifying these allowances.
The two extension files below appear in both ledgers. Count these once when
reporting consumers.

The original direct method count omitted ten visible ChatViewModel extensions
in AttachmentPolicy and ChatViewModelTaskAccess, plus one private settings
extension. The latter was retired with the storage page's chat dependency.
ConversationRepository extensions remain pinned per use case. In particular,
review subagent authority and transaction boundaries before changing its
subagent, queue or deletion helpers. For settings, separate persisted policy
from projection and editor code. Tool grants, plan access, worker factories
and frozen snapshots have independent constructor and companion counts. A
new public property on an existing input needs review even at constant arity.

## Legacy routine review

Each named identity below maps to its precise path, overload and measure in
the routine inventory. The 200-line and 12-parameter triggers remain
independent. Review these as existing exceptions, with no allowance for a
new overload. A routine listed for both measures has both constraints.
Use the tests for the owning feature and recheck the described boundary
before replacing any of these contracts.

| Owners and retained declarations | Reason to keep the current boundary and test before changing it |
| --- | --- |
| MainApplicationDialogs, WelcomeScreen, ApiKeyPage | Dialog sequencing, onboarding progress and API key entry share screen lifetimes. Exercise dismissal, rotation and restore. |
| LocalProvider.generateResponse, AnthropicProvider.generateResponse, AnthropicStreamEventRouter.route, GeminiProvider.generateResponse, OllamaProvider.generateResponse, BaseOpenAiProvider.consumeSuccessfulStream and generateBound | Streaming protocol state, retry and cancellation are interdependent. Separate a decoder only with ordered chunk, failure and tool replay fixtures. |
| TaskExecutionEngine primary and runOnceLocked | Task, Loop and child admission share execution authority. Preserve the lock, one committed run, completion and recovery. Splitting orchestration from its lock needs a race test. |
| DataExporter.writeConversationArchive, DataImporter.import, GptChatImporter.toImportFormat, PortableSettingsArchive.restoreFromJsonObject, RoomSyncStore.merge | Archive traversal, import remapping and sync transactions own ordering. Check round trips, malformed input and rollback. |
| MemoryToolProvider.executeOneShotResult, ShellToolDefinitions.build, PhoneToolProvider primary | Preserve capability checks and stable model-facing schemas. Verify denied and disabled tools and argument validation. |
| AttachmentThumbnailItem, TextFileViewer, VideoPlayer, VideoSliceDialog, ZoomableImageItem, AttachmentPreviewRow | Preview and control state share gestures, loading and disposal. Check failed media, navigation, orientation and cancellation. |
| ChatScrollCoordinator primary and BindRequestEffects, ChatComposerSurface, ChatTopBar, ComposerModelSheets, ChatComposerLayout, ComposerToolsMenuContent | Keep event routing, scroll arbitration and keyboard focus visible at the screen boundary. Test draft changes, session switches and one-shot effects. |
| ConversationToolsRow, SharedToolSlot, InteractionDeck, UserInteractionBar, ThinkingControlPanel | Tool and model controls expose independently gated options. Test unavailable actions, permissions, model changes and restored selection. |
| MarkdownAudioCardContent, MarkdownAudioPlayerSheet, MarkdownVideoCard, rememberChatMarkdownAssets | Playback, authenticated downloads and Markdown rendering share an owner. Exercise seek, cache hit, failed download and release. |
| CompactSegmentBlock, TimelineInfoSegmentCard, SegmentDetailSheet, TimelineSegmentsContent, ToolPresentation, UserMessageBubble | Timeline identities and presentation state follow a specific message. Test streaming, switching owners, detail scroll and action visibility. |
| SmoothBottomSheet, AnimatedBlobBackground.BlobLayer, StableGradientTypingText, TypewriterText | Animation, gesture and typography parameters form one visual contract. Check reduced motion, input interruption and lifecycle cancellation. |
| ScheduleGroup, TaskDetailPage | Scheduling state and task editing share validation. Test recurrence, invalid schedules, save and dismiss. |
| WebUiServer.install and primary, WebUiSync.serve and primary, WebUiChatSession primary, dispatchWebUiRowCommand | Route registration, connection ownership and authorized mutation require sequencing. Test replay, disconnect, stale action and concurrent clients. |
| projectCitationMarkdown, AssistantContentPresentation | Source positions and ordered display projections must round-trip citation and text offsets. Test embedded media, code and highlights. |
| ClaudeChatImporter.ImportMessageEntity, DataExporter.ExportChatEntity, GptChatImporter.RawMsg, NativeExportChatEntity, NativeExportMessageEntity | Versioned exchange formats. Preserve names, nullability, defaults and older archives. |
| ConversationSettings, PhoneUseSettings, EffectiveConversationControls, ShellDeviceConfig, SandboxJobStore.Record | Settings or job snapshots carry persisted defaults and authorization choices. Check migration, restore and restricted modes. |
| RemoteCapabilities, RemoteActivity, RemoteMessage, RemoteRuntime, RemoteSession, RemoteMessageNode | Filo transport shapes. Test missing fields, stale revisions and owner changes against the protocol. |
| RemoteComposer, RemoteDeviceDirectory, RemoteState | Composition, connection restoration and coherent presentation snapshots. Review reconnect, cancellation and consent before moving a writer. |
| WebMessage, WebSyncCommand, WebSyncEvent.Composer, WebUiComposerState, WebPresentation | Shared WebUI wire and display shapes. Test both hosts, selection identity and older clients. |
| ProviderConfig, OpenAiChatRequest, OpenAiResponseStreamEvent, AnthropicCitationProjection | Frozen dispatch and protocol mapping. Compare serialized payloads, token accounting and stream event order. |
| AttachmentItem, SelectedAttachment, ChatMessage, MessageSegment, ToolCallData | Stable model identities across UI, storage and generation. Test retries, attachments and partial segment settlement. |
| ChatEntity, MessageEntity, MessageStreamCheckpoint, SyncMessageRow, TreeContent | Room and sync projections. Require migration, branch replay, checkpoint fencing and recovery fixtures. |
