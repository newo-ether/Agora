# Chat consumers and ownership

## Voice guidance

A phone page contributes guidance for an active voice call. A headless run
without an attached voice page sees the base prompt. A newly attached page
takes over. Closing an older page cannot detach the new one. The active call
still checks its conversation or the new-chat workspace. Closing the newest
registration does not revive an older page.

The process request builder owns a single registration. Register on attach,
close that exact handle before releasing the page's voice resources, and
discard results that finish after a replacement. Never invoke page code while
holding a process lock. Test both orders of release, reattaching the same
function, conversation filtering and a suspended old reader.

## UI consumers

The page composes the chat runtime. Stubs, search results and child controls
have no need to start generation, update model credentials or change devices.
Pass the hydration reader to the viewport, the draft owner and restore operations to the
input effect, the first-commit flow and selected ID to the list, and only the
question and approval controllers to the interaction bar. Keep the prompt
invalidation inputs in the request configuration and preserve their order.
A search that loses ownership must never replace the most recent results.

## Switching and peer operations

Only SwitchingScroll may report completion or failure of the published switch.
LocalChatSelection carries the selected and hydrated identities separately.
A superseded animated scroll must never clear its successor. Open suppression
is consumed atomically. A loading flag with no readers has been retired.

PeerChatCommands retains confirmed work in the phone scope. The sheet owns
only its observer, keyed to the record and audience. After refreshing managed
chats, recheck pairing, record identity, available operation and submission
lock. A cancelled sheet cannot dismiss a later sheet. Dismissing the observer
does not retract an accepted operation. Check PeerChatCommandsTest alongside
the top bar, peer content, delete and two-pane routes.
