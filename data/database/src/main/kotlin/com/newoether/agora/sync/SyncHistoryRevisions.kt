package com.newoether.agora.sync

import com.newoether.agora.data.local.SyncFact
import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.model.sync.SyncChat

// Message parents and Run parents are independent. A regenerated answer may point to
// a message on a sibling Run. Both edges must participate in revision propagation.
private fun SyncChat.expand(excluded: MutableSet<String>, wholeGeneration: Boolean) {
    val children = mutableMapOf<String, MutableList<String>>()
    fun edge(parent: String?, id: String) {
        if (parent != null) children.getOrPut(parent) { mutableListOf() }.add(id)
    }
    runs.forEach { edge(it.parentId, it.id) }
    messages.forEach {
        edge(it.runId, it.id)
        edge(it.parentId, it.id)
        if (wholeGeneration) edge(it.id, it.runId)
    }
    val counts = messages.groupingBy { it.runId }.eachCount().toMutableMap()
    val owners = messages.associate { it.id to it.runId }
    val queue = ArrayDeque(excluded)
    while (queue.isNotEmpty()) {
        val id = queue.removeFirst()
        owners[id]?.let { owner ->
            val remaining = counts.getValue(owner) - 1
            counts[owner] = remaining
            if (remaining == 0 && excluded.add(owner)) queue.addLast(owner)
        }
        for (child in children[id].orEmpty()) if (excluded.add(child)) queue.addLast(child)
    }
}

// Edits are new immutable generations. Unaffected siblings keep their portable IDs.
// This is part of the same snapshot transaction as the replacement bindings.
internal suspend fun SyncHistoryDao.reissue(
    chat: SyncChat,
    facts: List<SyncFact>,
    changed: MutableSet<String>,
) {
    chat.expand(changed, wholeGeneration = true)
    facts.asSequence().filter { it.kind == MESSAGE && it.wireId in changed }
        .map { it.localId }.chunked(500).forEach { clearDetails(chat.root, it) }
    changed.chunked(500).forEach { detachFacts(chat.root, it) }
}

internal fun SyncChat.withoutRetiredHistory(
    local: SyncChat?,
    known: List<SyncFact>,
    removed: List<String> = emptyList(),
): SyncChat {
    if (local?.full != true && removed.isEmpty()) return this
    val visible = local?.runs.orEmpty().mapTo(hashSetOf()) { it.id }
    local?.messages.orEmpty().mapTo(visible) { it.id }
    val retired = known.filterNot { it.wireId in visible }.associateBy { it.wireId }
    if (retired.isEmpty() && removed.isEmpty()) return this
    // Explicit removal evidence survives eviction, including IDs never imported locally.
    val hidden = removed.toHashSet()
    for (run in runs) retired[run.id]?.let { fact ->
        require(fact.kind == RUN && fact.digest == run.digest())
        hidden.add(run.id)
    }
    for (message in messages) retired[message.id]?.let { fact ->
        val digest = message.digest()
        require(fact.kind == MESSAGE && (fact.digest == digest || fact.legacyDigest == digest))
        hidden.add(message.id)
    }
    if (hidden.isEmpty()) return this
    expand(hidden, wholeGeneration = false)
    return copy(
        runs = runs.filterNot { it.id in hidden },
        messages = messages.filterNot { it.id in hidden },
    )
}
