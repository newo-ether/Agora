package com.newoether.agora.sync

import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.SyncRunHint
import com.newoether.agora.model.sync.SyncChat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sender-only projection. Missing Run bodies may only be used via a matching sent checkpoint.
 * Never apply or persist this chat as an incoming history. */
class SyncOffer internal constructor(
    val chat: SyncChat, val tokens: Map<String, String>, val omitted: Set<String>,
)

internal class RetryFull : RuntimeException()

internal class OfferBuilder private constructor(private val cached: Map<String, SyncRunHint>) {
    val sizes = mutableMapOf<String, Long>()
    val skip = cached.keys
    val omitted = mutableMapOf<String, SyncRunHint>()
    private val tokens = mutableMapOf<String, String>()
    private val created = mutableListOf<SyncRunHint>()
    val bytes get() = omitted.values.sumOf { it.bodyBytes }

    fun mapRuns(ids: Map<String, String>) {
        for ((local, wire) in ids) cached[local]?.let {
            omitted[wire] = it
            tokens[wire] = it.token
        }
    }

    // External dependencies must be re-checked on every offer, even with unchanged rows.
    fun collect(chat: SyncChat, locals: Map<String, String>, projected: Set<String>) {
        val rows = chat.messages.groupBy { it.runId }
        for (run in chat.runs) {
            if (run.id in omitted) continue
            val group = rows.getValue(run.id)
            val ids = group.mapTo(hashSetOf()) { it.id }
            if (group.any { row ->
                    row.id in chat.snapshots || row.id in projected || TreeContent.parse(row, true).let { body ->
                        body.paths().isNotEmpty() || body.segments.any { it.toolRoundId != null && it.toolRoundId !in ids }
                    }
                }) continue
            val hint = SyncRunHint(locals.getValue(run.id), chat.root, freshId(), sizes.getValue(run.id))
            tokens[run.id] = hint.token
            created.add(hint)
        }
    }

    suspend fun verify(db: ChatDatabase, root: String) {
        if (cached.isNotEmpty() && !db.syncHistoryDao().hints(root).toHashSet().containsAll(cached.values)) {
            throw RetryFull()
        }
    }

    suspend fun finish(db: ChatDatabase, chat: SyncChat): SyncOffer {
        val dao = db.syncHistoryDao()
        // A reissue invalidates the entire attempt, including provisionally inserted facts.
        verify(db, chat.root)
        if (created.isNotEmpty()) dao.saveHints(created)
        val outgoing = chat.copy(messages = chat.messages.filterNot { it.runId in omitted })
        return SyncOffer(outgoing, tokens, omitted.keys)
    }

    companion object {
        suspend fun create(db: ChatDatabase, root: String, known: Set<String>): OfferBuilder? =
            withContext(Dispatchers.IO) {
                // Some embedded/in-memory builders omit the production Room callbacks.
                val installed = db.openHelper.readableDatabase.query(
                    "SELECT count(*) FROM sqlite_master WHERE type='trigger' AND name GLOB 'sync_hint_*'"
                ).use { it.moveToFirst() && it.getInt(0) == 9 }
                if (!installed) null else OfferBuilder(db.syncHistoryDao().hints(root)
                    .filter { it.token in known }.associateBy { it.runId })
            }
    }
}
