package com.newoether.agora.sync

import android.content.Context
import android.os.SystemClock
import androidx.room.withTransaction
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.ShareStamp
import com.newoether.agora.data.local.SyncLifecycle
import com.newoether.agora.data.local.SyncRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal const val RETENTION_MS = 30 * DAY_MS
private const val CHECKPOINT_MS = 3_600_000L

data class PeerRecord(
    val root: String,
    val conversationId: String?,
    val title: String,
    val paused: Boolean = false,
    val removed: Boolean = false,
    val deleted: Long = 0,
    val recovery: Boolean = false,
    val other: String? = null,
    val purged: Boolean = false,
    val preview: String? = null,
    val clockHold: Boolean = false,
)

/** Local actions, authenticated state merges and retention use one Room transaction per decision. */
class PeerLifecycle(
    private val database: ChatDatabase,
    context: Context? = null,
    private val ticks: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val sync = database.syncHistoryDao()
    private val dao = database.chatDao()
    private val graph = PeerGraph(database)
    private val store = RoomSyncStore(database, context)

    suspend fun canSyncRoot(pair: String, root: String): Boolean {
        require(validId(pair) && validId(root))
        val state = sync.state(root)
        if (state != null && (state.pair != pair || state.mode !in setOf("active", "reopening", "empty"))) return false
        val grant = sync.binding(root) ?: return true
        return grant.pair == pair && grant.conversationId != null
    }

    suspend fun reopening(pair: String): List<String> = sync.roots(pair, "reopening")

    // Revalidate the exact confirmation snapshot. A chat arriving later stays in Trash.
    suspend fun emptyTrash(pair: String, items: List<PeerRecord>) = database.withTransaction {
        require(validId(pair) && items.isNotEmpty())
        for (item in items) {
            val row = checkNotNull(sync.state(item.root))
            val grant = checkNotNull(sync.binding(item.root))
            check(row.pair == pair && grant.pair == pair && row.mode == "trash")
            check(item.conversationId != null && grant.conversationId == item.conversationId)
            val state = PeerMetadata.decode(checkNotNull(row.wire))
            check(!item.recovery && !item.purged && !state.purged && state.deleted == item.deleted)
            close(row, state.copy(purged = true))
        }
    }

    suspend fun list(pair: String): List<PeerRecord> = database.withTransaction {
        require(validId(pair))
        expire(pair)
        val result = mutableListOf<PeerRecord>()
        for (grant in sync.active(pair)) {
            val id = checkNotNull(grant.conversationId)
            val row = observe(grant)
            val title = PeerMetadata.decode(checkNotNull(row.wire)).title!!
            result += PeerRecord(row.root, id, title.value, paused = row.mode == "paused", other = title.other)
        }
        for (root in sync.detachedRoots(pair)) {
            val row = checkNotNull(sync.state(root))
            if (row.mode == "empty") continue
            val id = row.conversationId
            val current = row.wire?.let(PeerMetadata::decode)
            val recovery = row.mode == "recovery"
            val chat = if (recovery || row.mode == "trash") id?.let { sync.labels(it) } else null
            if ((recovery || row.mode == "trash") && chat == null) continue
            result += PeerRecord(
                root, id.takeIf { chat != null }, chat?.title ?: current?.title?.value.orEmpty(),
                removed = row.mode == "removed", deleted = current?.deleted ?: 0L,
                recovery = recovery, purged = current?.purged == true,
                clockHold = row.mode == "trash" && clockHold(row, checkNotNull(current).deleted),
                preview = if (recovery && id != null) sync.preview(id).joinToString("\n").take(1000) else null,
            )
        }
        result
    }

    suspend fun export(pair: String): Map<String, String> = database.withTransaction {
        require(validId(pair))
        expire(pair)
        val result = linkedMapOf<String, String>()
        for (grant in sync.active(pair)) {
            val row = observe(grant)
            if (row.mode == "active") result[grant.root] = checkNotNull(row.wire)
        }
        for (mode in listOf("trash", "purged")) {
            for (root in sync.roots(pair, mode)) result[root] = checkNotNull(sync.state(root)?.wire)
        }
        for (root in sync.roots(pair, "empty")) {
            val grant = sync.binding(root)?.takeIf { it.conversationId != null } ?: continue
            result[root] = checkNotNull(observe(grant).wire)
        }
        result
    }

    // Observe field changes before merging incoming state, including writes made while offline.
    // Manual rename and pin markers are written inside the corresponding ChatDao transactions.
    private suspend fun observe(grant: SyncRoot): SyncLifecycle {
        val id = checkNotNull(grant.conversationId)
        val chat = checkNotNull(sync.labels(id))
        val row = sync.state(grant.root) ?: SyncLifecycle(grant.root, grant.pair, id, "active", null)
        check(row.pair == grant.pair && row.mode in setOf("active", "paused", "empty") && id == row.conversationId)
        val local = row.wire?.let(PeerMetadata::decode)
            ?: PeerMetadata.initial(grant.root, chat.title, chat.isPinned, false)
        var title = checkNotNull(local.title)
        var pin = checkNotNull(local.pin)
        if (row.manualTitle != null) {
            title = PeerTitle(title.d, title.a + 1, true, row.manualTitle)
        } else if (title.value != chat.title && !title.manual) {
            title = PeerTitle(title.d, title.a + 1, false, chat.title)
        }
        if (title.value != chat.title) sync.applyLabels(id, title.value, chat.isPinned, now())
        if (pin.value != chat.isPinned || row.pinChanged) pin = PeerPin(pin.d, pin.a + 1, chat.isPinned)
        val removed = sync.removed(grant.root)
        val state = local.copy(title = title, pin = pin, removed = (local.removed + removed).distinct().sorted())
        val next = row.copy(wire = state.encode(), manualTitle = null, pinChanged = false)
        if (row != next) sync.saveState(next)
        if (removed.isNotEmpty()) sync.clearRemoved(grant.root)
        return next
    }

    suspend fun apply(pair: String, root: String, json: String): Boolean {
        require(validId(pair) && validId(root))
        val incoming = PeerMetadata.decode(json)
        require(incoming.root == root)
        return database.withTransaction {
            val grant = sync.binding(root)
            val stored = sync.state(root)
            check(grant == null || grant.pair == pair)
            check(stored == null || stored.pair == pair)
            check(stored?.mode !in setOf("paused", "recovery"))
            val id = grant?.conversationId
            if (stored?.mode in setOf("trash", "purged")) {
                val old = PeerMetadata.decode(checkNotNull(stored?.wire))
                require(incoming.deleted <= now() + DAY_MS || incoming.deleted == old.deleted)
                if (incoming.deleted == 0L) return@withTransaction false
                val merged = old.merge(incoming)
                if (merged == old) return@withTransaction false
                close(checkNotNull(stored), merged)
                return@withTransaction true
            }
            require(incoming.deleted <= now() + DAY_MS)
            if (id == null) {
                check(incoming.deleted > 0) { "Waiting for conversation history." }
                // Never attach a remote delete to a retired local-only copy.
                if (grant == null) sync.bind(SyncRoot(root, pair, null, true))
                close(SyncLifecycle(root, pair, stored?.conversationId, "trash", null), incoming)
                return@withTransaction true
            }
            if (incoming.deleted > 0) {
                val chat = checkNotNull(sync.retained(id))
                graph.requireRemovable(chat)
                graph.preserveUnseen(pair, root, chat, incoming.seen.toSet())
                close(SyncLifecycle(root, pair, id, "trash", null), incoming)
                return@withTransaction true
            }
            val row = observe(grant)
            val current = PeerMetadata.decode(checkNotNull(row.wire))
            val merged = current.merge(incoming)
            if (merged == current) return@withTransaction false
            if (merged.removed != current.removed) {
                graph.prune(pair, root, checkNotNull(sync.retained(id)), merged.removed.toSet())
            }
            val title = checkNotNull(merged.title).value
            val pin = checkNotNull(merged.pin).value
            if (title != current.title?.value || pin != current.pin?.value) sync.applyLabels(id, title, pin, now())
            sync.saveState(row.copy(wire = merged.encode()))
            dao.hideEmptyShare(id)
            true
        }
    }

    // The service serializes this decision with explicit Stop and Forget.
    suspend fun setChatSync(pair: String, id: String, enabled: Boolean): String {
        val grant = sync.local(id)
        if (grant == null) {
            check(enabled)
            return store.share(pair, id)
        }
        check(grant.pair == pair)
        act(pair, grant.root, if (enabled) "resume" else "pause")
        return grant.root
    }

    suspend fun act(pair: String, root: String, action: String, confirmed: ShareStamp? = null): String? {
        require(validId(pair) && validId(root))
        val verified = if (action in setOf("copy", "restore")) {
            val grant = checkNotNull(sync.binding(root))
            check(grant.pair == pair)
            val stamp = checkNotNull(sync.stamp(root))
            withContext(Dispatchers.IO) { store.prepareLocal(stamp.conversationId) }
            stamp
        } else null
        return database.withTransaction {
            if (action != "purge") expire(pair)
            val grant = sync.binding(root)
            val row = sync.state(root) ?: observe(checkNotNull(grant))
            check(row.pair == pair && (grant == null || grant.pair == pair))
            if (verified != null) check(sync.stamp(root) == verified)
            when (action) {
                "reopen" -> {
                    check(row.mode == "removed" && sync.resetEviction(root) == 1)
                    sync.saveState(row.copy(mode = "reopening"))
                }
                "recover" -> {
                    check(row.mode == "recovery")
                    val id = checkNotNull(row.conversationId)
                    checkNotNull(sync.retained(id))
                    sync.clearState(root)
                    return@withTransaction id
                }
                "restore" -> {
                    check(row.mode == "trash" && grant?.conversationId != null)
                    val chat = checkNotNull(sync.retained(grant.conversationId))
                    val fresh = graph.clone(chat)
                    store.shareNew(pair, fresh)
                    return@withTransaction fresh
                }
                "purge" -> {
                    check(row.mode == "trash" && grant?.conversationId != null)
                    close(row, PeerMetadata.decode(checkNotNull(row.wire)).copy(purged = true))
                }
                else -> return@withTransaction activeAction(checkNotNull(grant), action, confirmed)
            }
            null
        }
    }

    private suspend fun activeAction(grant: SyncRoot, action: String, confirmed: ShareStamp?): String? {
        val id = checkNotNull(grant.conversationId)
        val row = observe(grant)
        check(row.mode == "active" || row.mode == "paused")
        val local = PeerMetadata.decode(checkNotNull(row.wire))
        val chat = checkNotNull(sync.retained(id))
        when (action) {
            "pause", "resume" -> {
                val mode = if (action == "pause") "paused" else "active"
                sync.saveState(row.copy(mode = mode))
                if (mode == "active") dao.hideEmptyShare(id)
            }
            "copy" -> return graph.clone(chat)
            "alternate", "keep" -> {
                val title = checkNotNull(local.title)
                val other = checkNotNull(title.other)
                val selected = if (action == "alternate") other else title.value
                check(dao.updateConversationTitle(id, selected, now()) == 1)
                observe(grant)
            }
            "trash" -> {
                graph.requireRemovable(chat)
                close(row, PeerMetadata(row.root, null, null, now(), false, graph.seen(row.root, id), emptyList()))
            }
            "remove" -> {
                check(row.mode == "active" && confirmed != null && confirmed == sync.stamp(row.root))
                graph.requireRemovable(chat)
                graph.deleteFamily(id)
                sync.clearFacts(row.root)
                sync.saveState(row.copy(mode = "removed"))
            }
            else -> error("Unknown sharing action.")
        }
        return null
    }

    // Only locally observed monotonic time can justify irreversible expiry. When
    // elapsedRealtime resets, only credit uptime since that boot, never a wall-clock gap.
    private fun age(row: SyncLifecycle, current: Long): Long {
        val previous = row.trashTicks ?: return 0
        val elapsed = row.trashElapsed ?: return 0
        val delta = if (current >= previous) current - previous else current
        return elapsed + minOf(RETENTION_MS - elapsed, delta)
    }

    private fun clockHold(row: SyncLifecycle, deleted: Long): Boolean {
        val wallAge = now() - deleted
        val age = age(row, ticks())
        return abs(wallAge - age) >= DAY_MS || (wallAge >= RETENTION_MS) != (age >= RETENTION_MS)
    }

    private suspend fun expire(pair: String) {
        for (root in sync.roots(pair, "trash")) {
            val row = checkNotNull(sync.state(root))
            val state = PeerMetadata.decode(checkNotNull(row.wire))
            val current = ticks()
            val age = age(row, current)
            val previous = row.trashTicks
            if (age >= RETENTION_MS && now() >= state.deleted + RETENTION_MS) {
                close(row, state.copy(purged = true))
            } else if (previous == null || row.trashElapsed != RETENTION_MS &&
                (current < previous || current - previous >= CHECKPOINT_MS || age == RETENTION_MS)
            ) {
                sync.saveState(row.copy(trashTicks = current, trashElapsed = age))
            }
        }
    }

    private suspend fun close(row: SyncLifecycle, tombstone: PeerMetadata) {
        require(tombstone.deleted > 0)
        val purge = tombstone.purged
        if (purge) {
            val id = sync.binding(row.root)?.conversationId
            if (id != null) {
                graph.requireRemovable(checkNotNull(sync.retained(id)))
                graph.deleteFamily(id)
            }
            sync.clearFacts(row.root)
        }
        sync.clearRemoved(row.root)
        val mode = if (purge) "purged" else "trash"
        sync.saveState(
            SyncLifecycle(
                row.root, row.pair, row.conversationId, mode, tombstone.encode(),
                trashTicks = if (purge) null else row.trashTicks ?: ticks(),
                trashElapsed = if (purge) null else row.trashElapsed ?: 0,
            ),
        )
    }
}
