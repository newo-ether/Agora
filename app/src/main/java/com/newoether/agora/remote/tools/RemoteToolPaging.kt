package com.newoether.agora.remote.tools

import com.newoether.agora.remote.RemoteConversationPage
import com.newoether.agora.remote.RemoteMessage
import com.newoether.agora.remote.visibleInTimeline
import kotlinx.serialization.json.JsonObject

internal data class FilteredBatch<T>(
    val rows: List<T>, val next: String?, val fence: String, val scanLimited: Boolean = false,
)
internal data class FilteredResult(val items: List<JsonObject>, val next: RemotePageRef?, val limited: Boolean)

private fun stalePage(): Nothing = throw RemoteToolFailure("stale_cursor", "refresh")

/** Keep only opaque identities in bookmarks. Resume at the first unread row,
 * even when a newly appended tail has pushed that row into an older page. */
internal suspend fun <T> RemotePageRef.collectFiltered(
    limit: Int, maxPages: Int, byteLimit: Int = Int.MAX_VALUE,
    load: suspend (String?) -> FilteredBatch<T>,
    identity: (T) -> String, project: (T) -> JsonObject,
): FilteredResult {
    var pos = this
    val items = mutableListOf<JsonObject>()
    val seen = mutableSetOf<String>()
    var remaining = byteLimit - 2
    repeat(maxPages) { index ->
        val batch = load(pos.nativeCursor)
        if (pos.fence != null && pos.fence != batch.fence) stalePage()
        pos = pos.copy(fence = batch.fence)
        val next = batch.next
        if (next != null && (next.isBlank() || next == pos.nativeCursor || remoteKey(next) in pos.recent)) stalePage()
        for (row in batch.rows) {
            val key = identity(row)
            if (!seen.add(key)) stalePage()
            if (pos.anchor != null && pos.anchor != key) continue
            if (items.size == limit) return FilteredResult(items, pos.copy(anchor = key), false)
            val item = project(row)
            if (byteLimit != Int.MAX_VALUE) {
                remaining -= item.toString().toByteArray().size + if (items.isEmpty()) 0 else 1
                if (remaining < 0) {
                    if (items.isEmpty()) stalePage()
                    return FilteredResult(items, pos.copy(anchor = key), false)
                }
            }
            items += item
            pos = pos.copy(anchor = null)
        }
        if (next == null) {
            if (pos.anchor != null || batch.scanLimited) stalePage()
            return FilteredResult(items, null, false)
        }
        val recent = pos.nativeCursor?.let { (pos.recent + remoteKey(it)).takeLast(32) } ?: pos.recent
        pos = pos.copy(nativeCursor = next, recent = recent)
        if (items.size == limit || batch.scanLimited || index + 1 == maxPages) {
            return FilteredResult(items, pos, batch.scanLimited || (items.size < limit && index + 1 == maxPages))
        }
    }
    error("Invalid scan budget")
}

internal fun RemoteConversationPage.visibleBodies(roles: Set<String>): List<RemoteMessage> {
    val visible = nodes.filter { it.visibleInTimeline() && it.activity == null && it.compaction == null }
        .mapTo(mutableSetOf()) { it.id }
    return messages.asReversed().filter {
        it.role in roles && it.activity == null && it.phase != "commentary" && it.compaction == null &&
            it.compactDetail == null && !it.error && it.errorCode.isNullOrEmpty() && it.textOffset == 0 &&
            it.text.isNotBlank() && (nodes.isEmpty() || it.id in visible)
    }
}
