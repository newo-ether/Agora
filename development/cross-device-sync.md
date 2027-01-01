# Cross-device conversation history

The cross-project product, transport and acceptance contracts are maintained
under AgoraDesktop development in crdt-sync.md, e2e-transport.md and
sync-implementation-plan.md. The repository-local contract here owns Android
integration. External agent sessions remain separate.

## Media in model replies

Keep the original Markdown and its chat commitment unchanged. A loaded image
or video card can request a private display copy for a shared model message.
The optional `agora-peer/1+media` phase runs after chat and library receipts.
Fall back to `agora-peer/1` with older peers. Pairing stays unchanged.

Validate the active grant, full root, message and current rendered reference.
A desktop may request a user video from the original Android sender using
kind 3, the zero-based attachment index and the literal slot link `user-video`.
Require an active full grant and a locally sent user message. Only an exact
composer sandbox attachment with matching original URI, name, size and
canonical path under the attachment directory qualifies. The display copy
does not change the historical placeholder or provider input.

Use a local display snapshot or an admitted app-owned video. Never open a
path, URL or device on the peer's instruction. A drive path is a display
identity on Android. It confers no file access. The sender may lack a
snapshot until its owner opens the reply. A video poster has a separate
identity from the original, which is fetched on playback.

Reuse the local receipt across openings. Recent attachments are lookup
hints scoped to a root. Verify bytes before reuse. Never scan conversation
history to find missing media. See the desktop sync prototype for framing.

## Library integration

The shared L1 design and logical cases live in the sibling checkout under
`AgoraDesktop/development/sync-libraries.md` and
`AgoraDesktop/development/sync-library-cases.json`. Consult those files
at the matching review revision in paired checkouts. They own grants,
state joins, field boundaries, deletion, receipts and rollout. The companion
`AgoraDesktop/development/sync-library-implementation.md` describes the
implemented wire format, test coverage and remaining gaps. This section
defines Android integration. v5 remains conversation-only. A phone that
has enabled a library for this pairing requests a signed v6 session. It
never silently falls back to v5. Native Device Sync settings own the four
separate opt-ins. Local timestamps and file sizes are hints. Dots and
durable receipt revisions alone determine causality and delivery.

For category stop and re-enable, follow the shared implementation record's
“Retained identity across category grants” section. Only a unique, pair-local
binding connects a prompt UUID or movable file handle to its shared object ID.
Retain that ID across fresh bilateral grants, while resetting transfer state.
A peer stop retires the agreement and leaves an enabled local switch waiting.
Resume only after both sides accept the new contributions. A local stop stays off.
Import and Forget invalidate the affected bindings. No archive carries them.

The fixture at app/src/test/resources/sync-library-cases.json is shared
with Desktop. Both peers inject the same sorted names and descriptions,
without loading file bodies into the catalog. Local access settings, Shell
capabilities and provider-specific request projection stay in force.
Cross-device provider cache hits are optional.

### Re-pairing a retained conversation

For full history, forgetting the device retires the root and preserves
a detached local graph association while the native conversation survives.
A new explicit share derives a fresh root from the new pair and former root
using SHA-256 over UTF-8 `agora/1/relink/{pair}/{formerRoot}` in lowercase hex.
The receiver rebinds an exact detached match transactionally. Both sides
sharing at once compute the same new root. Old session traffic is rejected.
Private additions require local sharing before outbound publication.
There is no title or content heuristic, no retroactive merge of already
duplicated records and no recreation of mappings discarded by older builds.

