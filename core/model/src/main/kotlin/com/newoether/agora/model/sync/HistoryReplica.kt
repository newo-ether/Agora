package com.newoether.agora.model.sync

private fun requireDigest(value: String) {
    require(value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }) {
        "Expected a canonical 32-byte hex value"
    }
}

/** The payload commitment includes immutable message data, including run identity where applicable. */
data class HistoryNode(val id: String, val parentId: String?, val payloadHash: String) {
    init {
        requireDigest(id)
        parentId?.let(::requireDigest)
        requireDigest(payloadHash)
    }
}

data class HistoryProjection(
    val visible: List<HistoryNode>,
    val hidden: List<HistoryNode>,
    val pending: List<String>,
    val quarantined: List<String>,
)

/** Pure projection of already authorized facts for one conversation incarnation. */
class HistoryReplica(
    val root: String,
    messages: Collection<HistoryNode> = emptyList(),
    removedBranches: Collection<String> = emptyList(),
    val closed: Boolean = false,
) {
    private val facts = messages.toHashSet()
    private val removals = removedBranches.toHashSet()

    init {
        requireDigest(root)
        removals.forEach(::requireDigest)
    }

    fun merge(other: HistoryReplica): HistoryReplica {
        require(root == other.root) { "Cannot combine different conversation incarnations" }
        return HistoryReplica(root, facts + other.facts, removals + other.removals, closed || other.closed)
    }

    private enum class State { VISIBLE, HIDDEN, PENDING, QUARANTINED }

    fun project(): HistoryProjection {
        // Keep every definition across merges. Picking the first would make arrival order observable.
        val definitions = hashMapOf<String, HistoryNode>()
        val conflicts = hashSetOf<String>()
        for (fact in facts) {
            if (definitions.put(fact.id, fact) != null) conflicts.add(fact.id)
        }

        val states = hashMapOf<String, State>()
        val children = hashMapOf<String, MutableList<String>>()
        val ready = ArrayDeque<String>()
        fun classify(id: String, inherited: State) {
            states[id] = if (inherited == State.VISIBLE && (closed || id in removals)) {
                State.HIDDEN
            } else {
                inherited
            }
            ready.addLast(id)
        }

        for ((id, node) in definitions) {
            val parent = node.parentId
            when {
                id in conflicts -> classify(id, State.QUARANTINED)
                parent == null -> classify(id, State.VISIBLE)
                parent !in definitions -> classify(id, State.PENDING)
                else -> children.getOrPut(parent) { mutableListOf() }.add(id)
            }
        }

        // Every unambiguous node has at most one parent. Only cycles and their dependents
        // remain unreachable after walking the known roots and missing-parent boundaries.
        while (ready.isNotEmpty()) {
            val id = ready.removeFirst()
            for (child in children[id].orEmpty()) classify(child, states.getValue(id))
        }

        val visible = mutableListOf<HistoryNode>()
        val hidden = mutableListOf<HistoryNode>()
        val pending = mutableListOf<String>()
        val quarantined = mutableListOf<String>()
        for (id in definitions.keys.sorted()) {
            when (states[id]) {
                State.VISIBLE -> visible.add(definitions.getValue(id))
                State.HIDDEN -> hidden.add(definitions.getValue(id))
                State.PENDING -> pending.add(id)
                State.QUARANTINED, null -> quarantined.add(id)
            }
        }
        return HistoryProjection(visible, hidden, pending, quarantined)
    }
}
