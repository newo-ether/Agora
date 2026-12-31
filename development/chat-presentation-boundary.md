# Android chat message actions

## Product behavior

Ordinary chat and Remote share one message list, user menu, assistant action row
and Compact pill. A user can edit a typed input or switch its version independently
of an answer's regeneration branch. Automatic inputs keep their disabled Edit item.
The terminal answer displays the actions for its generation. Deleting a local
answer targets the branch root even when the displayed answer is a later row.
Compact actions affect only their marker. Share selection suppresses ordinary
menus and branch controls. Copy uses the hydrated display content, including
localized Ask User answers and the portable sources on assistant answers.

An external conversation can show a branch position while changing it is
unavailable. A verified Agora Desktop session retains its native button positions
and Compact details while busy or awaiting a writable revision. Other sources
hide unsupported mutations. A history-only user bubble still offers its read
actions. No visible position, local sibling count, previous frame or pending
dialog confers authority to change an external conversation.

The canonical rules remain in [message generation](message-generation.md),
[Remote sessions](remote-sessions.md#exact-original-chatapp-presentation),
[application UI](application-ui.md), [streaming Markdown](streaming-markdown.md)
and [citations](citations.md). This contract owns their Android integration.

## Interfaces

* `RunUiProjection.project` owns local membership, targets and branch anchors.
  `ChatMessage.presentActions` resolves the current hydrated row against that
  projection, optional external `MessagePermissions` and selection. The result is
  one `RunMessagePresentation`. Keep visibility, branch position, copy content
  and target together across list, item and bubble calls. Formatting for the
  current locale and provider labels stays at the display boundary.
* `RemoteMessageActionBinding` binds an access owner and validated row descriptions
  to the existing `RemoteViewModel.messageAction` callback. Its permissions and
  commands use the same snapshot. A missing writable grant cannot dispatch.
  Fork confirmation retains the exact original grant. The binding owns no job,
  mutable session state, persistence, retry or navigation.
* `RemoteControl.messageAction` remains the admission and execution owner. It
  checks live selection, grant, operation and idle state, revalidates after the
  fade or cover, and handles completion. Rejection leaves existing content
  available and never issues a second request. Local mutations retain their
  existing ViewModel and repository transaction boundaries.

## List and row ownership

* Both hosts supply a `MessageTimeline` for the same owner. Visible stubs define
  the page, authoritative rows supply details, and the full tree supplies branch
  and deletion scope. Subscribe only to composed rows. The active stream wins
  over either cache and keeps its renderer when a queued user row appears.
* `MessageRun` projects the open generation and Compact preview onto a row.
  `MessageStyle` controls provider labels, Markdown and disclosure. Neither
  starts jobs. Use `MessageCommands.Local` for local actions and
  `MessageCommands.Remote` even when a frame has no binding. Local branch
  switches use the anchor and parent. While the Remote cover is entering,
  `RemoteHistoryFrame` retains only the original permission lookup for display.
  Its `MessageCommands.Remote` has no executable binding. See the transition
  regression in `RemoteSearchViewportTest`. Remote switches use the visible ID and
  sharing uses the hydrated row. Keep the live grant checks in Remote control.
* `MessageViewport` uses one host scroll coordinator for position, hydration,
  entrance and streaming follow. Feed the existing conversation interaction
  projection to the list. Search moves on the active match key locally and
  only on an explicit request on Remote. Appending a page or refreshing a
  payload must not restart a seek. Retain the same gesture anchor over the
  two-frame measurement handoff.
* `MessageItem` receives resolved row state, gestures and rendering policy.
  Retained exit rows preserve their actions visually but cannot start an edit
  or toggle selection. Editing is single-flight for a conversation. Cancellation
  releases pending state. Acceptance closes only the same editor revision,
  so reopening the same message cannot lose a newer draft to a late response.

## Integration and verification

`RemoteConversation` supplies the binding and excludes outgoing frames.
`rememberRemoteMessageActions` owns dialog state, feedback and platform sharing.
It only adapts typed gestures to the binding. Shared row components receive no
ViewModel, native command strings, session, transport or repository. Keep scroll,
focus, animations, edit text and confirmation UI in Compose. Never hydrate
offscreen messages to prepare the action row.

Exercise the command split, withheld binding, Compact preview and editor races
in `MessageRowActionsTest`. Use `MessageListViewportTest`,
`MessageListDisclosureMotionTest` and `RemoteSearchViewportTest` for positioning.
Exercise local multi-row generations, hydrated Copy, selection, read-only
fallbacks and external branch positions in projection tests. Exercise stale
and absent grants, busy and offline snapshots, changed owners, fork confirmation
and single dispatch against the real Remote control path. Run the user bubble
and assistant layout regressions. Check device interaction and motion separately
from compilation and automated checks.

## Local chat route and runtime client

The local route keeps the same visible pages, motion, modal order and send rules.
Activity owns destinations, consumed external request IDs and viewer navigation.
Keep draft file preview distinct from opening a file in the timeline. Reuse
`ComposerPreviews` for ordinary and voice entries. `ChatApp` binds the drawer,
top bar, page slots and confirmations. Keep focus, measured insets, editor
expansion and the scrolling coordinator in composition. The active selection
determines the draft owner, navigation index, disclosure map and pending fork.
Do not recreate them on token arrival or when a dialog is shown.

Use `LocalChatViewport` for the coordinator, navigation, hydrated search and
visible page. `LocalChatFrame` owns body transitions, slots, rail and geometry.
It has no ViewModel. `LocalChatMessages` and `LocalChatComposer` adapt their
own slice to the shared list and composer components. The IME listener and
inset readings for scroll effects remain in `LocalChatViewportEffects`.
Keep frame-by-frame overlay motion out of static message composition. Modal drawer
visibility consumers track the open and closed edges; the scrim follows the full
progress and the wide layout still resizes chat. Read snackbar offsets at the
host and measured message clearance during list measurement. Keep the bottom
mask tied to the composer, excluding tools and share-selection clearance.

Bind visible, authoritative and complete message collections separately. Keep
streaming snapshots and appearance subscriptions near the message list.
The context indicator and top bar use the same projection and budget. Only
apply rollout shading to a completed, matching branch. Reuse the composer model
catalog in the compact dialog. Debug options affect the picker, leaving ordinary
message labels alone. IME, regeneration, explicit seek and selection continue
to suppress competing auto-follow. Keep the same transition cover and haptics.

### Runtime ownership

`ChatViewModelFactory` creates one phone model per lifecycle owner using
AppContainer's process instances. Pass only scoped factories and the direct
application services needed by this client. Never pass AppContainer to UI or
make it a runtime service locator. `PhoneChatDataFactory` constructs transfer
and storage controllers in the ViewModel scope. Retain the shared automation
gate, task and loop cancellation order and post-import scheduling.
`PhoneChatModelFactory` creates the model editor and discovery adapter using
the same process provider registry and preference stores.

Read `ChatViewModel.selection` through `ConversationSelectionState` and
`ChatViewModel.content` through `ConversationMessageState`. Both expose the
existing StateFlows without creating collectors. The first reports selection
and transition ownership. The second reports the visible and complete paths
and active run. `SelectedChatIndicators` holds the readiness barrier for
tool projections. `ChatDrawerIndicators` owns background activity.
`PhoneConversationCommands` binds metadata, deletion, sharing and fork.
`PhoneMessageCommands` binds branch changes, edit, regeneration and stop.

`PhoneChatClient` implements `ChatClient`. Attach once during model startup
and detach that exact instance on clear. It owns visible-send feedback and
client-only effects. A late New Chat acceptance must recheck the source entry
on Main before suppressing open-scroll and announcing the new conversation.
Commit these effects in the same Main dispatch. Previously returning to the
caller dispatcher between selection and suppression could allow a newer open
to consume the wrong suppression flag.

Switching conversations releases a pending projected-path wait. Keep replay
disabled for transient effects. Commands sample the current conversation,
model and path at dispatch. Deletion preserves the switching check, the full
graph and the caller's expected IDs. Queue dismissal targets the captured
runtime. Never move a generation job, persistence fence or automation lock
into Compose or create a second collector for the same ownership decision.

### Verification and rollback

Use `LocalChatSelectionTest`, `PhoneChatClientTest`, `ChatScrollTargetResolverTest`
and `ChatTopBarConversationActionsTest` for the new bindings. Exercise owner
changes, late acceptance, rejected deletion, partial readiness,
model preferences, context visibility, media entry selection and active
scroll handoff. Repeat the drawer, selection, composer, queue and runtime
tests. Device focus, animation and rotation are separate integration checks.
No Desktop contract, schema, runtime protocol or stored value changes here.
Roll back the route with its Activity bindings and the client with its factory.
Neither requires a data migration or a runtime restart for an existing job.

## Assistant row composition and Remote capability boundaries

A message row retains its stable source identity for commands and detail
selection. Present the localized display message and copy text separately.
Keep citation navigation and the regenerate transition keyed by message ID.
Timeline expansion belongs to the shared disclosure registry. The Markdown
host owns selection and the terminal crossfade. Loading, pending and retained
exit remain distinct. Reuse the row status, layout, style, actions and media
objects across local and Remote. Only a current action may reach its original
message and session. Exercise in-flight actions, unavailable Remote grants,
identical content and streaming segment updates in both presentations.

## Toolbar and drawer ownership

Keep both existing `ChatTopBar` call contracts. The host retains request identity, conversation authorization, peer lookup and focus lifetime. The transition, search field, measured title and voice/action capsule are independent presentation functions. Keep the title clip identity and menu click-time ownership checks.

`ChatDrawerContent` retains two independent lazy lists and the per-screen coroutine scope. Scroll correction and fades remain keyed to their original owners. Conversation rows own press position, menu state and selection crossfades under stable lazy keys. Pin intent must request scroll before dispatching the command. Search hits and primary actions preserve focus and close ordering.

Changed paths include `ui/chat/ChatDrawerContent.kt`, `ui/chat/DrawerListPresentation.kt`, `ui/chat/ChatTopBar.kt` and `ui/chat/ChatBarSearch.kt` under the main Kotlin package. Recheck `ChatDrawerContentTest`, `ChatDrawerHostTest` and toolbar interaction tests when extending these surfaces.
