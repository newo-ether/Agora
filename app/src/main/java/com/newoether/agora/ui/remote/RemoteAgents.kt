package com.newoether.agora.ui.remote

import com.newoether.agora.model.SubagentSummary
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.displayTitle

internal fun RemoteState.agentSummary(row: RemoteSession): SubagentSummary {
    val live = sessionStatuses[sessionKey(row.id)]
    val status = when (live?.status ?: row.status) {
        "active", "running" -> "running"
        "failed" -> "failed"
        "stopped" -> "stopped"
        else -> if (live?.completedTurnId != null) "completed" else "idle"
    }
    return SubagentSummary(row.id, row.displayTitle("Agent"), null, row.parentId.orEmpty(), status)
}

/** Preserve navigation even when the parent is archived or on another catalog page. */
internal fun List<RemoteSession>.withAgentChildren(): List<RemoteSession> {
    val children = groupBy { it.parentId }
    val ids = mapTo(hashSetOf()) { it.id }
    val visited = hashSetOf<String>()
    val ordered = mutableListOf<RemoteSession>()
    fun append(row: RemoteSession) {
        if (!visited.add(row.id)) return
        ordered += row
        children[row.id]?.forEach(::append)
    }
    filter { it.parentId !in ids }.forEach(::append)
    forEach(::append)
    return ordered
}
