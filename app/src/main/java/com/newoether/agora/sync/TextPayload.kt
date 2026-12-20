package com.newoether.agora.sync

import com.newoether.agora.model.sync.HistoryNode
import com.newoether.agora.model.sync.HistoryReplica
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun

internal fun SyncChat.payload(): ByteArray {
    require(runs.size in 1..(if (full) 4096 else 256) && messages.size in 1..(if (full) 8192 else 512))
    require(blobs.size <= 1024 && blobs.all { it.size in 0L..134217728L })
    require(blobs.sumOf { it.size } <= 536870912L && blobs.distinctBy { it.hash }.size == blobs.size)
    require(full || (blobs.isEmpty() && messages.all { it.detail == null }))
    require(title.toByteArray().size + messages.sumOf {
        it.text.toByteArray().size.toLong() + it.model.orEmpty().toByteArray().size + it.detail.orEmpty().toByteArray().size
    } <= (if (full) 12 * 1024 * 1024 else 384 * 1024))
    val runRows = runs.sortedBy { it.id }.map {
        listOf(it.id.binary(), it.parentId?.binary(), it.status, it.startedAt, it.endedAt)
    }
    val messageRows = messages.sortedBy { it.id }.map {
        listOf(
            it.id.binary(), it.parentId?.binary(), it.runId.binary(), it.sequence,
            it.role, it.status, it.timestamp, it.text.encodeToByteArray(throwOnInvalidSequence = true), it.model,
        ) + if (full) listOf(it.detail?.encodeToByteArray(throwOnInvalidSequence = true)) else emptyList()
    }
    if (full) {
        val manifest = blobs.sortedBy { it.hash }.map { listOf(it.hash.binary(), it.size) }
        return pack(listOf(2, root.binary(), title, runRows, messageRows, manifest), tree = true)
    }
    return pack(listOf(1, root.binary(), title, runRows, messageRows)).also { require(it.size <= 524288) }
}

internal fun parseChat(body: ByteArray, root: ByteArray, full: Boolean = false): SyncChat {
    require(body.size <= (if (full) TREE_LIMIT else 524288))
    val values = fields(unpack(body, full), if (full) 6 else 5)
    expect(values[0], if (full) 2 else 1)
    expect(values[1], root)
    val title = values[2] as String
    val runs = fields(values[3]).map(::parseRun)
    val messages = fields(values[4]).map { parseMessage(it, full) }
    val blobs = if (!full) emptyList() else fields(values[5]).map {
        val entry = fields(it, 2)
        SyncBlob(bytes(entry[0]).hex(), entry[1] as Long, "")
    }
    require(runs.distinctBy { it.id }.size == runs.size)
    val graph = HistoryReplica(root.hex(), messages.map {
        HistoryNode(it.id, it.parentId, hash(it.text.toByteArray()).hex())
    })
    require(graph.project().visible.size == messages.size)
    return SyncChat(root.hex(), title, runs, messages, full, blobs).also { require(it.payload().contentEquals(body)) }
}

internal fun parseRun(it: Any?): SyncRun {
    val r = fields(it, 5)
    val state = r[2] as Long
    require(state in 2L..4L)
    return SyncRun(bytes(r[0]).hex(), r[1]?.let { id -> bytes(id).hex() }, state.toInt(), r[3] as Long, r[4] as Long)
}

internal fun parseMessage(it: Any?, full: Boolean): SyncMessage {
    val m = fields(it, if (full) 10 else 9)
    require(m[4] as Long in 0L..2L && m[5] as Long in 4L..6L)
    return SyncMessage(
        bytes(m[0]).hex(), m[1]?.let { id -> bytes(id).hex() }, bytes(m[2]).hex(), m[3] as Long,
        (m[4] as Long).toInt(), (m[5] as Long).toInt(), m[6] as Long,
        bytes(m[7], -1).decodeToString(throwOnInvalidSequence = true), m[8] as String?,
        m.getOrNull(9)?.let { detail -> bytes(detail, -1).decodeToString(throwOnInvalidSequence = true) },
    )
}
