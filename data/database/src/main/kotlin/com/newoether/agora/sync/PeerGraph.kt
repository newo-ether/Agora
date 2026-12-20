package com.newoether.agora.sync

import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.data.local.SyncLifecycle
import com.newoether.agora.data.local.decodeSelectionMap
import com.newoether.agora.data.local.encodeSelectionMap
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.sync.SyncMessage
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Transactions hold the original graph still until every new reference has been indexed. */
internal class PeerGraph(private val database: ChatDatabase) {
    private val dao = database.chatDao()
    private val sync = database.syncHistoryDao()

    suspend fun requireIdle(id: String) {
        check(dao.getLiveRun(id) == null && !sync.hasLiveLoop(id)) { "Conversation busy" }
    }

    suspend fun requireRemovable(chat: ChatEntity) {
        for (member in database.family(chat.id)) {
            requireIdle(member.id)
            val hasFiles = !member.draftAttachments.isNullOrBlank() && member.draftAttachments != "[]"
            check(member.draftText.isEmpty() && !hasFiles &&
                member.subagentResultId == member.subagentDeliveredResultId) {
                "This conversation still has a draft or an undelivered result."
            }
        }
    }

    suspend fun deleteFamily(id: String) {
        for (member in database.family(id).asReversed()) dao.deleteConversation(member.id)
    }

    // A local edit can race a peer's deletion before the next export reissues immutable IDs.
    // Only count matching revisions, never assume that reusing a Room row means it was seen.
    private suspend fun matching(root: String, id: String, saved: List<com.newoether.agora.data.local.SyncFact>? = null): Map<String, String> {
        val facts = saved ?: sync.facts(root)
        val messages = facts.filter { it.kind == MESSAGE }.associateBy { it.localId }
        val runs = facts.filter { it.kind == RUN }.associateBy { it.localId }
        val result = mutableMapOf<String, String>()
        for (page in sync.rowKeys(id).chunked(16)) for (row in sync.pageRows(id, page.map { it.id })) {
            val fact = messages[row.id] ?: continue
            val run = runs[row.runId] ?: continue
            val parent = row.parentId?.let { messages[it]?.wireId }
            if (row.parentId != null && parent == null) continue
            val revision = SyncMessage(
                fact.wireId, parent, run.wireId, row.runSequence, row.participant.ordinal,
                row.status.ordinal, row.timestamp, row.portableText(), row.modelName,
            )
            if (revision.digest() == fact.digest) result[row.id] = fact.wireId
        }
        return result
    }

    // An observed member/version is a deletion witness, never an executable record.
    // Truncation conservatively creates a recovery copy at the history cap.
    private suspend fun witnesses(root: String): List<String> = sync.members(root).mapNotNull { m ->
        val plan = SyncPlan.read(m.plan)
        if (m.member == root && plan == SyncPlan.empty) return@mapNotNull null
        fun versions(heads: List<SyncPlan.Head>) = heads.joinToString(",") { "${it.a}/${it.d}" }
        val stamp = "family-v4:${m.member}:${versions(plan.todo)}:${versions(plan.goal)}"
        java.security.MessageDigest.getInstance("SHA-256").digest(stamp.encodeToByteArray()).hexDigest()
    }

    suspend fun seen(root: String, id: String): List<String> {
        val facts = sync.facts(root)
        val rows = database.family(id).flatMap { matching(root, it.id, facts).values }
        return (rows + witnesses(root)).distinct().sorted().take(TREE_MESSAGES)
    }

    suspend fun preserveUnseen(pair: String, root: String, chat: ChatEntity, seen: Set<String>) {
        val family = database.family(chat.id)
        val facts = sync.facts(root)
        val members = sync.members(root).mapTo(hashSetOf()) { it.conversationId }
        if (witnesses(root).any { it !in seen } || family.drop(1).any { child ->
                val known = matching(root, child.id, facts).filterValues { it in seen }.keys
                child.id !in members || sync.rowKeys(child.id).any { it.id !in known }
            }) {
            sync.saveState(SyncLifecycle(freshId(), pair, clone(chat), "recovery", null))
            return
        }
        val known = matching(root, chat.id, facts).filterValues { it in seen }.keys
        val extra = sync.graphMessages(chat.id).filter { it.id !in known }
        recover(pair, chat, extra)
    }

    // Restore only the unseen messages, with fresh identities. A missing ancestor terminates
    // the new path rather than connecting it to an unrelated branch or reviving deleted text.
    private suspend fun recover(pair: String, chat: ChatEntity, extra: List<MessageEntity>) {
        if (extra.isEmpty()) return
        val id = clone(chat, extra, recovery = true)
        sync.saveState(SyncLifecycle(freshId(), pair, id, "recovery", null))
    }

