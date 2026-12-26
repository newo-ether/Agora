package com.newoether.agora.sync

import android.content.Context
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.sync.RoomSyncStore.UnsupportedHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class SyncPreflight(private val database: ChatDatabase, private val context: Context?) {
    private val sync = database.syncHistoryDao()
    private val dao = database.chatDao()

    suspend fun prepareLocal(
        id: String?, allowPendingMedia: Boolean = false, offer: OfferBuilder? = null,
    ): LocalMedia = withContext(Dispatchers.IO) {
        val media = LocalMedia(context, allowPendingMedia)
        if (id != null) {
            val root = if (allowPendingMedia) sync.local(id)?.root else null
            for (chat in database.family(id)) {
                if (chat.id != id && sync.messageCount(chat.id) == 0 && dao.getLiveRun(chat.id) == null) continue
                preflight(chat.id, true, checkSize = offer == null || offer.skip.isEmpty())
                if (chat.id == id) offer?.discover(media)
                val keys = if (offer == null || offer.skip.isEmpty()) sync.rowKeys(chat.id) else {
                    val changed = dao.getRunsForConversationSnapshot(chat.id).map { it.id }.filterNot { it in offer.skip }
                    changed.chunked(400).flatMap { sync.keysForRuns(chat.id, it) }
                }
                for (page in keys.chunked(16)) {
                    try {
                        val candidates = sync.mediaRows(chat.id, page.map { it.id }).mapNotNull { row ->
                            val body = TreeContent.read(row)
                            if (body.paths().isEmpty()) null else row.id to body
                        }
                        if (candidates.isEmpty()) continue
                        val previous = root?.let { sync.pageDetails(it, candidates.map { c -> c.first }) }
                            .orEmpty().associateBy { it.localId }
                        for ((key, body) in candidates) media.index(key, body, previous[key])
                    } catch (_: IllegalArgumentException) {
                        throw UnsupportedHistory("media")
                    }
                }
            }
        }
        media
    }

    suspend fun preflight(id: String, full: Boolean, checkSize: Boolean) {
        if (dao.getLiveRun(id) != null) throw UnsupportedHistory("busy")
        val budget = if (full) TREE_BYTES else MAX_BYTES
        fun withinLimits(ok: Boolean) { if (!ok) throw UnsupportedHistory("limit") }
        withinLimits(sync.runCount(id) in 1..(if (full) TREE_RUNS else MAX_RUNS))
        withinLimits(sync.messageCount(id) in 1..(if (full) TREE_MESSAGES else MAX_MESSAGES))
        if (!checkSize) return
        withinLimits(sync.payloadSize(id) <= budget)
        withinLimits(sync.extraBytes(id) <= TREE_BYTES)
        withinLimits(sync.segmentBytes(id) <= (if (full) TREE_BYTES else 1024 * 1024))
        if (!full && sync.unsupportedCount(id) != 0) throw UnsupportedHistory()
    }
}
