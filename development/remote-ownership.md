# Android Remote ownership

Applies to [remote sessions](remote-sessions.md) across all Filo adapters. Preserve
the current screen API and wire protocol. RemoteViewModel is the composition and
selection entry point. Durable execution stays with the selected adapter.

## Integration rules

* RemoteClientScope owns the active scoped-client cache and weak origin index.
  Resolve the base from the live directory on every lookup. A replaced base at
  the same address invalidates its descendants. A legacy source cannot act on a
  multi-adapter connection. For a named adapter require the same nonempty native
  scope. Removing a device drops cache entries without changing the directory.
  Keep origin checks for outstanding requests even after cache eviction.
* RemoteReadLifetime owns the selected-screen sequence, read sequence, visibility
  and polling job in the existing view-model scope. A selection change invalidates
  selection-bound notices and callbacks. Refresh invalidates reads independently.
  Increment the read sequence before cancelling the previous poll. Never create
  an independent scope. Keep hydration reset before invalidation, then cancel
  history and catalog work and stop desktop observation in the existing order.
* RemoteNoticeSink owns a single per-screen buffered channel and diagnostic timer.
  Report the original failure category, detail and HTTP status. Keep secrets out
  of diagnostics. A suppressed notice still records the stage. Preserve the
  original selection for already classified notices. Close the channel only after
  the owner-cleared event and attachment reclamation.
* The screen still applies pages under its history mutex. Every suspending history
  boundary rechecks the read sequence. Publish access, runtime and receipts
  together. Keep existing retry routing, unread and scroll policies.

## Verification and rollback

Use isolated clients and synthetic identities. Cover re-selection, device removal,
adapter replacement, stale polling cancellation and a late response after refresh.
Run remote unit tests including connection recovery, retry notices, session
management, hydration and settings mutations. Compare CLI and Desktop grants with
the existing fixtures. Revert the owners and their wiring together to roll back.
No server changes, stored data migration or user-visible changes are expected.
