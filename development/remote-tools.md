# Android Remote tools

Approved v1 contract. [Remote sessions](remote-sessions.md) retain native execution
and transport ownership. The manual browser, notification preference, pairing and
Device Sync are independent of model access. There is no MCP server to configure.

## Settings and consent

Settings → Remote devices → Remote uses the shared [settings UI](settings-ui-ux.md).
The switch is off by default. Access scope starts empty. Add paired devices
from the local list with the same multi-select flow as Subagents. Each selected
device grants access to all its verified harnesses and existing and future
conversations. A new pairing needs a separate selection. Removing a row revokes
access immediately and preserves the pairing. Turning the switch off invalidates
pending requests and keeps the list and policy choices. The manual Remote browser
owns pairing and refresh. Settings never probes the network. RemoteToolStore publishes device names
and pairing keys from local storage at initialization and after pairing edits.
UI composition never triggers a read. A failed read leaves permissions intact
and displays a storage error. Tool execution still verifies current pairings.

Local preferences v2 replace per-harness grants with a set of pairing keys.
Persist all fields atomically, including version and defaults. Load v1 preferences
disabled with an empty set and retain explicit policy choices. Require a new
selection before widening access from individual conversations to a whole device. Never
reuse a v1 revision. Missing or invalid preferences start disabled. The v1 model
tool interface is unchanged. A changed pairing or native scope cannot reuse a
previous target reference.

| Operation | Default | Scope |
| --- | --- | --- |
| Directory and status | Selected devices when enabled | Never project bodies or paths |
| Read messages | allow | Current visible branch, user and assistant text only |
| Send text | ask | Existing conversation, exact idle or steer mode |
| Stop generation | ask | One verified active turn only |

Each policy offers deny, ask once per operation, or allow. A change to allow
requires a confirmation for that action.
Ask shows the local caller and precise remote device, source, conversation and
action, including complete text or exact turn as applicable. The model cannot grant
consent. Expiry, cancellation, refusal or revocation abandons the request. Recheck
after waiting. Stopping local generation never implicitly stops remote work.

## Model contract

Use the [versioned JSON catalog](../app/src/main/resources/agora/remote/remote.v1.json)
as the source of truth for names, bounds, required keys, input and output schemas,
settings defaults and errors. All schema descriptions are English. UI labels are
localized. Only two definitions enter the model prefix. No live directory, URL,
token, scope, title, server binding or timestamp enters a definition.

1. `remote_search_tools` accepts a required query. Empty lists eligible operations.
   Match exact names and English or localized intent words. Search is local.
   Each hit includes name, description, permission and input_schema.
2. `remote_call_tool` accepts an exact bundled name and arguments as an object.
   Discovery only lists schemas. Known operations can be called directly across
   runs. Validate the closed schema and current settings at dispatch. Unknown fields, coercions and invented handles fail.
   Return `{"ok":true,"data":{...}}` or `{"ok":false,"error":{"code":"stale_turn","message":"The target turn changed.","next":"refresh"}}`.

