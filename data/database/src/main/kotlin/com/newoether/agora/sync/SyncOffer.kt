package com.newoether.agora.sync

import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.data.local.SyncFact
import com.newoether.agora.data.local.SyncRowKey
import com.newoether.agora.data.local.SyncRunBytes
import com.newoether.agora.data.local.SyncRunHint
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sender-only projection. Missing Run bodies require a matching sent checkpoint. */
class SyncOffer internal constructor(
    val chat: SyncChat, val tokens: Map<String, String>, val omitted: Set<String>,
)

internal class RetryFull : RuntimeException()

internal class OfferBuilder private constructor(
    private val index: SyncProjectionIndex,
    private val cached: Map<String, SyncRunHint>,
    private val warm: Map<String, ProjectedRun>,
    private val confirmed: Set<String>,
) {
    val sizes = mutableMapOf<String, Long>()
    private val native = mutableMapOf<String, SyncRunBytes>()
    val skip = cached.keys
    private val omitted = mutableMapOf<String, SyncRunHint>()
    private val tokens = mutableMapOf<String, String>()
    private val created = mutableListOf<ProjectedRun>()
    private val headers = mutableMapOf<String, List<SyncRowKey>>()
    private val slots = mutableMapOf<String, List<MediaSlot>>()
    val omittedRuns get() = omitted.keys
    val bytes get() = omitted.values.sumOf { it.bodyBytes }

    // The prefix prevents an older client (which knows only dependency-free
    // tickets) from treating a media or Plan ticket as an ordinary sent ACK.
    private val SyncRunHint.stamp get() = token.removePrefix("local:")

    suspend fun discover(media: LocalMedia) {
        for (projection in warm.values) for (row in projection.rows) for (slot in row.files)
            media.index(slot.path, row.local, slot.expected)
    }

    fun recordFiles(id: String, body: TreeContent, media: LocalMedia) {
        val paths = body.paths()
        if (paths.isNotEmpty()) slots[id] = media.slots(id, paths)
    }

    // A hint is checked inside this transaction before and after reuse. Message
    // and identity triggers cover both the local edges and the portable mapping.
    suspend fun readMember(
        dao: SyncHistoryDao, root: String, id: String, runs: List<String>,
    ): Pair<List<SyncRowKey>, List<SyncFact>> {
        val retained = runs.mapNotNull { run -> cached[run]?.let { index.headers(it.token) } }
        val keys: List<SyncRowKey>
        val facts: List<SyncFact>
        if (retained.isEmpty()) {
            keys = dao.rowKeys(id)
            facts = dao.facts(root)
        } else {
            val hit = retained.mapTo(hashSetOf()) { it.keys.first().runId }
            keys = runs.filterNot { it in hit }.chunked(400).flatMap { dao.keysForRuns(id, it) }
            facts = dao.runFacts(root) + keys.chunked(400).flatMap { page ->
                dao.messageFacts(root, page.map { it.id })
            }
        }
        val byLocal = facts.filter { it.kind == MESSAGE }.associateBy { it.localId }
        for ((run, group) in keys.groupBy { it.runId }) {
            headers[run] = group
            val ticket = cached[run] ?: continue
            val mapped = group.map { byLocal[it.id] ?: throw RetryFull() }
            index.remember(ticket.token, RunHeaders(group, mapped))
        }
        return (keys + retained.flatMap { it.keys }) to (facts + retained.flatMap { it.facts })
    }

    suspend fun checkBudget(dao: SyncHistoryDao, id: String, runs: Set<String>) {
        val missing = runs.filterNot { run ->
            val budget = warm[run]?.native ?: cached[run]?.token?.let(index::budget)
            if (budget != null) native[run] = budget
            budget != null
        }
        for (page in missing.chunked(400)) {
            for (row in dao.runBytes(id, page)) {
                native[row.runId] = row
                cached[row.runId]?.let { index.budget(it.token, row) }
            }
        }
        val totals = runs.map { warm[it]?.native ?: native.getValue(it) }
        if (totals.sumOf { it.payload } > TREE_BYTES || totals.sumOf { it.extras } > TREE_BYTES ||
            totals.sumOf { it.segments } > TREE_BYTES) throw RoomSyncStore.UnsupportedHistory("limit")
    }

    suspend fun reuse(
        dao: SyncHistoryDao, root: String, ids: Map<String, String>, media: LocalMedia,
        snapshots: MutableMap<String, String>,
    ): List<SyncMessage> {
        val complete = mutableListOf<ProjectedRow>()
        val plans = mutableMapOf<String, ProjectedRow>()
        for ((local, wire) in ids) {
            val ticket = cached[local] ?: continue
            tokens[wire] = ticket.stamp
            val omit = ticket.stamp in confirmed
            if (omit) omitted[wire] = ticket
            for (row in warm[local]?.rows.orEmpty()) {
                if (row.header.runId != wire) throw RetryFull()
                if (row.plan != null) plans[row.local] = row
                for (slot in row.files) media.reference(row.local, slot.path)
                if (!omit) complete.add(row)
            }
        }
        for (page in plans.keys.chunked(400)) {
            val fresh = dao.frozenPlans(page)
            if (fresh.size != page.size) throw RetryFull()
            for ((id, value) in fresh) {
                val row = plans.getValue(id)
                if (value == null || value != row.plan) throw RetryFull()
                snapshots[row.header.id] = value
            }
        }
        return restoreDetails(dao, root, complete)
    }

    fun omitted(local: String) = cached[local]?.stamp?.let { it in confirmed } == true

    fun collect(
        chat: SyncChat, locals: Map<String, String>, messages: Map<String, String>, projected: Set<String>,
        facts: Set<SyncFact>,
    ) {
        val rows = chat.messages.groupBy { it.runId }
        val byLocal = facts.filter { it.kind == MESSAGE }.associateBy { it.localId }
        for (run in chat.runs) {
            val local = locals.getValue(run.id)
            if (local in skip) continue
            val group = rows.getValue(run.id)
            val ids = group.mapTo(hashSetOf()) { it.id }
            if (group.any { row ->
                    row.id in projected || row.checkedLinks().calls.any { it !in ids }
                }) continue
            val frozen = group.map { row ->
                val key = messages.getValue(row.id)
                ProjectedRow(key, row, chat.snapshots[row.id], slots[key].orEmpty())
            }
            val dependent = frozen.any { it.files.isNotEmpty() || it.plan != null }
            val token = if (dependent) "local:" + freshId() else freshId()
            val hint = SyncRunHint(local, chat.root, token, sizes.getValue(run.id))
            tokens[run.id] = hint.stamp
            val keys = headers.getValue(local)
            index.remember(token, RunHeaders(keys, keys.map { byLocal.getValue(it.id) }))
            created.add(ProjectedRun(hint, frozen, native.getValue(local)))
        }
    }

    suspend fun verify(db: ChatDatabase, root: String) {
        if (cached.isNotEmpty() && !db.syncHistoryDao().hints(root).toHashSet().containsAll(cached.values))
            throw RetryFull()
    }

    suspend fun finish(db: ChatDatabase, chat: SyncChat): SyncOffer {
        verify(db, chat.root)
        if (created.isNotEmpty()) {
            db.syncHistoryDao().saveHints(created.map { it.hint })
            created.forEach(index::remember)
        }
        val outgoing = if (omitted.isEmpty()) chat else chat.copy(messages = chat.messages.filterNot { it.runId in omitted })
        return SyncOffer(outgoing, tokens, omitted.keys)
    }

    companion object {
        suspend fun create(db: ChatDatabase, root: String, known: Set<String>, index: SyncProjectionIndex): OfferBuilder? =
            withContext(Dispatchers.IO) {
                val installed = db.openHelper.readableDatabase.query(
                    "SELECT count(*) FROM sqlite_master WHERE type='trigger' AND name GLOB 'sync_hint_*'"
                ).use { it.moveToFirst() && it.getInt(0) == 9 }
                if (!installed) return@withContext null
                val hints = db.syncHistoryDao().hints(root)
                val warm = hints.mapNotNull(index::get).associateBy { it.hint.runId }
                val usable = hints.filter { it.runId in warm || validId(it.token) && it.token in known }
                OfferBuilder(index, usable.associateBy { it.runId }, warm, known)
            }
    }
}
