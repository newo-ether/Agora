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
  switches use the anchor and parent. Remote switches use the visible ID and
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