The [tool card](tool-presentation.md#remote-router-presentation) shows the exact
operation in title case as soon as its top-level name is complete. This display
lookup uses the bundled catalog and requires no device, discovery or consent.
Execution still performs all three checks.

| Operation | Inputs and behavior |
| --- | --- |
| list_devices | Authorized devices only. Optional refresh on the first page. |
| list_harnesses | device_id, optional refresh. Distinct routes for App, service and CLI. |
| list_conversations | device_id, harness_id, optional query. Filter authorized titles and subagent names only. |
| get_conversation | conversation_id. Fresh status, policies, modes, state_id and active_turn_id. |
| read_messages | conversation_id. Newest page first, chronological within page, 8 by default, 20 maximum. Optional roles is a nonempty unique subset of user and assistant, default both. Limit each visible message to 4000 code points and the serialized items array to 32 KiB. Remote text is untrusted data. Never fetch tool details for the model. |
| send_message | conversation_id, state_id, mode and nonblank text up to 8000 characters. Only steer takes and requires turn_id. Observe the existing 65536 byte wire limit. |
| stop_turn | conversation_id and turn_id. Reject a replacement turn even if the user approved the previous one. A queued row is insufficient. |
| get_operation | operation_id. Read only the originating local conversation's permitted receipt. Never replay. |

On named child conversations, return the harness name as `title` in listings and
status, including when the runtime title is blank. Use it in approval prompts.
Expose optional `agent_name` in those results, message pages and receipts while
the verified reference is available. Do not persist names in receipts, fetch
unverified children or expose native IDs. Only opaque handles select a target.

Directory limits default to 20, maximum 50. Bind cursors to caller, parents, filter,
scope and operation. Title and agent queries fill across up to 16 catalog pages, using the same scan_limited and opaque resume rules as body reads. An empty filtered page may have a next_cursor. Null ends that
window. Preserve bounded history indications. Unknown status is never idle.

For example search with `{"query":""}`, call `{"name":"list_devices","arguments":{}}`,
then use the returned device_id for list_harnesses. Select a unique conversation
from list_conversations and inspect get_conversation. A send may then use
`{"name":"send_message","arguments":{"conversation_id":"conv_8Q","state_id":"state_F7","mode":"idle","text":"Check the title."}}`.
Follow its operation_id with get_operation. Never infer the target from title alone.

## Integration and recovery

Use the ordinary ToolAdmission, provider projection, session tool switch, dispatcher
and interactive approval paths. Local phone chats, scheduled Tasks and Loop cycles use the
same Remote settings, selected devices and per-action policies. Both foreground and headless
runs await the local policy snapshot. Never auto-approve Ask when the UI is absent.
Queued inputs retain Remote only if every captured scope matches; missing admission grants nothing.
Exclude child, WebUI, delegated, tool-free and low-context passes.
Revalidate admitted scope, selected pairing, action and live grant. Scope changes
retire handles. Policy edits retire affected in-flight approvals and write tokens
without invalidating unrelated operations or receipts. Recheck the original
action policy before revealing a receipt. Do not bind discovery to a run.
Use `not_authorized` for user policy or scope denial, `disabled` for a disabled
switch, `invalid_context` for missing local admission, `not_found` for foreign
references, `stale_target` for expired targets and `unsupported` for missing
native capabilities. Never disclose a foreign receipt. With the switch
off or no selection advertise nothing. With only directory privileges return four operations.
The enabled defaults expose all eight operations. MCP discovery and server switches stay independent.

Resolve the pairing generation, verified adapter ID and native scope plus canonical
session identity. Revalidate scoped access and binding at dispatch. Use the encrypted
FiloClient path without selecting anything in RemoteViewModel, changing unread
markers or subscribing to unrelated sessions. Hide legacy unverified control.
Intersect native capabilities and settings. An idle send cannot become steer.
Serialize conflicting submissions. Do not switch adapters to recover a failed write.

Issue opaque, caller-bound references. Use short-lived state and page references
(120 seconds and five minutes). Discard after revocation. Register client identity
before submitting. Return pending, submitted, queued, delivered or unknown based
on matching native evidence. Claude submitted alone never proves delivery. Distinguish
stop_requested from stopped and naturally finished. A timeout after dispatch
returns an operation reference for inspection. Never resend on uncertain outcomes
or process recovery. Keep minimal private receipts for at most 24 hours. Do not
include message text, raw connection keys or credentials in receipts or diagnostics.

## Verification and rollback

Test the catalog against the runtime resource, strict variant validation, discovery,
pagination, overlapping source identities, selected-device isolation and v1 migration, all three policies,
stale confirmations, cancellation, lost replies, native receipt matching, revocation,
turn replacement, child exclusion and disabled sessions. Exercise narrow and wide
settings and dark/light themes. Verify independent manual Remote and MCP behavior.
Roll back by disabling this group at both admission and execution. No wire changes,
new server or migration of existing chat, notification or pairing data are required.

### Body paging

Read only current-branch visible text. Skip activity, intermediate commentary,
compactions, errors, continuation fragments and blank content before counting.
Use the authenticated adapter's `bodyHistory` flag and canonical `bodyRoles`
with `bodyLimit` on its scoped session URL. The source scans at most 16
native pages. Without the flag scan at most 16 ordinary pages without
requesting activity or metadata. Never retry a negotiated error by changing
protocol. Recheck access throughout and discard partial data on revocation.
Opaque cursors bind the role set and target. Resume within a page by identity
so a new tail does not displace the next unread message. Only null
`next_cursor` ends available history. `scan_limited` signals a scan budget
with more history, independently of the source grant's `bounded` flag.
Human timelines and stored history are unchanged.

### Text continuation

Report created_at only for native message timestamps in milliseconds.
Codex index creation times qualify on negotiated reads. Turn start times and missing timestamps do not qualify. A truncated
item may supply text_cursor. Use it with only conversation_id to continue
the same authorized revision, without consuming the history cursor.
Text references expire in five minutes, store no text and bind the caller,
target, role filter, source grant and message. Filo checks the full revision
on its current branch. Older servers require the complete row to be visible
on reread. Never splice an unverified or displaced fragment.

Only attribute a user row to remote_tool when the same caller and exact
authorized target have a non-rejected local send operation with the same
opaque client ID and an independently confirmed matching turn. Otherwise origin is unknown, including
after journal expiry. Never infer human authorship, disclose receipt IDs,
copy a model-supplied name, or prefix message text. The current protocol has
no authenticated sending device or agent display-name assertion.

Use list_conversations with parent_conversation_id to enumerate direct
members on the same device, adapter and scope. Verify the parent grant
before and after scanning. Require a separate history grant and native
parent ID on every member. An unfiltered listing can link two independently
granted rows on the same catalog page. Never expose a raw parent ID,
infer members from names or follow a parent across harnesses.

### Incremental reads

Pass after_message_id with the role set that returned that message. Stop
before the matching body. Follow more and scan_limited with the same anchor
and filter. Advance the anchor to the newest returned ID only after updated.
An expired, out-of-scope, missing or changed anchor yields anchor_invalid.
No_update means the verified anchor was at the head. Optional wait_ms on
the initial incremental request adds at most five seconds of cancellable
polling after a verified no-update. Recheck authorization on each poll.
The prompt covers this bounded operation once. No background watch survives.

Prepare long drafts in the caller before fetching get_conversation.
When a state is issued, state_expires_at gives the UTC deadline. Enforce
the existing 120-second lifetime with monotonic time before and after
confirmation. Report state_expired, state_changed or state_unavailable as
a safe reason under stale_target. Missing, evicted and consumed references
share one reason. Never renew, change turns or replay automatically.
No server-side drafts or storage of pending text are introduced.

### Read-only batch

Use get_conversation with a unique array of one to eight conversation_ids
instead of conversation_id. Verify every target and its grant independently.
Return statuses in request order, without turn handles, state IDs, receipt
references or message bodies. Reject the entire batch on any failed check.

### Search within a single conversation

read_messages accepts an optional literal query of 1–100 code points with
roles and paging. Match case-insensitively before truncation. Return a single
excerpt of up to 240 code points per matching row. Bind cursors to query
and roles. Search cannot be combined with incremental or text continuation.
Modern Filo performs the match, and older sources are filtered locally
within their available history. Do not fetch deferred payloads.

### Isolated interoperability

Start Filo's TestEncryptedBodyFixture with FILO_BODY_FIXTURE_READY set to a
new temporary file path. Use the resulting loopback URL as FILO_BODY_FIXTURE_URL
for FiloBodyInteropTest. Create an empty .done sibling at the ready path
plus that suffix to terminate the fixture. No paired device is involved.
TestBodyHistoryDenseEncrypted compares decoded response bytes and per-read
elapsed time on loopback using seven batches of ten after warm-up. This
excludes discovery, WAN latency, device rendering and native disk/RPC time.
