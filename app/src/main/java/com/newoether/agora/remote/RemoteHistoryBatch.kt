package com.newoether.agora.remote

internal const val REMOTE_DISPLAY_LIMIT = 512

/** Count collapsed runs once. The wire and cache limits remain independent. */
internal fun needsRemoteHistory(packets: List<RemoteConversationPage>): Boolean {
    if (packets.size >= 8 || packets.sumOf { it.nodes.size } >= REMOTE_DISPLAY_LIMIT ||
        packets.last().nextCursor == null || packets.last().nodes.isEmpty()) return false
    var previous: RemoteMessageNode? = null
    var lines = 0
    var bytes = 0L
    for (packet in packets.asReversed()) for (node in packet.nodes) {
        bytes += node.textLength
        if (node.role != previous?.role || node.turnId != previous.turnId ||
            node.role == "user" && (node.nativeId ?: node.id) != (previous.nativeId ?: previous.id)) lines += 3
        if (node.activity == null && node.phase != "commentary") {
            // The initial user bubble is capped at 320dp, even for very long prompts.
            val textLines = node.textLength / 46
            lines += (if (node.role == "user") textLines.coerceAtMost(12) else textLines) + node.imageCount * 8
        }
        if (lines >= 52 || bytes >= 1024 * 1024) return false
        previous = node
    }
    return true
}

internal fun combinedHistory(packets: List<RemoteConversationPage>) = packets.first().copy(
    nodes = packets.asReversed().flatMap { it.nodes }.distinctBy { it.id },
    nextCursor = packets.last().nextCursor,
    inputReceipts = packets.flatMap { it.inputReceipts },
)

internal suspend fun loadHistoryBatch(cursor: String, batch: Boolean = true, fetch: suspend (String) -> RemoteConversationPage): RemoteConversationPage {
    val packets = mutableListOf<RemoteConversationPage>()
    var cost = 0L
    val visited = mutableSetOf<String>()
    var next: String? = cursor
    do {
        val key = next ?: break
        require(visited.add(key)) { "Filo history cursor did not advance" }
        val page = fetch(key)
        packets += page
        cost += page.displayBytes
        next = page.nextCursor
        require(next !in visited) { "Filo history cursor did not advance" }
    } while (batch && cost < 2L * 1024 * 1024 && needsRemoteHistory(packets))
    return combinedHistory(packets)
}

internal suspend fun FiloClient.managementClient(snapshot: RemoteState, id: String): FiloClient {
    if (snapshot.selectedAdapter.id != "codex-desktop") return this
    val catalog = snapshot.sessions.first { it.id == id }.access ?: throw FiloInputException()
    val fresh = conversation(id).access ?: throw FiloInputException()
    require(fresh.nativeScopeId == catalog.nativeScopeId && fresh.canonicalSessionRef == catalog.canonicalSessionRef)
    return scoped(RemoteAccessPath(snapshot.selectedAdapter.id, fresh.binding, fresh.nativeScopeId))
}

// A restored catalog row awaits a fresh grant. Keep its draft and clear stale status.
internal fun RemoteState.afterManagement(managed: RemoteSession, updated: RemoteSession?): RemoteState {
    val owner = draftOwner(managed)
    val restored = managed.status == "archived" && updated != null
    return copy(
        sessions = sessions.mapNotNull { session ->
            when {
                session.id != managed.id -> session
                restored -> updated
                else -> updated?.let { session.copy(title = it.title, updatedAt = it.updatedAt) }
            }
        },
        sessionStatuses = if (updated == null || restored) sessionStatuses - sessionKey(managed.id) else sessionStatuses,
        drafts = if (updated == null) drafts - owner else drafts,
        attempts = if (updated == null) attempts - owner else attempts,
        failure = null,
    )
}

internal suspend fun FiloClient.changeArchive(session: RemoteSession, restore: Boolean): RemoteSession? {
    if (restore) {
        unarchiveSession(session.id)
        return session.copy(status = null, access = null)
    }
    archiveSession(session.id)
    return null
}

/**
 * A branch edit can replace every ID, including the first user bubble. Once the
 * owner switches paths, a disjoint older branch is never a prefix of this one.
 * Renew row grants for the loaded window when its native graph revision changes.
 */
internal class RemoteHistoryWindow(
    val pages: List<RemoteConversationPage>,
    val replace: Boolean,
) {
    fun applyTo(previous: List<RemoteMessageNode>): List<RemoteMessageNode> {
        if (replace) {
            val rows = combinedHistory(pages).nodes
            val incoming = rows.mapTo(hashSetOf()) { it.id }
            return admitRemoteNodes(previous.filter { it.id in incoming }, rows)
        }
        return pages.asReversed().fold(previous) { nodes, chunk -> admitRemoteNodes(nodes, chunk.nodes) }
    }
}

internal suspend fun liveHistoryWindow(
    previous: List<RemoteMessageNode>,
    latest: RemoteConversationPage,
    branches: Boolean,
    fetch: suspend (String) -> RemoteConversationPage,
): RemoteHistoryWindow {
    val pages = mutableListOf(latest)
    if (previous.isEmpty()) return RemoteHistoryWindow(pages, true)
    val old = previous.associateBy { it.id }
    val replace = branches && (latest.nextCursor == null || latest.nodes.none { it.id in old } ||
        latest.nodes.any { it.actions != null && it.actions != old[it.id]?.actions })
    var count = latest.nodes.size
    val cursors = mutableSetOf<String>()
    while (if (replace) count < previous.size && pages.last().nodes.isNotEmpty() && pages.last().nodes.none { it.id == previous.first().id }
        else pages.last().nodes.none { it.id in old }) {
        val key = pages.last().nextCursor ?: break
        require(cursors.add(key)) { "Filo history cursor did not advance" }
        val older = fetch(key)
        pages += older
        count += older.nodes.size
    }
    return RemoteHistoryWindow(pages, replace)
}
