package com.newoether.agora.model

fun String.isProtocolMessageId(): Boolean =
    startsWith(ModelConstants.TOOL_MSG_PREFIX) || startsWith(ModelConstants.RESULT_MSG_PREFIX)

/**
 * Walk the selected graph without loading bodies. Each consumer supplies its established
 * sibling order. Protocol rows remain traversable when they are the only continuation.
 * A repeated ID invalidates the entire branch. The caller owns recovery and presentation.
 */
fun <T> selectedMessageBranch(
    messages: List<T>,
    selections: Map<String?, String>,
    order: Comparator<T>,
    idOf: (T) -> String,
    parentIdOf: (T) -> String?,
): List<T>? {
    val byParent = messages.groupBy(parentIdOf)
    val path = mutableListOf<T>()
    val visited = mutableSetOf<String>()
    var parent: String? = null
    while (true) {
        val children = byParent[parent] ?: return path
        val candidates = children.filterNot { idOf(it).isProtocolMessageId() }.ifEmpty { children }
        val selectedId = selections[parent]
        // Stable sorting preserves input order for equal timestamps, including the fallback.
        val ordered = candidates.sortedWith(order)
        val next = ordered.firstOrNull { idOf(it) == selectedId } ?: ordered.last()
        parent = idOf(next)
        if (!visited.add(parent)) return null
        path += next
    }
}
