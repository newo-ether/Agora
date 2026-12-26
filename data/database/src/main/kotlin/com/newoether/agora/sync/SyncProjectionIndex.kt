package com.newoether.agora.sync

import com.newoether.agora.data.local.SyncFact
import com.newoether.agora.data.local.SyncRowKey
import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.data.local.SyncRunBytes
import com.newoether.agora.data.local.SyncRunHint
import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncMessage
import java.lang.ref.WeakReference

internal data class RunHeaders(val keys: List<SyncRowKey>, val facts: List<SyncFact>)

internal data class MediaSlot(val path: String, val expected: SyncBlob)

internal class ProjectedRow(
    val local: String,
    row: SyncMessage,
    val plan: String?,
    val files: List<MediaSlot>,
) {
    val header = row.copy(detail = null)
    private val links = row.checkedLinks()
    val detailed = row.detail != null
    private var last = WeakReference(row)
    fun current(): SyncMessage? = if (detailed) last.get() else header
    fun restore(wire: String): SyncMessage = header.copy(detail = wire).also {
        rememberLinks(it, links)
        last = WeakReference(it)
    }
}

internal class ProjectedRun(val hint: SyncRunHint, val rows: List<ProjectedRow>, val native: SyncRunBytes) {
    val weight = rows.sumOf {
        1024L + 2L * (it.local.length + it.header.text.length + it.header.model.orEmpty().length +
            it.plan.orEmpty().length) + it.files.sumOf { slot -> 256L + slot.path.length * 2L }
    }
}

// Bound retained headers, text and file slots per service. Large wire details live in
// Room. Tickets are invalidated by the same transaction that changes their inputs.
internal class SyncProjectionIndex {
    private val entries = LinkedHashMap<String, ProjectedRun>(16, 0.75f, true)
    private val headers = LinkedHashMap<String, RunHeaders>(16, 0.75f, true)
    private var rowCount = 0
    private var bytes = 0L

    @Synchronized
    fun headers(token: String) = headers[token]

    @Synchronized
    fun remember(token: String, value: RunHeaders) {
        rowCount -= headers.put(token, value)?.keys?.size ?: 0
        rowCount += value.keys.size
        while (rowCount > 8192) rowCount -= headers.remove(headers.keys.first())!!.keys.size
    }

    private val native = LinkedHashMap<String, SyncRunBytes>()

    @Synchronized
    fun budget(token: String): SyncRunBytes? = native[token]

    @Synchronized
    fun budget(token: String, row: SyncRunBytes) {
        native[token] = row
        if (native.size > 8192) native.remove(native.keys.first())
    }

    @Synchronized
    fun get(hint: SyncRunHint) = entries[hint.token]?.takeIf { it.hint == hint }

    @Synchronized
    fun remember(value: ProjectedRun) {
        if (value.weight > LIMIT) return
        bytes -= entries.put(value.hint.token, value)?.weight ?: 0L
        bytes += value.weight
        while (bytes > LIMIT) bytes -= entries.remove(entries.keys.first())!!.weight
    }

    private companion object { const val LIMIT = 24L * 1024 * 1024 }
}

internal suspend fun restoreDetails(
    dao: SyncHistoryDao, root: String, rows: List<ProjectedRow>,
): List<SyncMessage> {
    val result = ArrayList<SyncMessage>(rows.size)
    val missing = mutableListOf<ProjectedRow>()
    for (row in rows) {
        val current = row.current()
        if (current != null) result.add(current) else missing.add(row)
    }
    for (page in missing.chunked(16)) {
        val wire = dao.pageDetails(root, page.map { it.local }).associateBy { it.localId }
        for (row in page) result.add(row.restore(wire[row.local]?.wire ?: throw RetryFull()))
    }
    return result
}
