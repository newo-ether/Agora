package com.newoether.agora.sync

import java.util.TreeSet

/** One worker, one device pair. Losing the cursor only repeats authenticated inventories. */
internal class PeerInventory {
    private var after: String? = null
    val receipts = mutableMapOf<String, String>()

    // Circular keyset order, bounded to a page. Advance before each attempt, even
    // when that root is unavailable or the next write fails halfway through.
    fun page(pending: Collection<String>): Sequence<String> = sequence {
        val pivot = after
        val page = TreeSet(compareBy<String> { pivot != null && it <= pivot }.thenBy { it })
        for (key in pending) {
            page.add(key)
            if (page.size > PAGE_SIZE) page.pollLast()
        }
        for (key in page) {
            after = key
            yield(key)
        }
    }

    companion object {
        const val PAGE_SIZE = 128

        fun accept(seen: MutableSet<String>, key: String) {
            require(seen.size < PAGE_SIZE && seen.add(key))
        }
    }
}
