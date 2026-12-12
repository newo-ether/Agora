# Folder Sync Contract

Status: authoritative product, persistence, and security contract for multi-device folder sync,
2026-11-25.

This document owns the feature that keeps several Agora installations on the same conversations
through a user-picked Storage Access Framework folder (typically a Google Drive folder). It does
not change the archive format, the import strategies, or the portable-settings allowlist; those
remain owned by [import-export.md](import-export.md).

## 1. Canonical owners

- `data/sync/ChatSyncTarget` owns the SAF tree: the `devices/` and `deleted/` subfolders, listing,
  streaming reads, and create-and-stream writes.
- `data/sync/ChatSyncManager` owns pull/push ordering, dirty detection, the applied-file cursor,
  the active-Run guard, and the user-visible state machine.
- `data/sync/ChatSyncArchiveFilter` owns the read-side rewrite that selects the conversations a
  pull imports. It never parses message graphs.
- `data/sync/ChatSyncTombstones` owns converged deletions, locally and in the shared folder.
- `data/sync/ChatSyncArchiveCrypto` owns the optional passphrase envelope.
- `ChatSyncPreferenceStore` owns device-local sync state inside the existing `settings` DataStore.
- `ConversationRepository.recordSyncedDeletions` is the only deletion hook; it is installed by
  `AppContainer` and is a no-op in tests or when sync is unavailable.
- `ChatSyncWorker` owns the background entry point. `ChatViewModel` schedules it at startup.
- `ui/chat/ChatDrawerContent` owns the conversation-list pull-to-refresh entry: it shows the
  standard Material pull indicator while `ChatSyncState.syncing` and requests the same full sync.

## 2. Transport layout

```
<picked tree>/
  devices/<deviceId>.agora        one complete archive per device
  deleted/<hexConversationId>.json  deletion tombstones
```

`deviceId` is a random 12-hex value created on first use and stored in DataStore. The archive is
written by the ordinary `DataExporter` with the `conversations`, `settings`, and `system_prompts`
categories and never with `api_keys`. The previous successful upload is kept as the incremental
export baseline in app storage. When a passphrase is set the uploaded bytes are the same ZIP,
and each tombstone is its JSON payload, sealed with the `AGORA-SYNC-1` AES-256-GCM envelope; the
baseline stays plaintext on the device.

SAF cannot rename, so a push deletes the previous document and creates the new one. A reader that
sees a missing or partial file imports nothing and retries later; the applied-file identity stores
the provider's last-modified/size pair, so a completed retry is not re-imported.

## 3. Convergence rules

1. A pull downloads another device's archive, decrypts it if needed, and keeps only conversations
   whose archived `dataChangedAt` is strictly greater than the local row's watermark. A version
   below 5 is skipped: it cannot be filtered per conversation.
2. The kept conversations, their media, `conv/tasks.json`, and the rebuilt `conv/index.json` are
   written to a cache archive and imported through the ordinary `DataImporter` with `MERGE`
   (settings and system prompts use `MERGE` only when the settings rule below includes them;
   memories and API keys are always `SKIP`).
3. Appended messages, Runs, tool rows, and media therefore converge; a stale archive can never
   replace newer local conversation metadata because the filter removes it before import.
4. Settings are last-archive-wins *for a device that has not drifted*: the pull imports settings
   only while the device's current portable settings equal the snapshot it last uploaded. A local
   change wins that round and is pushed instead.
5. Deletions are permanent. `ConversationRepository.deleteConversation` records a tombstone for
   the conversation and its owned children before the rows disappear. A pull adopts tombstones
   only from devices it has already applied an archive from, then deletes matching local rows
   through the ordinary repository deletion.
6. A pull is skipped while any Run is active (`runs.activeSlot IS NOT NULL`). A push is always
   allowed because `DataExporter` reads an independent snapshot.
7. No sync runs without a picked folder and the enabled switch. Pull and push are serialized by a
   process-wide mutex, so the worker, the settings page, and the drawer refresh never overlap.
   Pulling down on the conversation list requests the same sync and never creates a second path.

A configured passphrase is a confidentiality commitment for the whole folder. A plaintext archive
from another device is refused with `UNSEALED_ARCHIVE` instead of imported, and a plaintext
tombstone is ignored, so a peer that never enabled the passphrase cannot downgrade the folder. A
sealed file arriving on a device without the passphrase still reports `PASSPHRASE_REQUIRED`.

## 4. Required verification

- Filter unit tests: kept conversation plus media copied, skipped conversation's item and media
  absent, rebuilt index parses, settings entries excluded when asked.
- Crypto tests: round-trip, wrong passphrase fails closed and leaves no plaintext output.
- Tombstone tests: adopted deletions are not re-adopted; unknown-device tombstones are ignored.
- Manager behavior: a conversation whose remote watermark is not newer is not imported; an applied
  archive is not re-imported; a failed write leaves the identity unrecorded.
- UI: the Data Control section renders switch, folder, passphrase, status, and the manual trigger
  under every supported locale.

## 5. Known limits

- Two devices editing the same conversation before either syncs: the newer `dataChangedAt` wins the
  shared row; the other device's extra messages still merge, but its branch/title/draft edits in
  that conversation are replaced. Field-level merge is out of scope.
- Wall-clock watermarks from two devices are compared directly. Heavy clock skew can make a newer
  edit look older until that device syncs again.
- Every push uploads a complete archive; only local export work is incremental. Large media
  histories make each upload large.
- Deletions are never pruned. `deleted/` grows by one small file per deleted conversation.
- Turning encryption on rewrites this device's upload and sends sealed copies of its pending
  tombstones. Tombstones written before the change stay plaintext and are ignored by devices that
  now require sealing; archives from devices without the passphrase are refused until they set it
  and push again.
- There is no writer authentication. Anyone with write access to an unsealed folder can inject a
  conversation with a future `dataChangedAt` or forge a deletion; with a passphrase set, unsealed
  files are refused, but anyone holding the shared passphrase can still write valid files. Signing
  per device with trust-on-first-use is a possible follow-up, not part of this contract.
- Attachments are transferred only with the conversations that reference them; a conversation kept
  local keeps its local media and does not re-download the remote copy.
