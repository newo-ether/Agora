package com.newoether.agora.sync

import androidx.room.withTransaction
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.data.local.SyncFact
import com.newoether.agora.data.local.SyncRoot
import com.newoether.agora.data.local.encodeSelectionMap
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.util.UUID
import kotlinx.serialization.json.Json

/** Two-device text prototype. Only the authenticated service may submit history to this adapter. */
class RoomSyncStore(private val database: ChatDatabase) {
    private val dao = database.chatDao()
    private val sync = database.syncHistoryDao()

    suspend fun shared(pair: String): Map<String, String> {
        require(validId(pair))
        return sync.active(pair).associate { checkNotNull(it.conversationId) to it.root }
    }

    suspend fun share(pair: String, conversationId: String): String = database.withTransaction {
        require(validId(pair))
        val existing = sync.local(conversationId)
        val binding = existing ?: SyncRoot(freshId(), pair, conversationId)
        check(binding.pair == pair) { "This conversation already belongs to a different device pair." }
        if (existing == null) {
            requireCapacity(pair)
            checkNotNull(dao.getConversation(conversationId)) { "Conversation unavailable." }
            sync.bind(binding)
        }
        snapshot(binding)
        binding.root
    }

    suspend fun unshare(pair: String, conversationId: String) {
        require(validId(pair))
        sync.retire(pair, conversationId)
    }

    suspend fun forget(pair: String) {
        require(validId(pair))
        database.withTransaction { sync.retirePair(pair) }
    }

    /** Only after explicit Forget when the single pairing credential cannot be opened. */
    suspend fun forgetLostIdentity() = database.withTransaction { sync.retireOrphanedBindings() }

    private suspend fun requireCapacity(pair: String) {
        check(sync.activeCount(pair) < 128) { "A device pair can share up to 128 conversations." }
    }

    suspend fun export(pair: String): List<SyncChat> {
        require(validId(pair))
        return sync.active(pair).mapNotNull { exportRoot(pair, it.root) }
    }

    suspend fun exportRoot(pair: String, root: String): SyncChat? {
        require(validId(pair) && validId(root))
        return try {
            database.withTransaction {
                val binding = sync.binding(root)
                if (binding?.pair == pair && binding.conversationId != null) snapshot(binding) else null
            }
        } catch (_: UnsupportedHistory) {
            null
        }
    }

    private suspend fun snapshot(binding: SyncRoot): SyncChat {
        val id = checkNotNull(binding.conversationId)
        val conversation = dao.getConversation(id) ?: throw UnsupportedHistory()
        supported(conversation.origin == "user" && conversation.parentConversationId == null &&
            conversation.taskId == null)
        supported(sync.runCount(id) in 1..MAX_RUNS && sync.messageCount(id) in 1..MAX_MESSAGES)
        supported(sync.payloadSize(id) <= MAX_BYTES)
        supported(sync.unsupportedCount(id) == 0 && sync.segmentBytes(id) <= 1024 * 1024)
        val runs = dao.getRunsForConversationSnapshot(id)
        val messages = sync.messages(id)
        val facts = sync.facts(binding.root)
        val runIds = localToWire(facts, RUN, runs.map { it.id })
        val messageIds = localToWire(facts, MESSAGE, messages.map { it.id })
        val result = SyncChat(
            binding.root,
            conversation.title,
            runs.map { row ->
                supported(row.status.isTerminal && !row.legacyAmbiguous)
                SyncRun(
                    runIds.getValue(row.id), row.parentRunId?.let { runIds[it] ?: throw UnsupportedHistory() },
                    row.status.ordinal, row.startedAt, checkNotNull(row.endedAt),
                )
            }.sortedBy { it.id },
            messages.map { row ->
                supported(textOnly(row.toolCallJson))
                SyncMessage(
                    messageIds.getValue(row.id),
                    row.parentId?.let { messageIds[it] ?: throw UnsupportedHistory() },
                    runIds[row.runId] ?: throw UnsupportedHistory(), row.runSequence, row.participant.ordinal,
                    row.status.ordinal, row.timestamp, row.text, row.modelName,
                )
            }.sortedBy { it.id },
        )
        try {
            result.validate()
        } catch (_: IllegalArgumentException) {
            throw UnsupportedHistory()
        }
        val mapped = result.facts(runIds.invert(), messageIds.invert()).toSet()
        // Local deletes and in-place rewrites require edit semantics beyond the prototype.
        // Refuse to send or accept more history in that incarnation until explicitly re-shared.
        supported(mapped.containsAll(facts))
        sync.remember((mapped - facts.toSet()).toList())
        return result
    }

    private fun localToWire(facts: List<SyncFact>, kind: String, ids: List<String>): Map<String, String> {
        val known = facts.filter { it.kind == kind }.associate { it.localId to it.wireId }
        return ids.associateWith { known[it] ?: freshId() }
    }

    private fun Map<String, String>.invert() = entries.associate { it.value to it.key }

    private fun SyncChat.facts(runsByWire: Map<String, String>, messagesByWire: Map<String, String>) =
        runs.map { SyncFact(root, RUN, it.id, runsByWire.getValue(it.id), it.digest()) } +
            messages.map { SyncFact(root, MESSAGE, it.id, messagesByWire.getValue(it.id), it.digest()) }

