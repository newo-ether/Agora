# Client parity and regression contract

Agora Android and Agora Desktop share a product. Start from the same user
intent, permissions, branch, model settings and ordered events. Compare what
the user sees, what the agent sends and what survives restart. Match identities
by relationships. Preserve independent occurrences even when content matches.

## Change both sides deliberately

1. Identify the applicable rows below during design. Add any missing row
   before implementing a shared feature. Name the owner and supported surfaces
   on both clients. Start with [interface routes](interfaces.md).
2. Write the expected transition and one negative example. Record old and
   new behavior, command or payload changes, compatibility and cancellation.
   Coordinate updates to both contracts, fixtures and clients. An unsupported
   capability stays unavailable until the peer advertises it.
3. Test both clients with equivalent synthetic input. Save the before and after
   observations at the decision, persistence and display boundaries. For a
   cross-client protocol, test both directions and a stale or older peer.
4. Apply the [closeout](operations.md#required-closeout-for-every-task). Distinguish
   an accepted platform choice, an existing gap and a new regression. An
   unmatched observation stays open. A common green suite alone cannot establish
   equivalent behavior. Record the two revisions and test evidence in review.
5. Keep this file, [agent loop parity](agent-loop-parity.md), [WebUI chat sync](webui-chat-sync.md)
   and [long browser traces](webui-long-traces.md) identical in both repositories.
   Update the root architecture map and local interface and UI guides when a
   boundary moves. Run `./development/verify-docs.ps1 -PeerRoot <sibling>` and
   compare the bytes of the shared WebUI contracts separately.

## Shared acceptance scenarios

Use the [Android alignment scenarios](agent-loop-parity.md#alignment-with-android)
for queue, retry and explicit-open recovery. The table specifies acceptance
criteria. Record actual outcomes separately for each build.

| Feature | Compare on both clients | Include a failure or race |
| --- | --- | --- |
| Agent loop | Apply every affected [loop transition](agent-loop-parity.md), including tool admission, retry, checkpoint, Stop and recovery. Compare effect counts, request order and persisted graph. | Delay a result beyond cancellation and deliver it twice. No stale write or second release. |
| Composer and guidance | Same text, attachments, model choice, queued order and edit targets. An accepted queue entry clears only its matching draft. Show Stop for the ongoing run. Preserve pending direct submission until receipt. | Type or switch conversations while acceptance is pending. Remove one queued entry by identity. |
| History, branches and actions | Compare edit, regenerate, fork, delete, copy, sharing and sibling selection on user, assistant and Compact rows. | Change the selected branch or revoke a grant while the menu is open. No fallback to a nearby row. |
| Context and Compact | Same retained branch, model capacity, reserve, tool allowance and marker. Compact details and three-dot menu track actionable states. Remote uses the native owner's context. | Replace or delete a marker during an estimate. Old results cannot restore old counts. Preserve sheet scroll during streaming. |
| Models, settings and providers | Compare defaults, explicit selections, aliases, option visibility, reasoning, tool support, streaming events and error classification. | Missing model, stale form, account switch or cancelled edit must not silently change endpoint or credentials. |
| Tools, agents and execution | Match available definitions, confirmation scope, arguments, result identity, Todo, Goal, Ask User and subagent lifecycle. | Deny access or Stop during confirmation. No duplicate call, child grant expansion or leaked local secret. |
| Remote and WebUI | Compare native actions, permission visibility, revision checks, attachment limits, queue and acknowledgement. For session lists use the source's harness semantics. | Disconnect, reconnect and replay an older frame. Hide empty desktop placeholders. Preserve an active CLI including an empty or resumed session. |
| Existing-chat [WebUI sync](webui-chat-sync.md) | Inspect from the top menu and from a drawer row while another chat is open. Compare Start, Stop, Retry and details against native ownership. Keep the New Chat switch independent. | Use synthetic pairs. Change the grant or connection while waiting for admission. Reject stale and reused offers. Stop revokes access and preserves history. |
| [Long browser traces](webui-long-traces.md) | Use the same Android-owned assets on both hosts. Compare item order, live tail, expanded details, scroll, keyboard focus and Todo interaction. | Replace a detail body while its summary is unchanged. Verify the latest content and test hit targets after closing the sheet. Measure browser rendering separately from transfer. |
| Schedules and notifications | Compare trigger identity, execution target, status and completion reason. Ordinary answers and silent maintenance have different notification rules. | Cancel and recreate a timer. A stale alarm cannot run its replacement. Compact alone must not announce a new answer. |
| Import, export and backup | Verify categories, retention presets, custom count validation, deletion only after successful backup, archive preview and selected import. | Cancel an import, use unsupported data or fail a write. Keep previous backups and unrelated categories intact. |
| Sync and privacy | Compare graph identity, incremental updates, independent duplicates, tombstones, access and explicit sharing. Include settings changes initiated at either end. | Revoke, reconnect, regrant. Preserve correspondence and require fresh bilateral permission. |
| Media, voice and rendering | Compare attachment order, drafts, citations, tool cards, Markdown, progress, selection, interruption and restored content. | Change width, locale or focus during a stream. Check missing media and unsupported formats. |
| Other shared features | Register a row and link the owning contract. Specify fields, state, failure, platform reach and tests. | Define a counterexample that would detect bypassing the intended owner. |

## UI parity and platform choices

Use each [component catalog](ui-components.md). Compare hierarchy, semantic color,
rounded surfaces, typography roles, spacing rhythm, icon meaning, action order,
disabled reasons, destructive confirmation and progress. Inspect narrow and wide
layouts, light and dark themes, text scaling, localization, input focus, reduced
motion and accessibility labels. Preserve draft, selection and reading position
through updates. Capture paired observations with synthetic data where authorized.

Desktop page transitions may use crossfade. Android does not need that animation.
Window resizing, tray, keyboard shortcuts and pointer affordances can complement
touch, system Back, share sheets and phone permissions. Keep action outcomes and
data semantics consistent. Native shell, mobile device control, local inference,
search availability and notification delivery depend on supported capabilities.
A capability gap must be explicit. A new exception needs an owning contract,
rationale, affected surfaces, fallback and regression case on each client.

## Verification routes

- Android runs the focused JVM suites, the repository build and architecture
  checks. Desktop runs `./development/verify-baseline.ps1 -AndroidRoot ../Agora -WindowsUi`
  on Windows. It includes provider fixture comparison. Use the actual sibling path.
- From Desktop run `./development/verify-sync-graph.ps1`, `./development/verify-archives.ps1`
  and `./development/verify-peer-sync.ps1` sequentially with `-AndroidRoot ../Agora`
  for cross-client integration. Use isolated profiles and loopback. Record
  results separately from normal unit tests and live-device acceptance.
- Match at least one positive and one negative case per affected row to named
  tests, manual observations or an explicit blocker. A passing check of document
  identity measures only the written contract.