| Android owner | Required integration before enabling L1 |
| --- | --- |
| core:model | Implement the pure object join and deterministic conflict projection. Consume identical logical fixtures with Desktop. No Android storage or service dependencies |
| SettingsSystemPromptStore and SystemPromptEntry | Read the durable preferences under the owner. Convert legacy wrappers once through PredefinedVariables. Persist imported structured items with local IDs. Use a dedicated atomic transform preserving the active choice. The current update path can select a newly added or replacement prompt. Never call it unchanged for remote apply |
| SkillManager | Bind portable identities to private skill_db files and descriptions. Route creation, rename, patch and deletion through the manager. Preserve the [Skills contract](skills.md), including the absence of Active Skill |
| MemoryManager | Keep memory_db and its descriptions separate from active_memory.md. Read errors and malformed metadata must surface as repair states. Preserve catalog and active revision isolation |
| PeerSyncService and private sync storage | Schedule bounded library pages on the paired session. Persist mappings, journal, vectors and receipts independently of RoomSyncStore's conversation graph. Keep Skill bodies outside Room |
| Generation and context projection | Capture one coherent authorized prefix per Run under [ordinary prompt ownership](message-generation.md#92-ordinary-generation-system-prompt-ownership). Invalidate affected future previews on publication. Keep existing requests, trace and Plan snapshots unchanged |
| Native Settings and host WebUI | Use host commands with expected base revisions. Only native device settings can authorize a grant. Keep the existing access and modification preferences local |
| Archive owners | Preserve [archive categories](import-export.md). Fence imports against live library publication. Never restore grant metadata from an archive |

Before integration, test process death across DataStore and file publication,
old stock migration, missing/invalid preference JSON, malformed descriptions,
read-only Skill access, denied memory access, exact UTF-8 round trips and
concurrent edits originating from tools. Corrupt input must not be projected
as an empty library. Verify graph-only v5 and mixed-version refusal before
enabling the proposed profile. Use synthetic files and test-private stores.

## Offline graph projection

The pure core:model HistoryReplica consumes verified facts for a single root
incarnation. IDs and immutable payload commitments are lowercase hex encodings
of 32 bytes. A message refers to its real parent or to no parent. The digest
commits to immutable application data. No text comparison or local database
row ID establishes identity. The projection is independent of causal edit
ordering and transport. Validate authorization and payload commitments before
constructing facts. A closed root is never reopened.

Merge by set union. Keep incompatible definitions of one message quarantined
with dependent nodes. Keep incomplete chains pending and cycles quarantined.
Branch removal hides only that subtree, including late descendants. Preserve
hidden facts for recovery classification. Sorted IDs give a stable sibling
order. They imply no timeline order across different parents. No projection
writes Room, changes the selected path or triggers any execution.

Test resources include the same sync-graph-v1.json as AgoraDesktop development.
Its short numeric aliases expand to fixed-width hexadecimal IDs. Test bodies
are committed as UTF-8 SHA-256. These aliases and bodies are test notation
only. Verify fixture bytes and expected partitions together before integration.

## Integration boundaries

Room remains the graph authority. Inbound history cannot own a local live Run
or call admission, automation or completion. Future adapters must commit local
changes and pending replication together, and inbound history and applied
frontiers together. Do not load entire histories during startup. Direct
Dispatch requires separate authenticated admission. No provider, network,
credential store or schema dependency belongs in the pure projection.

## Conversation families

The shared design is in AgoraDesktop development/sync-conversation-family.md.
Only a main conversation may control synchronization. Every owned subagent
conversation inherits every sync property, including when created offline.
Validate ownership and scope in Room as well as native and WebUI actions.
Keep descendants out of the normal conversation list. Receiving history
must never wake a parent, schedule work or grant execution permissions.

Replicate each member's ordered Todo and Goal independently, plus immutable
Compact snapshots and the selected branch's recorded input deltas. The local
include switch affects projection only. See [Plan capture](message-generation.md).
Treat an incomplete descendant as pending on the root. Both upgraded endpoints automatically
backfill active root grants. Reject independent agent deletion while shared.
Remove from This Device discards the local tree even offline and may lose
unsent work. There is no last-copy guarantee. Shared Trash uses deletion
witnesses covering descendants and Plan clocks for recovery.

## Current two-device profile

Version 5 uses the mappings introduced in Room schema 58 for member and Plan mappings and the shared generation inventory in AgoraDesktop
development/sync-text-prototype.md. Keep the pairing on upgrade, refuse
incompatible sessions before writing and rebuild the frontier from Room
after a restart. Persist independent title and pin candidates and retain
removal facts. A partial transfer cannot publish a dangling message. After
the graph commits, missing attachments can be repaired independently.
Schema 57 records file lengths and accepted legacy commitments. A known
original may enrich an exact legacy projection without forking it.

Room schema 59 separates the backup clock from the shared family revision for
private draft saves. The sender can substitute a local per-Run token for the
revision stamp only after validating a complete projection. Mutating a Run,
message, stored detail or identity invalidates its token transactionally.
Only a matching sent ACK permits omitting a body from the sender's offer.
Recheck graph headers, plans and grants. A bounded per-store index may reuse
a verified Run's native byte totals, headers, identities and file slots only
while its Room ticket matches inside the transaction. Read frozen Plan fields
again and remeasure referenced files outside the transaction. For these Runs,
the private ticket differs from the sent stamp so losing the dependency index
forces fresh projection. Always reproject external tool dependencies. A fresh
WANT can still request the original hash. Lost tokens, missing receipts and
races fall back to ordinary projection. No token or draft enters the wire
protocol.

An exact echo in the same authenticated exchange can finish without a second
join only after verifying the sent receipt, checking the received manifest
against that offer and a fresh local projection, and rechecking permission
and file availability. Otherwise use the regular receive and merge path.
An incoming history always uses complete records, never sender-only headers.

### Unchanged conversations after process restart

Room 60 and Desktop SQLite 11 add an initially empty, local `sync_proofs` table.
No pairing change, new frame or feature negotiation is required. Every session
still authenticates, exchanges lifecycle changes, checks the live grant and
generation state, and verifies fresh signed receipts per root. A hit sends
the two ordinary inventory headers. No message rows, Run index or manifest
body are needed on either side when both peers recognize those headers.

A proof binds one roster and root to both signed scope and edit identifiers.
The v1 checksum covers this identity and the four identifiers. Change its
version when projection semantics change. Only full, file-free conversations
qualify. An empty wire member list is normal for one owner with no Plan.
The owner must have a durable membership row. Android verifies its sent
receipt and the peer's identical manifest against a fresh local echo.
Desktop verifies the incoming offer and matches its digest against the
acknowledged local export. Each adapter arms a random token before the
decisive local projection and can publish only while that token survives.
Native conversation, message, Run, membership, content binding and grant
writes invalidate the affected family in the same transaction. Rollback
restores the prior token. No timestamp, message count or UI state proves
equality.

Missing, damaged, obsolete and invalidated proofs take the existing Run
path. Files always retain the normal availability and repair checks.
A peer that requests data still gets the usual signed records, manifest and
requested Runs after re-projection. If the offered identity changed while
waiting, abort that exchange and retry from current state. Never grant access
from a cached identifier or replace local history with a cache entry.

The sibling Desktop checkout owns the repeatable two-process lab.
Run `./development/bench-peer-reopen.ps1 -AndroidRoot ../Agora -Samples 3`
from AgoraDesktop. It checks 12 unchanged conversations after worker exit,
then changes one conversation offline and verifies only that root needs
projection. See `ReopenBenchTest` for the timing boundaries and
`ReopenProofTest` for migration, corruption, write races and revocation.

### Version 5 history checkpoints

Keep the pair and use signed hello 5 and generation inventory 5 together.
Store the last acknowledged edit and Run revision index for each direction
under the private pair directory, scoped by root incarnation. Index entries
cover all wire fields, including exact text and detail bytes. Persist the
sender index only after signature and edit verification. Publish the receiver
index after the database commit and all offered media succeed. An exact
replay without a valid proof can skip the join after restart only with a
matching edit, a fresh identical manifest, current authorization and all files present.
An absent or damaged index is a cache miss. A peer can always request a
previously confirmed Run again. Never trim native rows or use wall time
as proof of delivery.

Build the manifest from canonical Run records without building a single
serialized chat. Each Run and the manifest are individually limited to
16 MiB. Encoded Run records together may occupy 164 MiB including framing.
Request at most 128 Runs and target 4 MiB per checkpoint page, allowing
one larger Run alone. Each data chunk is at most 256 KiB. Verify every
resumed Run against the fresh manifest. A complete dependency graph is
required for the transaction. Room reads native rows and pinned details
in batches of 16. Snapshot and graph validation still visit the history.

One Android connection owns the pair's partial files until exchange cleanup finishes. A device
pause cancels its job and closes the socket promptly. Rapid later restarts wait on the same
connection mutex, even when an intermediate restart is cancelled. Forget waits for that cleanup
before pruning transfer files. No database transaction spans the connection.

For outbound chunks, one Room query checks the bound pair, root and lifecycle mode together.
A missing lifecycle row on a legacy binding remains eligible. A missing binding can only
enter through incoming grant admission. Recheck authorization before sending a file manifest,
requesting more bytes, appending a received chunk and confirming a completed transfer.
A revoked in-flight stream closes without a success receipt. Resume still requires a fresh
authorized manifest and verification of the retained prefix. Answer downloads share a pending
request only for matching pair, binding and occurrence, so a replacement grant cannot join an
older request. Cancelling one waiter keeps the request alive for its other waiters.

## Historical two-device text prototype

Room schema 53 adds only pair-scoped root bindings and immutable ID
commitments. Existing chats and restored archives receive no grants.
The database module owns RoomSyncStore. The transport supplies an authenticated
pair identity and checks that it is still current before every exchange.
The store maps portable IDs to fresh local IDs on receipt, validates both
ancestry graphs independently and adds terminal Runs and messages through the
ordinary Room DAOs in a single transaction with their identity mappings.
Neither local credentials, pending work nor the current branch cursor travel.
Only initial creation imports a title. Existing titles and branch selections
remain local. The full settled graph is the durable retry source for this
prototype. A later incremental transport must preserve the atomicity requirements
above when introducing a separate outbox.

Each direction sends at most 128 distinct roots per authenticated exchange.
More active grants use later exchanges, rotating by root ID after each
attempt even if the attempt fails. Reusing a cached receipt requires a
current binding, and an omitted root has no implied receipt. The wire format
is unchanged so an older peer can refuse grants over its storage limit.

A text-only snapshot is bounded to 256 Runs,
512 messages and 384 KiB of portable text. The store checks local media,
automation and unsupported segments before admitting a share. It pauses a
busy, oversized or incompatible root independently. Local deletion or
unsharing permanently retires the original binding. Forgetting a peer
retires all that pair's bindings while retaining local chats. The original text-only format requires a fresh grant
after rewriting history. Both current peers use the full format below.

RoomSyncStoreTest covers migration from 52, durable replay across restart,
concurrent branches on two stores, rollback after a forced write failure,
busy and malformed input, peer isolation and explicit re-sharing.

## Full conversation history

The native agent trace invariant in AgoraDesktop development/crdt-sync.md
section 4 is normative here. Write the same Room rows and structured segments
as local generation. Preserve literal tool arguments, results, thoughts,
citations and files across import and replay. Do not redact paths or sensitive
substrings in the shared trace. File bindings resolve to verified local copies.
Historical data has no execution authority.

Devices lists the local phone and paired computer. Both endpoints display
the desktop address and an eight-character prefix of the phone device ID.
System device names stay local. The peer switch pauses or resumes exchange.
The existing-chat switches in the chat menu and Settings share once, then
pause and resume that conversation. Device pause does not flip these switches.
The drawer's separate Stop Sync action revokes access and retains the local
correspondence as specified in the shared sync-text-prototype.md contract. Forgetting the paired
device still requires a separate confirmation.

Sync New Chats starts off independently on each device. Enabling it affects
only future ordinary chats. The New Chat menu shows the audience and lets
you override it for this draft. The title bar and welcome message contain
no device label. The first accepted input and the full-history grant commit
in one transaction. A pause or a different pairing requires reviewing an existing
shared draft. A network outage preserves the selection. The drawer offers
sharing controls and per-chat details with retry.

In full history, rewriting an exported generation creates a new portable
branch and preserves earlier history on the peer. A replay alone cannot
bring back the replaced branch. When a new generation depends on the
original, restore its required ancestors through both parent graphs with
fresh local rows and the original verified portable IDs. A locally removed branch
and subsequent descendants stay excluded on replay. Other branches remain
eligible. Moving a shared chat to Trash requires confirmation. Empty Trash
permanently deletes the confirmed set on both devices, including offline
peers on reconnect. The list hides deletion records retained for replay.
Forgetting a device clears only that pairing's local Trash and preserves
normal chats and recovered edits locally.

Room schema 54 adds an explicit full-history grant and a record of the
validated representation for each shared message with extra content.
All active grants include full history. The service promotes legacy text
grants for the current pair before its first exchange, preserving root IDs
and leaving paused devices offline. A fresh root from an authenticated peer starts
as a new local conversation. A retired binding stays retired.

Full history covers all settled branches, tool calls and results, thoughts,
citations, compact rows and supported attachments. Each endpoint remaps
protocol row IDs, tool-round links and attachment references into its own
namespace. Imported runs have terminal status and no active slot. Import
never invokes tools, resumes jobs or installs provider continuation state.
New shares and edits preserve thought text, tool arguments, results and
citations, including any sensitive text or paths written inside them.
Request headers, independent credentials and runtime logs stay local.
Upgrade both devices together. The original trace can only be restored when
one endpoint still holds it. A live generation defers delivery before transferring
the tree or files. An unconfirmed version remains eligible for retry.

Only app-managed bytes are eligible. The importer's filesDir previews must
match the exact `img_<UUID>.img` format. Canonical-path, regular-file and
size checks still apply. The wire representation uses
`agora-media:<sha256>`. A received file must match its declared hash and
length before a local message can reference it. The receiver reuses a
verified match in the same conversation or creates a new private file.
Rollback removes files owned solely by the failed import. Message details
retain their validated wire representation across retries while the local
projection is unchanged, including JSON escaping differences between peers.

One full root allows 4,096 runs, 8,192 messages, 160 MiB of text, details and Plan data,
and 1,024 distinct files of up to 128 MiB each and 512 MiB combined. Android
also bounds each materialized message payload to 1,500,000 bytes for SQLite
cursor safety. Active generations or unsupported content defer the affected
root. Known missing files do not block subsequent messages. FullRoomSyncTest exercises automatic scope migration,
historical tool rows, verified media, duplicate delivery, trace fidelity
and rollback.
