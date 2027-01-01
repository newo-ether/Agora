# Local chat composer boundary

## Product and preserved behavior

Local chat has one draft per owner, a transient New Chat workspace and one visible
send control. Text and voice submit the same current text and ordered attachment
IDs. The controller decides acceptance, clearing and queuing. With empty input,
a running generation shows Stop, an idle retained queue offers Send, and only
an idle empty queue may offer Voice Chat. Waiting for attachment preparation
remains cancellable. Switching, stopping and receipt processing protect newer
drafts. Entering a voice call collapses the expanded field. The same camera,
PDF and video dialogs survive the surface transition.

Model choices retain provider list order, name fallback, selection haptic and
provider-specific thinking, tier and tool availability. A model, context or
tools popup excludes the other two. Suppress accidental reopening for 200 ms
after outside dismissal of that same popup. Explicit selection allows immediate
reopening. Retain the current [layout and interaction rules](application-ui.md)
and [shared components](ui-components.md).

An ordinary composer Send captures only the visible conversation’s current
inline edit. Direct and queued acceptance cancel that exact edit immediately,
even if clearing the composer needs a retry. Rejection, navigation, later
edits, queue drain and regeneration never cancel another draft. Remote uses
the corresponding client receipt, including a later confirmed queue entry.
An unconfirmed attempt retains the edit. Opening Edit again starts with the
stored bubble text. Only confirmation inside the editor can create a branch.

The Activity state parcel keeps at most 16,384 UTF-16 units of the local composer
and its selection. Never put undo history or partial text into that parcel. A
larger draft stays in the existing per-owner controller and draft store. On
recreation hydrate the field before observing edits, so an empty initial field
cannot overwrite that draft. Exercise both sizes with `ComposerBundleTest` and
reopen the Room fixture in `ProcessTextComposerRecoveryTest`. Flush pending text
when the Activity stops without waiting for the typing debounce. Keep the
owner check so a delayed write cannot land in another conversation.

## Integration and interfaces

- [ChatApp](../app/src/main/java/com/newoether/agora/ui/chat/ChatApp.kt) binds [ComposerDraft](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/ComposerDraft.kt) to the selected owner, its snapshot and the
  existing draft and submission controllers. Its submit operation reads the
  field at invocation. Share the draft observer and edit rules across local
  controls, overlays and voice attachments. Check the freeze before and after
  loading and release the exact owner even on cancellation. Keep camera
  callbacks bound to the capture owner after a selection change.
- The [voice host](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/VoiceChatLiveVisionOverlay.kt) owns attachment ingress and dialogs across the transition.
  Composer previews share the same gallery, document and PDF actions in both
  modes. [ChatBottomBar](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/ChatBottomBar.kt) owns layout, clipboard, focus and transient menu state.
- ComposerRun projects the visible actions using the draft, model, delivery,
  generation, queue and voice state. It delegates Stop, removal and draining
  to existing commands. No alternate submission queue or receipt handling.
- [ComposerModelCatalog](../app/src/main/java/com/newoether/agora/ui/chat/bottombar/ComposerModels.kt) resolves labels, ordering and model validity. Bind
  ComposerSettingsEditor to EffectiveConversationControls and the setting
  writer for that owner. Apply field edits to current settings, including
  normalized service tier, with exactly one haptic per toggle. Keep Remote
  authorization and submission separate from these local bindings.

## Checks

Use [LocalComposerTest](../app/src/test/java/com/newoether/agora/ui/chat/bottombar/LocalComposerTest.kt)
to exercise action priority, frozen and stale drafts, waiting cancellation, model
order, tier normalization, one haptic, owner selection during a settings update,
and popup handoff. Run the existing composer controller, submission, voice and
layout suites. Compare [client behavior](cross-client-parity.md) with Desktop
without changing the loop. Check narrow and expanded layouts, voice transition,
camera and document dialogs on an authorized device.
