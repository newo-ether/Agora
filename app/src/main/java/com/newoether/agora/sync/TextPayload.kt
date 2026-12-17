package com.newoether.agora.sync

import com.newoether.agora.model.sync.HistoryNode
import com.newoether.agora.model.sync.HistoryReplica
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun

internal fun SyncChat.payload(): ByteArray {
    require(runs.size in 1..256 && messages.size in 1..512)
    val runRows = runs.sortedBy { it.id }.map {
        listOf(it.id.binary(), it.parentId?.binary(), it.status, it.startedAt, it.endedAt)
    }
    val messageRows = messages.sortedBy { it.id }.map {
        listOf(
            it.id.binary(), it.parentId?.binary(), it.runId.binary(), it.sequence,
            it.role, it.status, it.timestamp, it.text.encodeToByteArray(throwOnInvalidSequence = true), it.model,
        )
    }
    return pack(listOf(1, root.binary(), title, runRows, messageRows)).also { require(it.size <= 524288) }
}

internal fun parseChat(body: ByteArray, root: ByteArray): SyncChat {
    require(body.size <= 524288)
    val values = fields(unpack(body), 5)
    expect(values[0], 1)
    expect(values[1], root)
    val title = values[2] as String
    val runs = fields(values[3]).map {
        val r = fields(it, 5)
        val state = r[2] as Long
        require(state in 2L..4L)
        SyncRun(bytes(r[0]).hex(), r[1]?.let { id -> bytes(id).hex() }, state.toInt(), r[3] as Long, r[4] as Long)
    }
    val messages = fields(values[4]).map {
        val m = fields(it, 9)
        require(m[4] as Long in 0L..2L && m[5] as Long in 4L..6L)
        SyncMessage(
            bytes(m[0]).hex(), m[1]?.let { id -> bytes(id).hex() }, bytes(m[2]).hex(), m[3] as Long,
            (m[4] as Long).toInt(), (m[5] as Long).toInt(), m[6] as Long,
            bytes(m[7], -1).decodeToString(throwOnInvalidSequence = true), m[8] as String?,
        )
    }
    require(title.toByteArray().size + messages.sumOf {
        it.text.toByteArray().size + it.model.orEmpty().toByteArray().size
    } <= 384 * 1024)
    require(runs.distinctBy { it.id }.size == runs.size)
    val graph = HistoryReplica(root.hex(), messages.map {
        HistoryNode(it.id, it.parentId, hash(it.text.toByteArray()).hex())
    })
    require(graph.project().visible.size == messages.size)
    return SyncChat(root.hex(), title, runs, messages).also { expect(it.payload(), body) }
}