    suspend fun prune(pair: String, root: String, chat: ChatEntity, removed: Set<String>) {
        if (removed.isEmpty()) return
        val specified = sync.facts(root).filter { it.kind == MESSAGE && it.wireId in removed }
            .mapTo(hashSetOf()) { it.localId }
        val messages = sync.graphMessages(chat.id)
        if (messages.none { it.id in specified }) return
        requireIdle(chat.id)
        val children = messages.groupBy { it.parentId }
        val stale = specified.toMutableSet()
        val queue = ArrayDeque(specified)
        while (queue.isNotEmpty()) {
            for (child in children[queue.removeFirst()].orEmpty()) if (stale.add(child.id)) queue.addLast(child.id)
        }
        val unchanged = matching(root, chat.id)
        recover(pair, chat, messages.filter { it.id in stale && unchanged[it.id] !in removed })
        val retained = messages.filterNot { it.id in stale }
        val runs = dao.getRunsForConversationSnapshot(chat.id)
        val neededRuns = retained.mapTo(hashSetOf()) { it.runId }
        val ordered = parentFirst(runs, RunEntity::id, RunEntity::parentRunId)
        for (run in ordered.asReversed()) if (run.id in neededRuns) run.parentRunId?.let { neededRuns.add(it) }
        stale.chunked(500).forEach {
            dao.deleteEmbeddingsByMessageIds(it)
            dao.deleteMessagesByIds(it)
        }
        for (run in ordered) {
            if (run.id !in neededRuns && (run.parentRunId == null || run.parentRunId in neededRuns)) {
                check(dao.deleteRun(run.id) == 1)
            }
        }
        val portable = sync.facts(root).associate { it.localId to it.wireId }
        val survivingRuns = runs.filter { it.id in neededRuns }
        check(dao.updateSelectionsForRunDeletion(
            chat.id,
            choose(chat.selectedBranchesJson, retained.associate { it.id to it.parentId }, portable),
            choose(chat.selectedRunBranchesJson, survivingRuns.associate { it.id to it.parentRunId }, portable),
            System.currentTimeMillis(),
        ) == 1)
    }

    private fun choose(raw: String?, rows: Map<String, String?>, portable: Map<String, String>): String {
        val selected = decodeSelectionMap(raw).filter { (parent, id) -> id in rows && rows[id] == parent }.toMutableMap()
        for (id in rows.keys.sortedBy { portable[it] ?: it }) selected.putIfAbsent(rows[id], id)
        return encodeSelectionMap(selected)
    }

    suspend fun clone(chat: ChatEntity): String {
        val copies = mutableMapOf<String, String>()
        for (member in database.family(chat.id)) {
            copies[member.id] = clone(member, sync.graphMessages(member.id),
                parent = member.parentConversationId?.let(copies::getValue))
        }
        return copies.getValue(chat.id)
    }

    private suspend fun clone(
        chat: ChatEntity,
        messages: List<MessageEntity>,
        recovery: Boolean = false,
        parent: String? = null,
    ): String {
        requireIdle(chat.id)
        require(parent != null || messages.isNotEmpty())
        val id = uuid()
        val runs = dao.getRunsForConversationSnapshot(chat.id)
        val ordered = parentFirst(runs, RunEntity::id, RunEntity::parentRunId)
        val owners = messages.mapTo(hashSetOf()) { it.runId }
        val runIds = ordered.filter { !recovery || it.id in owners }.associate { it.id to uuid() }
        val messageIds = messages.associate { it.id to (prefix(it.id) + uuid()) }
        fun remap(raw: String?, ids: Map<String, String>): String = encodeSelectionMap(
            decodeSelectionMap(raw).entries.mapNotNull { (parent, child) ->
                ids[child]?.let { next -> parent?.let(ids::get) to next }
            }.toMap(),
        )
        val now = System.currentTimeMillis()
        val replacement = ChatEntity(
            id = id,
            title = chat.title,
            lastUpdated = now,
            dataChangedAt = now,
            selectedBranchesJson = remap(chat.selectedBranchesJson, messageIds),
            selectedRunBranchesJson = remap(chat.selectedRunBranchesJson, runIds),
            isPinned = !recovery && chat.isPinned,
            todoJson = chat.todoJson, goalJson = chat.goalJson,
            origin = if (parent == null) "user" else "subagent", parentConversationId = parent,
        )
        val projected = messages.map { message ->
            val segments = message.toolCallJson?.takeIf { it.isNotBlank() }?.let { raw ->
                val original = Json.decodeFromString<List<MessageSegment>>(raw)
                Json.encodeToString(original.map { segment ->
                    segment.copy(toolRoundId = segment.toolRoundId?.let(messageIds::get))
                })
            }
            message.copy(
                id = messageIds.getValue(message.id),
                conversationId = id,
                parentId = message.parentId?.let(messageIds::get),
                runId = runIds.getValue(message.runId),
                toolCallJson = segments,
                sourceJson = null,
            )
        }
        val copiedRuns = ordered.filter { it.id in runIds }.map { run ->
            run.copy(id = runIds.getValue(run.id), conversationId = id, parentRunId = run.parentRunId?.let(runIds::get))
        }
        // Room's existing attachment triggers register independent ownership of every shared file.
        dao.createForkGraph(replacement, copiedRuns, projected, messageIds)
        return id
    }

    private fun uuid() = UUID.randomUUID().toString()

    private fun prefix(id: String) =
        listOf("tool_", "result_", "compact_", SYNC_INLINE_TOOL_PREFIX).firstOrNull { id.startsWith(it) }.orEmpty()
}