    suspend fun apply(pair: String, chat: SyncChat): Boolean {
        require(validId(pair))
        val incoming = chat.copy(runs = chat.runs.toList(), messages = chat.messages.toList())
        incoming.validate()
        return database.withTransaction {
            val binding = sync.binding(incoming.root)
            require(binding == null || binding.pair == pair && binding.conversationId != null) {
                "Conversation no longer shared with this device."
            }
            val local = binding?.let { snapshot(it) }
            val existingRuns = local?.runs.orEmpty().associateBy { it.id }
            val existingMessages = local?.messages.orEmpty().associateBy { it.id }
            for (run in incoming.runs) require(existingRuns[run.id]?.equals(run) != false)
            for (message in incoming.messages) require(existingMessages[message.id]?.equals(message) != false)

            val newRuns = incoming.runs.filter { it.id !in existingRuns }
            val newMessages = incoming.messages.filter { it.id !in existingMessages }
            if (newRuns.isEmpty() && newMessages.isEmpty()) return@withTransaction false
            require(newMessages.none { it.runId in existingRuns }) { "A settled Run cannot grow." }
            if (local != null) {
                local.copy(runs = local.runs + newRuns, messages = local.messages + newMessages).validate()
            }
            val conversationId = binding?.conversationId ?: UUID.randomUUID().toString()
            val known = sync.facts(incoming.root)
            val runMap = wireToLocal(known, RUN, incoming.runs.map { it.id })
            val messageMap = wireToLocal(known, MESSAGE, incoming.messages.map { it.id })
            val runs = parentFirst(incoming.runs, SyncRun::id, SyncRun::parentId)
            val messages = parentFirst(incoming.messages, SyncMessage::id, SyncMessage::parentId)
            val now = System.currentTimeMillis()
            if (binding == null) {
                requireCapacity(pair)
                check(dao.getConversation(conversationId) == null)
                dao.upsertConversation(ChatEntity(
                    id = conversationId,
                    title = incoming.title,
                    lastUpdated = now,
                    dataChangedAt = now,
                    selectedBranchesJson = initialSelections(messages, messageMap, SyncMessage::id, SyncMessage::parentId),
                    selectedRunBranchesJson = initialSelections(runs, runMap, SyncRun::id, SyncRun::parentId),
                ))
                sync.bind(SyncRoot(incoming.root, pair, conversationId))
            } else {
                check(dao.touchConversationData(conversationId, now) == 1)
            }
            for (run in runs) {
                if (run.id in existingRuns) continue
                val status = RunStatus.entries[run.status]
                dao.insertRun(RunEntity(
                    id = runMap.getValue(run.id),
                    conversationId = conversationId,
                    parentRunId = run.parentId?.let(runMap::getValue),
                    status = status,
                    activeSlot = null,
                    startedAt = run.startedAt,
                    lastCheckpointAt = run.endedAt,
                    endedAt = run.endedAt,
                    endReason = when (status) {
                        RunStatus.COMPLETED -> RunEndReason.MODEL_COMPLETED
                        RunStatus.STOPPED -> RunEndReason.USER_STOPPED
                        RunStatus.FAILED -> RunEndReason.PROVIDER_ERROR
                        else -> error("Cannot import a live Run.")
                    },
                ))
            }
            for (message in messages) {
                if (message.id in existingMessages) continue
                dao.insertMessage(MessageEntity(
                    id = messageMap.getValue(message.id),
                    parentId = message.parentId?.let(messageMap::getValue),
                    conversationId = conversationId,
                    text = message.text,
                    status = MessageStatus.entries[message.status],
                    participant = Participant.entries[message.role],
                    timestamp = message.timestamp,
                    modelName = message.model,
                    runId = runMap.getValue(message.runId),
                    runSequence = message.sequence,
                    consumedAtPass = if (message.role == 0) 0 else null,
                ))
            }
            sync.remember(incoming.copy(runs = newRuns, messages = newMessages).facts(runMap, messageMap))
            true
        }
    }

    private fun wireToLocal(facts: List<SyncFact>, kind: String, ids: List<String>): Map<String, String> {
        val known = facts.filter { it.kind == kind }.associate { it.wireId to it.localId }
        return ids.associateWith { known[it] ?: UUID.randomUUID().toString() }
    }

    private fun <T> initialSelections(
        ordered: List<T>, ids: Map<String, String>, id: (T) -> String, parent: (T) -> String?,
    ): String {
        val selected = linkedMapOf<String?, String>()
        for (item in ordered) selected.putIfAbsent(parent(item)?.let(ids::getValue), ids.getValue(id(item)))
        return encodeSelectionMap(selected)
    }

    private class UnsupportedHistory : IllegalStateException(
        "Share a settled text conversation without tools or attachments. " +
            "Start a new share after deleting or changing previously shared messages.",
    )

    private fun supported(value: Boolean) {
        if (!value) throw UnsupportedHistory()
    }

    private fun textOnly(json: String?): Boolean {
        if (json.isNullOrBlank()) return true
        return try {
            Json.decodeFromString<List<MessageSegment>>(json).all {
                it.type in setOf("answer", "thought") && it.toolName == null && it.toolImages.isEmpty()
            }
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
