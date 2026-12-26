package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

internal const val MAX_RUNS = 256
internal const val MAX_MESSAGES = 512
internal const val MAX_BYTES = 384 * 1024
internal const val TREE_RUNS = 4096
internal const val TREE_MESSAGES = 8192
internal const val TREE_BYTES = 160 * 1024 * 1024
internal const val RUN = "run"
internal const val MESSAGE = "message"

private val random = SecureRandom()
private const val HEX = "0123456789abcdef"

internal fun ByteArray.hexDigest() = buildString(size * 2) {
    for (byte in this@hexDigest) {
        append(HEX[(byte.toInt() and 255) ushr 4])
        append(HEX[byte.toInt() and 15])
    }
}

internal fun freshId() = ByteArray(32).also(random::nextBytes).hexDigest()
internal fun validId(id: String) = id.length == 64 && id.all { it in HEX }

// Local integrity guard for the durable ID mapping. This digest is never transmitted.
internal fun commitment(vararg parts: Any?): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (value in parts) {
        val data = value?.toString()?.encodeToByteArray(throwOnInvalidSequence = true)
        digest.update(ByteBuffer.allocate(4).putInt(data?.size ?: -1).array())
        if (data != null) digest.update(data)
    }
    return digest.digest().hexDigest()
}

internal fun SyncRun.digest() = commitment(id, parentId, status, startedAt, endedAt)
internal fun SyncMessage.digest() = commitment(id, parentId, runId, sequence, role, status, timestamp, text, model)

private fun String.sizeInBytes(max: Int): Int {
    require(length <= max)
    var size = 0
    var index = 0
    while (index < length) {
        val c = this[index++]
        size += when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            c.isHighSurrogate() -> {
                require(index < length && this[index++].isLowSurrogate())
                4
            }
            c.isLowSurrogate() -> throw IllegalArgumentException("Invalid UTF-8 input")
            else -> 3
        }
        require(size <= max)
    }
    return size
}

internal fun SyncChat.validate(
    allowPendingMedia: Boolean = false, omittedBytes: Long = 0, bodySizes: MutableMap<String, Long>? = null,
) {
    val timestampRange = 0L..253402300799999L
    val maxBytes = if (full) TREE_BYTES else MAX_BYTES
    require(validId(root) && runs.size in 1..(if (full) TREE_RUNS else MAX_RUNS))
    require(messages.size in 1..(if (full) TREE_MESSAGES else MAX_MESSAGES))
    require(blobs.size <= 1024 && (full || blobs.isEmpty()))
    require(blobs.all {
        validId(it.hash) && (it.size in 0..FILE_LIMIT || allowPendingMedia && it.path.isEmpty() && it.size == -1L)
    })
    require(blobs.distinctBy { it.hash }.size == blobs.size && blobs.sumOf { it.size.coerceAtLeast(0) } <= TOTAL_LIMIT)
    var total = title.sizeInBytes(4096) + omittedBytes
    for (member in members) {
        total += member.title.sizeInBytes(4096) + member.plan.sizeInBytes(1_000_000)
        require(total <= maxBytes)
    }
    for (snapshot in snapshots.values) {
        total += snapshot.sizeInBytes(1_000_000)
        require(total <= maxBytes)
    }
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
        require(full || message.detail == null)
        val start = total
        total += message.text.sizeInBytes(maxBytes) + (message.model?.sizeInBytes(4096) ?: 0)
        total += message.detail?.sizeInBytes(1_500_000) ?: 0
        bodySizes?.let { it[message.runId] = (it[message.runId] ?: 0L) + total - start }
        require(total <= maxBytes)
    }
    require(positions.mapTo(hashSetOf()) { it.first } == ids)
    // Regeneration may create a Run with no user message. Its parent and the message parent
    // must be checked in their respective trees, without inventing a link between them.
    requireForest(runs.associate { it.id to it.parentId }, runs.size)
    requireForest(messages.associate { it.id to it.parentId }, messages.size)
}

// Each identity has one definition here. Validate reachability directly. The
// immutable payload commitment is computed at binding, not on each tree walk.
private fun requireForest(parents: Map<String, String?>, count: Int) {
    require(parents.size == count)
    val walks = HashMap<String, Int>(count)
    for ((walk, start) in parents.keys.withIndex()) {
        var cursor: String? = start
        while (cursor != null) {
            val prior = walks.putIfAbsent(cursor, walk)
            require(prior != walk && cursor in parents)
            if (prior != null) break
            cursor = parents[cursor]
        }
    }
}

internal fun <T> parentFirst(input: List<T>, id: (T) -> String, parent: (T) -> String?): List<T> {
    val children = input.sortedBy(id).groupBy(parent)
    val ordered = children[null].orEmpty().toMutableList()
    var position = 0
    while (position < ordered.size) ordered.addAll(children[id(ordered[position++])].orEmpty())
    require(ordered.size == input.size)
    return ordered
}
