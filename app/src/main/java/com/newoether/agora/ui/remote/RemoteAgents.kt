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

internal fun List<RemoteSession>.catalogRoots() = filter { it.parentId.isNullOrBlank() }

/** Resolve only direct children. A selected child obtains its own access on open. */
internal fun RemoteState.conversationAgents(): List<RemoteSession> {
    val parent = session ?: return emptyList()
    val listed = sessions.filter { it.parentId == parent.id }.associateBy { it.id }
    val direct = parent.agents?.map { agent ->
        listed[agent.id]?.copy(agentName = agent.name)
            ?: RemoteSession(agent.id, "", parent.cwd, 0, parentId = parent.id, agentName = agent.name)
    } ?: listed.values
    val ancestors = generateSequence(parent) { it.returnTo }.mapTo(hashSetOf()) { it.id }
    return direct.filter { it.id.isNotBlank() && it.id !in ancestors }.distinctBy { it.id }
        .map { it.copy(returnTo = parent) }
}
