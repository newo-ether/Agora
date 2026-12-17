package com.newoether.agora.sync

import com.newoether.agora.model.sync.HistoryNode
import com.newoether.agora.model.sync.HistoryReplica
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

internal const val MAX_RUNS = 256
internal const val MAX_MESSAGES = 512
internal const val MAX_BYTES = 384 * 1024
internal const val RUN = "run"
internal const val MESSAGE = "message"

private val random = SecureRandom()
private const val HEX = "0123456789abcdef"

private fun ByteArray.hex() = buildString(size * 2) {
    for (byte in this@hex) {
        append(HEX[(byte.toInt() and 255) ushr 4])
        append(HEX[byte.toInt() and 15])
    }
}

internal fun freshId() = ByteArray(32).also(random::nextBytes).hex()
internal fun validId(id: String) = id.length == 64 && id.all { it in HEX }

// Local integrity guard for the durable ID mapping. This digest is never transmitted.
private fun commitment(vararg parts: Any?): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (value in parts) {
        val data = value?.toString()?.encodeToByteArray(throwOnInvalidSequence = true)
        digest.update(ByteBuffer.allocate(4).putInt(data?.size ?: -1).array())
        if (data != null) digest.update(data)
    }
    return digest.digest().hex()
}

internal fun SyncRun.digest() = commitment(id, parentId, status, startedAt, endedAt)
internal fun SyncMessage.digest() = commitment(id, parentId, runId, sequence, role, status, timestamp, text, model)

private fun String.sizeInBytes(max: Int): Int {
    require(length <= max)
    return encodeToByteArray(throwOnInvalidSequence = true).size.also { require(it <= max) }
}

internal fun SyncChat.validate() {
    val timestampRange = 0L..253402300799999L
    require(validId(root) && runs.size in 1..MAX_RUNS && messages.size in 1..MAX_MESSAGES)
    var total = title.sizeInBytes(4096)
    val ids = runs.mapTo(hashSetOf()) { run ->
        require(validId(run.id) && run.id != root && run.status in 2..4)
        require(run.startedAt in timestampRange && run.endedAt in timestampRange)
        run.id
    }
    require(ids.size == runs.size)
    val positions = hashSetOf<Pair<String, Long>>()
    for (message in messages) {
        require(validId(message.id) && message.id != root && message.id !in ids)
        require(message.runId in ids && message.timestamp in timestampRange)
        require(message.role in 0..2 && message.status in 4..6)
        require(message.sequence >= 0 && positions.add(message.runId to message.sequence))
        total += message.text.sizeInBytes(MAX_BYTES) + (message.model?.sizeInBytes(4096) ?: 0)
        require(total <= MAX_BYTES)
    }
    require(positions.mapTo(hashSetOf()) { it.first } == ids)
    // Regeneration may create a Run with no user message. Its parent and the message parent
    // must be checked in their respective trees, without inventing a link between them.
    require(HistoryReplica(root, runs.map { HistoryNode(it.id, it.parentId, it.digest()) })
        .project().visible.size == runs.size)
    require(HistoryReplica(root, messages.map { HistoryNode(it.id, it.parentId, it.digest()) })
        .project().visible.size == messages.size)
}

internal fun <T> parentFirst(input: List<T>, id: (T) -> String, parent: (T) -> String?): List<T> {
    val children = input.sortedBy(id).groupBy(parent)
    val ordered = children[null].orEmpty().toMutableList()
    var position = 0
    while (position < ordered.size) ordered.addAll(children[id(ordered[position++])].orEmpty())
    require(ordered.size == input.size)
    return ordered
}
