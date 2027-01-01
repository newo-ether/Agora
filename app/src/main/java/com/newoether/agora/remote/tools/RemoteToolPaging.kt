package com.newoether.agora.remote.tools

import com.newoether.agora.remote.RemoteConversationPage
import com.newoether.agora.remote.RemoteMessage
import com.newoether.agora.remote.visibleInTimeline
import java.time.Instant
import kotlinx.serialization.json.*

internal data class FilteredBatch<T>(
    val rows: List<T>, val next: String?, val fence: String, val scanLimited: Boolean = false,
)
internal data class FilteredResult(val items: List<JsonObject>, val next: RemotePageRef?, val limited: Boolean)

internal fun stalePage(): Nothing = throw RemoteToolFailure("stale_cursor", "refresh")

/** Keep only opaque identities in bookmarks. Resume at the first unread row,
 * even when a newly appended tail has pushed that row into an older page. */
internal suspend fun <T> RemotePageRef.collectFiltered(
    limit: Int, maxPages: Int, byteLimit: Int = Int.MAX_VALUE, sourceBudget: Boolean = false,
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
            return FilteredResult(items, pos, batch.scanLimited || (!sourceBudget && items.size < limit && index + 1 == maxPages))
        }
    }
    error("Invalid scan budget")
}

internal fun RemoteConversationPage.visibleBodies(roles: Set<String>, continuation: Boolean = false): List<RemoteMessage> {
    val visible = nodes.filter { it.visibleInTimeline() && it.activity == null && it.compaction == null }
        .mapTo(mutableSetOf()) { it.id }
    return messages.asReversed().filter {
        it.role in roles && it.activity == null && it.phase != "commentary" && it.compaction == null &&
            it.compactDetail == null && !it.error && it.errorCode.isNullOrEmpty() && it.textOffset == 0 &&
            (it.text.isNotBlank() || continuation && it.text.isNotEmpty()) && (nodes.isEmpty() || it.id in visible)
    }
}

internal data class RemoteTextRef(
    val conversation: String, val roles: String, val id: String, val fence: String,
    val cursor: String?, val revision: String?, val offset: Int,
)

internal data class RemoteBody(
    val message: RemoteMessage, val fence: String, val cursor: String?, val textToken: String?,
) {
    fun messageId(owner: String, conversation: String) = "msg_" + remoteKey(owner, conversation, message.id)
    fun anchor(conversation: String, roles: String) = remoteKey(conversation, roles, fence, revision())
    fun revision() = remoteKey(message.id, message.turnId, message.role, message.text)

    fun project(
        owner: String, conversation: String, roles: String, refs: RemoteToolHandles,
        offset: Int, nativeTime: Boolean, sends: List<RemoteOperation>,
    ): JsonObject = buildJsonObject {
        val text = message.text
        if (offset !in text.indices) stalePage()
        val end = text.offsetByCodePoints(offset, minOf(4000, text.codePointCount(offset, text.length)))
        put("message_id", messageId(owner, conversation))
        put("role", message.role)
        val attributed = message.role == "user" && !message.clientId.isNullOrBlank() && sends.singleOrNull {
            it.clientId == message.clientId && !it.turn.isNullOrBlank() && it.turn == message.turnId
        } != null
        put("origin", if (attributed) "remote_tool" else "unknown")
        put("text", text.substring(offset, end))
        put("truncated", end < text.length || message.textContinues)
        message.timestamp?.takeIf { nativeTime && it in 1..253402300799999L }?.let {
            put("created_at", Instant.ofEpochMilli(it).toString())
        }
        val next = when {
            textToken != null && message.textContinues && end == text.length ->
                RemoteTextRef(conversation, roles, message.id, fence, textToken, null, 0)
            end < text.length && !message.textContinues ->
                RemoteTextRef(conversation, roles, message.id, fence, cursor, revision(), end)
            else -> null
        }
        if (next != null) put("text_cursor", newRemoteRef("txt").also { refs.texts.put(it, next, 300) })
    }
}

internal fun RemoteMessage.excerpt(query: String): RemoteMessage? {
    val index = text.indexOf(query, ignoreCase = true)
    if (index < 0) return null
    val start = text.offsetByCodePoints(index, -minOf(70, text.codePointCount(0, index)))
    val end = text.offsetByCodePoints(start, minOf(240, text.codePointCount(start, text.length)))
    return copy(text = text.substring(start, end), textContinues = textContinues || start > 0 || end < text.length)
}
