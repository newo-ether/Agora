package com.newoether.agora.ui.remote

import com.newoether.agora.model.SubagentSummary
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.displayTitle
import com.newoether.agora.viewmodel.SubagentFamilySnapshot

internal fun RemoteState.agentSummary(row: RemoteSession): SubagentSummary {
    val live = sessionStatuses[sessionKey(row.id)]
    val selected = runtime?.takeIf { row.id == session?.id && verifiedSessionAccess }
    val status = when (selected?.status?.takeUnless { it == "unknown" || it == "notLoaded" }
        ?: live?.status ?: row.status) {
        "active", "running" -> "running"
        "failed" -> "failed"
        "completed" -> "completed"
        "stopped" -> "stopped"
        else -> if (live?.completedTurnId != null) "completed" else "idle"
    }
    return SubagentSummary(sessionKey(row.id), row.displayTitle("Agent"), null,
        sessionKey(requireNotNull(row.parentId)), status)
}

internal fun List<RemoteSession>.catalogRoots() = filter { it.parentId.isNullOrBlank() }

/** Resolve only direct children. A selected child obtains its own access on open. */
internal fun RemoteState.conversationAgents(parent: RemoteSession? = session): List<RemoteSession> {
    parent ?: return emptyList()
    val listed = sessions.filter { it.parentId == parent.id }.associateBy { it.id }
    val direct = parent.agents?.map { agent ->
        listed[agent.id]?.copy(agentName = agent.name)
            ?: RemoteSession(agent.id, "", parent.cwd, 0, parentId = parent.id, agentName = agent.name)
    } ?: listed.values
    val ancestors = generateSequence(parent) { it.returnTo }.mapTo(hashSetOf()) { it.id }
    return direct.filter { it.id.isNotBlank() && it.id !in ancestors }.distinctBy { it.id }
        .map { it.copy(returnTo = parent) }
}

/** Use the actual parent snapshot across sibling switches, even before the child's first page. */
internal fun RemoteState.agentRows(): List<RemoteSession> {
    val current = session ?: return emptyList()
    val parent = current.returnTo?.takeIf { it.id == current.parentId }
        ?: sessions.firstOrNull { it.id == current.parentId }
        ?: return conversationAgents()
    val siblings = conversationAgents(parent)
    // Codex can also nest agents. Keep the selected child's own descendants reachable.
    return (siblings + conversationAgents()).distinctBy { it.id }
}

internal fun RemoteState.agentFamily(rows: List<RemoteSession>): SubagentFamilySnapshot? {
    val current = session ?: return null
    val parent = current.parentId ?: current.id
    return SubagentFamilySnapshot(sessionKey(parent), rows.map { agentSummary(it) })
        .forSelection(sessionKey(current.id))
}
