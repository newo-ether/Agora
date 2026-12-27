package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Parent metadata includes names only. Observe the visible family without opening child threads. */
internal suspend fun watchRemoteAgentStatuses(
    state: MutableStateFlow<RemoteState>, owner: String, ids: List<String>,
    clientFor: (RemoteState) -> FiloClient?,
) {
    val snapshot = state.value
    if (snapshot.accessOwner != owner || !snapshot.verifiedSessionAccess ||
        !snapshot.capabilities.live) return
    val batches = ids.distinct().filter { it != snapshot.session?.id }.chunked(12)
    if (batches.isEmpty()) return
    val client = clientFor(snapshot) ?: return
    fun current() = state.value.accessOwner == owner && state.value.verifiedSessionAccess &&
        clientFor(state.value) === client
    while (current()) {
        for (batch in batches) {
            if (!current()) return
            val incoming = try {
                client.statuses(batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error is FiloHttpException && error.status in setOf(401, 403, 404, 501)) return
                break // Keep the last known statuses during a transient read failure.
            }
            if (!current()) return
            val now = state.value
            val statuses = now.sessionStatuses.toMutableMap()
            for (row in incoming) {
                val key = now.sessionKey(row.id)
                statuses[key] = reconcileRemoteSessionStatus(statuses[key], row)
            }
            if (statuses != now.sessionStatuses) state.value = now.copy(sessionStatuses = statuses)
        }
        delay(3000)
    }
}

// An open turn can outlive its original Desktop connection. Re-read the latest
// snapshot while visible until the original host grants control or the turn ends.
// The catalog hint never authorizes a write, a subscription or an automatic send.
internal fun RemoteState.awaitingDesktopAccess(id: String): Boolean {
    val selected = session ?: return false
    if (selected.id != id || selectedAdapter.id != "codex-desktop" || canSend) return false
    val status = sessionStatuses[sessionKey(id)]?.status ?: selected.status
    return status == "active" || status == "running"
}

/** Unknown reads retain confirmed presentation; an exact terminal identity can settle it. */
internal fun RemoteState.mergeListedSessionStatuses(
    address: String, page: RemoteSessionPage,
): Map<String, RemoteSessionStatus> {
    val exact = page.statuses.associateBy { it.id }
    val listed = page.sessions.mapNotNull { session ->
        val key = sessionKey(session.id)
        val old = sessionStatuses[key]
        val item = exact[session.id]
            ?: session.status?.let { old?.copy(status = it) ?: RemoteSessionStatus(session.id, it) }
            ?: return@mapNotNull null
        val confirmed = if (item.status == "running") item.copy(status = "active") else item
        key to reconcileRemoteSessionStatus(old, confirmed)
    }.toMap()
    return sessionStatuses + listed
}

internal fun reconcileRemoteSessionStatus(
    old: RemoteSessionStatus?, item: RemoteSessionStatus,
): RemoteSessionStatus {
    val confirmed = item.status in setOf("idle", "active", "ready", "running", "failed", "stopped", "completed")
    val resolved = if (!confirmed && old != null) {
        if (item.completedTurnId != null && item.completedTurnId == old.activeTurnId) {
            item.copy(status = "idle", activeTurnId = null)
        } else old
    } else item
    return resolved.copy(hasUnreadTurn = resolved.hasUnreadTurn ||
        item.completedTurnId != null && (old?.activeTurnId == item.completedTurnId &&
            old.completedTurnId != item.completedTurnId ||
            old?.hasUnreadTurn == true && old.completedTurnId == item.completedTurnId))
}

internal suspend fun watchVisibleSessionPages(
    address: String, ids: List<String>, client: FiloClient, state: MutableStateFlow<RemoteState>,
    active: () -> Boolean, onFailure: (Exception) -> Unit,
) {
    while (active()) {
        // The list already supplied exact status. Refresh that same page only after the interval.
        delay(3000)
        try {
            val cursors = state.value.sessions.filter { it.id in ids }.map { it.listCursor }.distinct()
            for (cursor in cursors) {
                val page = client.sessions(cursor)
                if (!active()) return
                state.value = state.value.copy(
                    sessions = state.value.sessions.replaceCatalogPage(cursor, page),
                    sessionStatuses = state.value.mergeListedSessionStatuses(address, page),
                )
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (!active()) return
            onFailure(error)
            // A failed read does not erase the last confirmed presentation.
            if (error is FiloHttpException && error.status in setOf(401, 403, 404, 501)) return
        }
    }
}
