# WebUI existing-chat sync

Both hosts serve the same browser assets. Match the native existing-chat toggle
in the top menu and Start / Stop Sync plus Sync details in the drawer.
Only paired, visible, eligible user root chats participate. Preserve the existing
new-chat switch. Fetch lazily on menu open. No data sharing starts on read.

Send conversation_sync with connectionId, seq, actionId (>0), conversationId and
value = inspect | start | stop | retry. For mutations require requestId from the
latest inspection, consumed once. The response type conversation_sync echoes all
four identities and includes success (boolean), available (boolean), shared
(boolean), device (display name), requestId (opaque), optional status (short
state code synced/pending/syncing/paused/blocked/offline), canRetry (boolean), paused (boolean), lastConfirmed (Unix milliseconds or absent).
For ineligible or unpaired chats return available=false. Never expose pair
secrets or arbitrary paths. Drawer targets can differ from the open chat.
A disabled or stale connection, changed open sequence, target, pair, eligibility
or share state must never mutate. Re-read authoritative state after success.
Stop revokes sharing and preserves history. Retry only for an active share.
No archive, deletion, conflict resolution or pairing commands in this surface.

Verify both hosts with synthetic paired state or test doubles. Cover stale
requests, disconnect/reconnect, unpaired, drawer versus open, stop and failed
actions. In the browser reject stale replies, guard double activation, keep
dialogs accessible and use existing localized labels. Exercise no real shares.
