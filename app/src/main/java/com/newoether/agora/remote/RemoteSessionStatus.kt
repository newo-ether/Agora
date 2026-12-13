package com.newoether.agora.remote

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
    val confirmed = item.status in setOf("idle", "active", "ready")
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
