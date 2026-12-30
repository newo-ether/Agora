package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
    val observation = currentCoroutineContext()
    fun current() = observation.isActive && state.value.accessOwner == owner &&
        state.value.verifiedSessionAccess && state.value.capabilities.live && clientFor(state.value) === client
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
                if (row.id !in batch) continue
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
    if (selected.id != id || !selectedAdapter.usesDesktopTurnGrant || canSend) return false
    val status = sessionStatuses[sessionKey(id)]?.status ?: selected.status
    return status == "active" || status == "running"
}

/** Unknown reads retain confirmed presentation; an exact terminal identity can settle it. */
internal fun RemoteState.mergeListedSessionStatuses(
    page: RemoteSessionPage,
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

internal fun RemoteState.withObservedTurn(sessionId: String, runtime: RemoteRuntime?): RemoteState {
    if (runtime == null) return this
    val status = if (runtime.isRunning) "active" else runtime.status.takeIf { it in setOf("idle", "active", "running", "ready") }
    if (status == null && runtime.completedTurnId == null) return this
    val key = sessionKey(sessionId)
    val incoming = RemoteSessionStatus(
        sessionId, status, runtime.activeTurnId, runtime.completedTurnId,
        requestId = runtime.question?.id, approval = runtime.question?.approval != null,
    )
    return copy(sessionStatuses = sessionStatuses + (key to reconcileRemoteSessionStatus(sessionStatuses[key], incoming)))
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

private suspend fun watchSessionPages(
    ids: List<String>, client: FiloClient, state: MutableStateFlow<RemoteState>,
    active: () -> Boolean, onFailure: (Exception) -> Unit,
) {
    while (active()) {
        // The list already supplied exact status. Refresh that same page only after the interval.
        delay(3000)
        try {
            if (!active()) return
            val before = state.value
            if (before.selectedAdapter.isTerminalRoster) {
                // A terminal can leave, appear or switch native sessions via /resume even when
                // the viewport is empty. Re-read the loaded range using the new cursor chain.
                if (before.loading || before.loadingMore) continue
                val page = client.refreshSessionCatalog(before.sessions)
                if (!active()) return
                val current = state.value
                if (current.loading || current.loadingMore || current.sessions !== before.sessions ||
                    current.sessionCursor != before.sessionCursor) continue
                state.value = current.copy(
                    sessions = page.sessions, sessionCursor = page.nextCursor,
                    sessionStatuses = current.mergeListedSessionStatuses(page),
                )
                continue
            }
            val cursors = before.sessions.filter { it.id in ids }.map { it.listCursor }.distinct()
            for (cursor in cursors) {
                val page = client.sessions(cursor)
                if (!active()) return
                state.value = state.value.copy(
                    sessions = state.value.sessions.replaceCatalogPage(cursor, page),
                    sessionStatuses = state.value.mergeListedSessionStatuses(page),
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

/**
 * The catalog owns one delayed viewport or CLI poll, or one merged terminal-sections reader.
 * A refresh may keep the viewport. A different selection cannot inherit its row IDs.
 */
internal class RemoteCatalogObserver(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<RemoteState>,
    private val visible: () -> Boolean,
    private val selection: () -> Long,
    private val connection: (String) -> FiloClient?,
    private val clientFor: (RemoteState) -> FiloClient?,
    private val observeDesktop: (String) -> Unit,
    private val report: (Exception, Boolean) -> RemoteFailure?,
) {
    private var job: Job? = null
    private var viewportSelection = -1L
    private var rows = emptyList<String>()

    fun cancel() {
        job?.cancel()
        job = null
        if (viewportSelection != selection()) rows = emptyList()
    }

    fun observe(deviceId: String, source: String?, ids: List<String>) {
        val snapshot = state.value
        if (snapshot.deviceId != deviceId || snapshot.confirmationPath != source ||
            snapshot.session != null || snapshot.terminalSources.size > 1 || snapshot.selectedAdapter.isTerminalRoster) return
        val allowed = snapshot.sessions.mapTo(hashSetOf()) { it.id }
        val next = ids.distinct().filter { it in allowed }.take(12)
        if (viewportSelection == selection() && next == rows && job?.isActive == true) return
        viewportSelection = selection()
        rows = next
        start()
    }

    fun start() {
        cancel()
        val snapshot = state.value
        if (!visible() || snapshot.session != null || snapshot.addingDevice) return
        val id = snapshot.deviceId ?: return
        if (snapshot.devices.none { it.id == id && it.status == RemoteDeviceStatus.CONNECTED }) return
        val base = connection(id) ?: return
        val selected = selection()
        val source = snapshot.confirmationPath
        fun current() = visible() && selected == selection() && connection(id) === base &&
            state.value.deviceId == id && state.value.session == null && state.value.confirmationPath == source
        if (snapshot.terminalSources.size > 1) {
            job = scope.launch {
                watchTerminalSections(base, state, { isActive && current() }, { report(it, false) })
            }
            return
        }
        if (!snapshot.canRead) return
        val client = clientFor(snapshot) ?: return
        observeDesktop(id)
        val ids = rows.filter { id -> snapshot.sessions.any { it.id == id } }
        val terminal = snapshot.selectedAdapter.isTerminalRoster
        if (terminal && !snapshot.selectedAdapter.canListTerminals || !terminal && ids.isEmpty()) return
        job = scope.launch {
            watchSessionPages(ids, client, state, {
                isActive && current() && state.value.canRead &&
                    (!terminal || state.value.selectedAdapter.canListTerminals)
            }, { report(it, true) })
        }
    }
}
