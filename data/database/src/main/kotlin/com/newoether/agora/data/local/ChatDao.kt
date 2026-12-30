package com.newoether.agora.data.local

import androidx.room.*
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun decodeSelectionMap(raw: String?): MutableMap<String?, String> =
    decodeSelectionMapOrNull(raw) ?: mutableMapOf()

internal fun decodeSelectionMapOrNull(raw: String?): MutableMap<String?, String>? =
    raw?.let {
        runCatching {
            Json.decodeFromString<Map<String, String>>(it)
                .mapKeysTo(mutableMapOf()) { entry ->
                    if (entry.key == "null") null else entry.key
                }
        }.getOrNull()
    }

internal fun encodeSelectionMap(selections: Map<String?, String>): String =
    Json.encodeToString(selections.mapKeys { it.key ?: "null" })

/** Only the columns needed to paint navigation; no conversation-owned payloads. */
data class DrawerConversationRow(
    val id: String,
    val title: String,
    val hasUnreadGeneration: Boolean,
    val isPinned: Boolean,
)

@Dao
interface ChatDao :
    RunBranchSelectionDao,
    SyncEditDao,
    ChatProviderIdentityDao,
    ChatContextCompactDao,
    ChatSearchDao,
    ChatMediaReferencesDao,
    ChatTodoDao,
    ChatSubagentDao,
    ConversationSettingsTransferDao,
    ConversationDraftDao {
    // Navigation never reads branch payloads; selected-owner observation owns them.
    @Query("SELECT id, title, systemPromptId, modelId, taskId, origin, graduated, hasUnreadGeneration, isPinned, NULL AS selectedBranchesJson, parentConversationId, createdAt FROM conversations WHERE taskId IS NULL AND parentConversationId IS NULL AND $VISIBLE_CONVERSATION ORDER BY lastUpdated DESC")
    fun getAllConversations(): Flow<List<ChatConversation>>
    @Query("SELECT id, title, hasUnreadGeneration, isPinned FROM conversations WHERE taskId IS NULL AND parentConversationId IS NULL AND $VISIBLE_CONVERSATION ORDER BY isPinned DESC, lastUpdated DESC, id LIMIT :limit")
    fun observeDrawerConversations(limit: Int): Flow<List<DrawerConversationRow>>
    @Query("SELECT id, title, hasUnreadGeneration, isPinned FROM conversations WHERE taskId IS NULL AND parentConversationId IS NULL AND $VISIBLE_CONVERSATION AND id IN (:ids)")
    suspend fun getDrawerConversations(ids: List<String>): List<DrawerConversationRow>

    @Query("SELECT * FROM conversations WHERE taskId = :taskId ORDER BY lastUpdated DESC")
    fun getExecutionsForTask(taskId: String): Flow<List<ChatEntity>>

    @Query("SELECT * FROM conversations WHERE id = :conversationId AND $VISIBLE_CONVERSATION")
    fun observeConversation(conversationId: String): Flow<ChatEntity?>

    @Upsert
    suspend fun upsertConversationSettingsTransfer(entity: ConversationSettingsTransferEntity)

    /** Native graph import supersedes any older per-conversation transfer in its write transaction. */
    @Query("DELETE FROM conversation_settings_transfer WHERE conversationId = :conversationId")
    suspend fun deleteConversationSettingsTransfer(conversationId: String): Int

    @Upsert
    suspend fun upsertConversationSettingsImportTransfer(
        entity: ConversationSettingsImportTransferEntity,
    )

    @Query("SELECT * FROM messages WHERE id = :messageId")
    fun observeMessage(messageId: String): Flow<MessageEntity?>

    @Query(
        """
        UPDATE messages
        SET status = 'STOPPED'
        WHERE conversationId = :conversationId
          AND status IN ('SENDING', 'THINKING', 'TOOL_CALLING', 'TRANSCRIBING')
        """
    )
    suspend fun stopStuckMessagesForConversation(conversationId: String): Int

    @Query("UPDATE conversations SET modelId = :modelId, dataChangedAt = MAX(dataChangedAt + 1, :at) WHERE id = :conversationId")
    suspend fun updateConversationModel(conversationId: String, modelId: String?, at: Long): Int
    @Query("UPDATE conversations SET systemPromptId = :promptId, dataChangedAt = MAX(dataChangedAt + 1, :at) WHERE id = :conversationId")
    suspend fun updateConversationSystemPrompt(conversationId: String, promptId: String?, at: Long): Int

    /**
     * Marks exported conversation data as changed. The value always moves forward, so an
     * incremental backup never mistakes a same-millisecond write for an unchanged conversation.
     */
    @Query(
        "UPDATE conversations SET dataChangedAt = MAX(dataChangedAt + 1, :at) WHERE id = :conversationId"
    )
    suspend fun touchConversationData(conversationId: String, at: Long): Int

    @Transaction
    suspend fun recordInputPlan(
        conversationId: String, runId: String, pass: Int, messageId: String, snapshot: String, at: Long,
    ): Boolean {
        if (setInputPlanOnce(conversationId, runId, pass, messageId, snapshot) != 1) return false
        check(touchConversationData(conversationId, at) == 1)
        return true
    }

    // Loop rows are exported inside their conversation item, so every loop write that can change
    // an exported field also marks the conversation changed.
    @Transaction
    suspend fun upsertLoop(loop: LoopEntity) {
        upsertLoopRow(loop)
        touchConversationData(loop.conversationId, System.currentTimeMillis())
    }
    @Transaction
    suspend fun updateLoopTimerIfCurrent(
        expected: LoopEntity,
        active: Boolean,
        revision: Long,
        maxCycles: Int?,
        nextFireAt: Long?,
    ): Boolean {
        val changed = updateLoopTimerRowIfCurrent(
            conversationId = expected.conversationId,
            expectedRevision = expected.revision,
            expectedCycleCount = expected.cycleCount,
            expectedIntervalMs = expected.intervalMs,
            expectedMaxCycles = expected.maxCycles,
            expectedNextFireAt = expected.nextFireAt,
            active = active,
            revision = revision,
            maxCycles = maxCycles,
            nextFireAt = nextFireAt,
        ) == 1
        if (changed) touchConversationData(expected.conversationId, System.currentTimeMillis())
        return changed
    }

    @Transaction
    suspend fun deactivateLoopIfUnchanged(
        conversationId: String,
        expectedRevision: Long,
        expectedCycleCount: Int,
        expectedIntervalMs: Long,
        expectedNextFireAt: Long,
        normalizedMaxCycles: Int,
    ): Int {
        val changed = deactivateLoopRowIfUnchanged(
            conversationId = conversationId,
            expectedRevision = expectedRevision,
            expectedCycleCount = expectedCycleCount,
            expectedIntervalMs = expectedIntervalMs,
            expectedNextFireAt = expectedNextFireAt,
            normalizedMaxCycles = normalizedMaxCycles,
        )
        if (changed > 0) touchConversationData(conversationId, System.currentTimeMillis())
        return changed
    }
    @Transaction
    suspend fun deleteLoop(conversationId: String) {
        if (deleteLoopRow(conversationId) > 0) {
            touchConversationData(conversationId, System.currentTimeMillis())
        }
    }

    @Transaction
    suspend fun updateConversationTitle(conversationId: String, title: String, at: Long): Int {
        val changed = setManualTitle(conversationId, title, at)
        if (changed > 0) {
            ensureSharedState(conversationId)
            markManualTitle(conversationId, title)
        }
        return changed
    }

    @Query("UPDATE conversations SET title = :title, dataChangedAt = MAX(dataChangedAt+1,:at) WHERE id = :conversationId AND $VISIBLE_CONVERSATION")
    suspend fun setManualTitle(conversationId: String, title: String, at: Long): Int

    @Transaction
    suspend fun setConversationPinned(conversationId: String, pinned: Boolean, at: Long): Int {
        val changed = setPinRow(conversationId, pinned, at)
        if (changed > 0) {
            ensureSharedState(conversationId)
            markPinChanged(conversationId)
        }
        return changed
    }

    @Query(
        """
        UPDATE conversations
        SET isPinned = :pinned, dataChangedAt = MAX(dataChangedAt + 1, :at)
        WHERE id = :conversationId AND taskId IS NULL AND isPinned != :pinned AND $VISIBLE_CONVERSATION
        """
    )
    suspend fun setPinRow(conversationId: String, pinned: Boolean, at: Long): Int

    @Query(
        """
        UPDATE conversations
        SET hasUnreadGeneration = :unread
        WHERE id = :conversationId AND hasUnreadGeneration != :unread
        """
    )
    suspend fun setConversationUnreadGeneration(
        conversationId: String,
        unread: Boolean,
    ): Int

    @Query(
        """
        UPDATE conversations
        SET modelId = :newModelId, dataChangedAt = MAX(dataChangedAt + 1, :at)
        WHERE modelId = :oldModelId
        """
    )
    suspend fun replaceConversationModelReferences(
        oldModelId: String,
        newModelId: String?,
        at: Long,
    ): Int

    @Query("UPDATE new_chat_persist SET modelId = :newModelId WHERE id = 0 AND modelId = :oldModelId")
    suspend fun replaceNewChatModelReference(
        oldModelId: String,
        newModelId: String?,
    ): Int

    // A response can outlive its conversation. Verify the selected creation,
    // ownership and source messages in the write itself, without loading bodies.
    @Query(
        """
        UPDATE conversations
        SET title = :newTitle, dataChangedAt = MAX(dataChangedAt + 1, :at)
        WHERE id = :conversationId AND title = :expectedTitle AND $VISIBLE_CONVERSATION
          AND createdAt = :createdAt AND taskId IS :taskId AND parentConversationId IS :parentId
          AND (:promptId IS NOT NULL OR :replyId IS NOT NULL)
          AND (:promptId IS NULL OR EXISTS (
              SELECT 1 FROM messages
              WHERE id = :promptId AND conversationId = :conversationId AND participant = 'USER'
          ))
          AND (:replyId IS NULL OR EXISTS (
              SELECT 1 FROM messages
              WHERE id = :replyId AND conversationId = :conversationId
                AND participant = 'MODEL' AND status = 'SUCCESS'
          ))
        """
    )
    suspend fun updateConversationTitleIfUnchanged(
        conversationId: String,
        expectedTitle: String,
        newTitle: String,
        at: Long,
        createdAt: Long,
        taskId: String?,
        parentId: String?,
        promptId: String?,
        replyId: String?,
    ): Int

    // Runs
    @Upsert
    suspend fun upsertRun(run: RunEntity)

    @Query("SELECT * FROM runs WHERE conversationId = :conversationId ORDER BY startedAt, id")
    fun getRunsForConversation(conversationId: String): Flow<List<RunEntity>>

    @Query("SELECT * FROM runs WHERE conversationId = :conversationId ORDER BY startedAt, id")
    suspend fun getRunsForConversationSnapshot(conversationId: String): List<RunEntity>

    @Query(
        """
        UPDATE conversations
        SET selectedBranchesJson = :selectedBranchesJson,
            selectedRunBranchesJson = :selectedRunBranchesJson,
            modelId = CASE WHEN :modelId IS NULL THEN modelId ELSE :modelId END,
            dataChangedAt = :at,
            lastUpdated = CASE
                WHEN :touchConversationOnAdmission THEN :at
                ELSE lastUpdated
            END
        WHERE id = :conversationId
        """
    )
    suspend fun updateConversationForRunAdmission(
        conversationId: String,
        selectedBranchesJson: String,
        selectedRunBranchesJson: String,
        modelId: String?,
        at: Long,
        touchConversationOnAdmission: Boolean,
    ): Int

    /**
     * Atomically removes one structural message subtree and only those Runs that become wholly
     * empty. [rootRunIdsToDelete] must be CASCADE-safe roots planned from the same locked
     * snapshot; a partially retained Run continues to own its shared boundary USER.
     * Attachment files are intentionally deleted only after this transaction commits.
     */
    @Transaction
    suspend fun deleteMessageSubtree(
        conversationId: String,
        rootMessageId: String,
        staleMessageIds: List<String>,
        rootRunIdsToDelete: List<String>,
        selectedBranchesJson: String,
        selectedRunBranchesJson: String,
        at: Long,
    ): Boolean {
        val root = getMessage(rootMessageId) ?: return false
        require(root.conversationId == conversationId) {
            "Message $rootMessageId does not belong to conversation $conversationId"
        }
        require(rootMessageId in staleMessageIds)
        ensureSharedState(conversationId)
        staleMessageIds.chunked(500).forEach { markRemoved(conversationId, it) }
        if (staleMessageIds.isNotEmpty()) {
            deleteEmbeddingsByMessageIds(staleMessageIds)
        }
        check(
            updateSelectionsForRunDeletion(
                conversationId,
                selectedBranchesJson,
                selectedRunBranchesJson,
                at,
            ) == 1
        ) { "Conversation $conversationId disappeared during branch deletion" }
        for (runId in rootRunIdsToDelete) {
            val run = getRun(runId) ?: continue
            require(run.conversationId == conversationId) {
                "Run $runId does not belong to conversation $conversationId"
            }
            check(deleteRun(runId) == 1) { "Run $runId disappeared during deletion" }
        }
        deleteMessagesByIds(staleMessageIds)
        hideEmptyShare(conversationId)
        return true
    }

    @Transaction
    suspend fun createRunWithMessages(
        run: RunEntity,
        messages: List<MessageEntity>,
        messageSelectionUpdates: Map<String?, String>,
        conversationModelId: String?,
        at: Long,
        touchConversationOnAdmission: Boolean,
    ): RunGraphCommit {
        require(run.status == RunStatus.ACTIVE)
        require(run.activeSlot == 1)
        require(messages.isNotEmpty())
        require(conversationModelId == null || conversationModelId.isNotBlank())
        require(messages.all { it.runId == run.id })
        require(messages.map { it.runSequence } == messages.indices.map { it.toLong() })
        val conversation = checkNotNull(getConversation(run.conversationId)) {
            "Conversation ${run.conversationId} does not exist"
        }
        check(getLiveRun(run.conversationId) == null) {
            "Conversation ${run.conversationId} already has a live Run"
        }
        val insertedMessageIds = messages.mapTo(mutableSetOf()) { it.id }
        require(messageSelectionUpdates.values.all { it in insertedMessageIds }) {
            "A new Run may only select messages committed in the same transaction"
        }
        insertRun(run)
        messages.forEach { insertMessage(it) }

        val messageSelections = decodeSelectionMap(conversation.selectedBranchesJson).apply {
            putAll(messageSelectionUpdates)
        }
        val runSelections = decodeSelectionMap(conversation.selectedRunBranchesJson).apply {
            put(run.parentRunId, run.id)
        }
        check(
            updateConversationForRunAdmission(
                conversationId = run.conversationId,
                selectedBranchesJson = encodeSelectionMap(messageSelections),
                selectedRunBranchesJson = encodeSelectionMap(runSelections),
                modelId = conversationModelId,
                at = at,
                touchConversationOnAdmission = touchConversationOnAdmission,
            ) == 1
        ) { "Conversation ${run.conversationId} disappeared during Run creation" }
        return RunGraphCommit(messages, messageSelections, runSelections)
    }

    /**
     * First Send in a new chat is one durable acceptance boundary. A failed Run/message insert
     * must not leave an empty conversation row behind.
     */
    @Transaction
    suspend fun createConversationRunWithMessages(
        conversation: ChatEntity,
        run: RunEntity,
        messages: List<MessageEntity>,
        messageSelectionUpdates: Map<String?, String>,
        conversationModelId: String,
        conversationSettingsJson: String?,
        expectedNewChatPersist: NewChatPersistEntity?,
        at: Long,
    ): RunGraphCommit {
        require(conversation.id == run.conversationId)
        check(getConversation(conversation.id) == null) {
            "Conversation ${conversation.id} already exists"
        }
        require(conversationModelId.isNotBlank())
        expectedNewChatPersist?.let { expected ->
            deleteNewChatPersistIfMatches(
                modelId = expected.modelId,
                systemPromptId = expected.systemPromptId,
                conversationSettingsJson = expected.conversationSettingsJson,
                draftText = expected.draftText,
                draftAttachments = expected.draftAttachments,
            )
        }
        upsertConversation(
            conversation.copy(
                modelId = conversationModelId,
                lastUpdated = at,
            )
        )
        upsertConversationSettingsTransfer(
            ConversationSettingsTransferEntity(
                conversationId = conversation.id,
                settingsJson = conversationSettingsJson,
            )
        )
        return createRunWithMessages(
            run,
            messages,
            messageSelectionUpdates,
            conversationModelId,
            at,
            touchConversationOnAdmission = true,
        )
    }

    @Transaction
    suspend fun importRunGraph(runs: List<RunEntity>, messages: List<MessageEntity>) {
        require(runs.all { it.status.isTerminal }) {
            "Imported Runs must be terminal"
        }
        val incomingRunIds = runs.mapTo(mutableSetOf()) { it.id }
        require(messages.all { it.runId in incomingRunIds || getRun(it.runId) != null }) {
            "Every imported message must reference an imported or existing Run"
        }
        for (run in runs) {
            if (getRun(run.id) == null) insertRun(run)
        }
        messages.forEach { upsertMessage(it) }
    }
    @Transaction
    suspend fun replaceImportedConversationGraph(
        conversations: List<ChatEntity>,
        runs: List<RunEntity>,
        messages: List<MessageEntity>,
    ) {
        val conversationIds = conversations.mapTo(mutableSetOf(), ChatEntity::id)
        val runIds = runs.mapTo(mutableSetOf(), RunEntity::id)
        require(conversationIds.size == conversations.size) { "Imported conversation IDs must be unique" }
        require(runIds.size == runs.size) { "Imported Run IDs must be unique" }
        require(messages.mapTo(mutableSetOf(), MessageEntity::id).size == messages.size) {
            "Imported message IDs must be unique"
        }
        val runsById = runs.associateBy(RunEntity::id)
        val messagesById = messages.associateBy(MessageEntity::id)
        require(runs.all {
            it.status.isTerminal &&
                it.activeSlot == null &&
                it.conversationId in conversationIds
        }) {
            "Every imported Run must be terminal and belong to an imported conversation"
        }
        require(runs.all { run ->
            run.parentRunId == null ||
                runsById[run.parentRunId]?.conversationId == run.conversationId
        }) {
            "Every imported parent Run must belong to the same replacement conversation"
        }
        require(messages.all { message ->
            message.conversationId in conversationIds &&
                runsById[message.runId]?.conversationId == message.conversationId &&
                (message.parentId == null ||
                    messagesById[message.parentId]?.conversationId == message.conversationId)
        }) {
            "Every imported message and parent must belong to its replacement conversation"
        }
        deleteAllConversations()
        conversations.forEach { upsertConversation(it) }
        runs.forEach { insertRun(it) }
        messages.forEach { upsertMessage(it) }
    }

    /**
     * Creates a fork as one database commit. A cancelled or rejected import must never leave
     * an empty conversation behind.
     */
    @Transaction
    suspend fun createForkGraph(
        conversation: ChatEntity,
        runs: List<RunEntity>,
        messages: List<MessageEntity>,
        sourceToForkMessageIds: Map<String, String>,
    ) {
        require(getConversation(conversation.id) == null) {
            "Fork conversation ${conversation.id} already exists"
        }
        require(runs.isNotEmpty())
        require(messages.isNotEmpty())
        require(runs.all { it.conversationId == conversation.id })
        require(messages.all { it.conversationId == conversation.id })
        val runIds = runs.mapTo(mutableSetOf()) { it.id }
        val messageIds = messages.mapTo(mutableSetOf()) { it.id }
        require(runs.all { it.parentRunId == null || it.parentRunId in runIds }) {
            "Every forked Run must reference another forked Run"
        }
        require(messages.all { it.parentId == null || it.parentId in messageIds }) {
            "Every forked message must reference another forked message"
        }
        require(messages.all { it.runId in runIds }) {
            "Every forked message must reference a forked Run"
        }
        require(sourceToForkMessageIds.size == messages.size)
        require(sourceToForkMessageIds.values.toSet() == messageIds) {
            "Every forked message must have exactly one source message"
        }
        require(sourceToForkMessageIds.keys.intersect(messageIds).isEmpty()) {
            "Forked messages must not reuse source message identities"
        }
        upsertConversation(conversation)
        importRunGraph(runs, messages)
        // The fork is still atomic; bound vector materialization and SQLite bind parameters.
        for (sourceIds in sourceToForkMessageIds.keys.chunked(64)) {
            val clonedEmbeddings = ForkEmbeddingClonePolicy.cloneAll(
                sourceEmbeddings = getEmbeddingsByMessageIds(sourceIds),
                sourceToForkMessageIds = sourceToForkMessageIds,
            )
            if (clonedEmbeddings.isNotEmpty()) {
                val insertedIds = insertEmbeddings(clonedEmbeddings)
                check(insertedIds.size == clonedEmbeddings.size && insertedIds.all { it > 0L }) {
                    "Every forked embedding must be inserted as a new database row"
                }
            }
        }
    }

    /** A provider tool round is protocol-atomic: assistant tool_calls and every result commit
     * together, or none of them do. */
    @Transaction
    suspend fun appendToolRoundToRun(
        messages: List<MessageEntity>,
        expectedPass: Int,
    ): ToolRoundCommit {
        require(expectedPass >= 0)
        val runId = ToolRoundCommitPolicy.requireValidShape(messages)
        ToolRoundCommitPolicy.resolveExactReplay(
            proposed = messages,
            // Avoid SQLite's bound-parameter ceiling for a malformed/extreme provider batch.
            existing = messages.mapNotNull { message -> getMessage(message.id) },
        )?.let { existing ->
            return ToolRoundCommit(existing, inserted = false)
        }
        val run = getRun(runId) ?: error("Run $runId does not exist")
        check(ToolRoundCommitPolicy.canInsert(run, runId, expectedPass)) {
            "Cannot append tool round to non-current Run $runId Pass $expectedPass"
        }
        val firstSequence = nextRunSequence(runId)
        val assigned = messages.mapIndexed { index, message ->
            message.copy(runSequence = firstSequence + index)
        }
        assigned.forEach { insertMessage(it) }
        touchRun(runId, maxOf(run.lastCheckpointAt, assigned.maxOf { it.timestamp }))
        check(touchConversationData(run.conversationId, System.currentTimeMillis()) == 1)
        return ToolRoundCommit(assigned, inserted = true)
    }

    @Query(
        """
        UPDATE runs
        SET status = 'STOPPING', stopRequestedAt = :at, lastCheckpointAt = :at
        WHERE id = :runId AND status = 'ACTIVE' AND activeSlot = 1
        """
    )
    suspend fun markRunStopping(runId: String, at: Long): Int

    @Query(
        """
        UPDATE runs
        SET status = :status, activeSlot = NULL, lastCheckpointAt = :at, endedAt = :at,
            endReason = :reason
        WHERE id = :runId AND activeSlot = 1
        """
    )
    suspend fun terminalizeLiveRun(
        runId: String,
        status: RunStatus,
        reason: RunEndReason,
        at: Long,
    ): Int

    @Query(
        """
        UPDATE messages
        SET status = 'STOPPED'
        WHERE runId = :runId
          AND participant = 'MODEL'
          AND status IN ('SENDING', 'THINKING', 'TOOL_CALLING', 'TRANSCRIBING')
        """
    )
    suspend fun stopInFlightModelMessages(runId: String): Int

    /**
     * Normal/error provider completion is one durable boundary: the model row and its Run become
     * terminal together. The update counts are returned as a boolean for diagnostics, but a
     * missing row never leaves an otherwise-live Run stranded.
     */
    @Transaction
    suspend fun finishGeneration(
        checkpoint: MessageStreamCheckpoint,
        conversationId: String,
        runId: String,
        status: RunStatus,
        reason: RunEndReason,
        at: Long,
        markConversationUnread: Boolean,
    ): Boolean {
        require(status.isTerminal)
        val messageUpdated = updateMessageCheckpoint(checkpoint) == 1
        val runUpdated = terminalizeLiveRun(runId, status, reason, at) == 1
        val completed = messageUpdated && runUpdated
        if (completed) {
            check(touchConversationData(conversationId, at) == 1)
        }
        if (completed && markConversationUnread) {
            setConversationUnreadGeneration(conversationId, true)
        }
        return completed
    }

    /**
     * The only user-Stop terminal writer. Checkpoints and Run terminalization commit together, so
     * tree operations never observe a STOPPED message inside a still-live Run (or the inverse).
     */
    @Transaction
    suspend fun finishStoppedGeneration(
        checkpoints: List<MessageStreamCheckpoint>,
        conversationId: String,
        runId: String?,
        at: Long,
    ): Boolean {
        checkpoints.forEach { updateMessageCheckpoint(it) }
        if (runId != null) stopInFlightModelMessages(runId)
        val completed = runId == null || terminalizeLiveRun(
            runId,
            RunStatus.STOPPED,
            RunEndReason.USER_STOPPED,
            at,
        ) == 1
        if (completed) check(touchConversationData(conversationId, at) == 1)
        return completed
    }

    /**
     * Recovers only [conversationId]. The caller must own or have proven the absence of this
     * conversation's process execution lease, so a live Run here is necessarily process-orphaned.
     */
    @Transaction
    suspend fun recoverConversationRuntime(
        conversationId: String,
        at: Long,
    ): Int = executeRuntimeRecovery(conversationId, at)

    @Transaction
    suspend fun updateConversationMessageCheckpoint(
        conversationId: String,
        checkpoint: MessageStreamCheckpoint,
        at: Long,
    ): Boolean {
        val updated = updateMessageCheckpoint(checkpoint) == 1
        if (updated) check(touchConversationData(conversationId, at) == 1)
        return updated
    }

    @Query("UPDATE runs SET parentRunId = :newParentRunId WHERE id = :runId")
    suspend fun updateRunParent(runId: String, newParentRunId: String?): Int

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastMessageForConversation(conversationId: String): MessageEntity?

    /** Message invalidations for task execution summaries. Unlike getExecutionsForTask(),
     * this Flow observes the messages table, so terminal status/snippet changes are emitted.
     * Only the summary columns and a bounded text prefix are read: a full message row can
     * exceed the CursorWindow and crash the execution list. */
    @Query(
        "SELECT m.id, m.conversationId, m.participant, m.status, m.timestamp, " +
            "substr(m.text, 1, $EXECUTION_PREVIEW_MAX_CHARS) AS preview " +
            "FROM messages m INNER JOIN conversations c ON m.conversationId = c.id " +
            "WHERE c.taskId = :taskId AND m.participant IN ('MODEL', 'ERROR') ORDER BY m.timestamp ASC",
    )
    fun observeExecutionMessagesForTask(taskId: String): Flow<List<ExecutionMessageSummaryRow>>

    // Embeddings
    @Query("SELECT e.* FROM embeddings e WHERE e.messageId IN (:messageIds) AND $CURRENT_EMBEDDING")
    suspend fun getEmbeddingsByMessageIds(messageIds: List<String>): List<EmbeddingEntity>

    @Query("SELECT e.* FROM embeddings e WHERE e.messageId = :messageId AND $CURRENT_EMBEDDING LIMIT 1")
    suspend fun getEmbedding(messageId: String): EmbeddingEntity?

    @Query("SELECT e.* FROM embeddings e WHERE $CURRENT_EMBEDDING")
    suspend fun getAllEmbeddings(): List<EmbeddingEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND id IN (:ids)")
    fun observeMessagesByIds(conversationId: String, ids: List<String>): Flow<List<MessageEntity>>

    // Bulk export/import
    @Query("SELECT * FROM conversations WHERE $VISIBLE_CONVERSATION")
    suspend fun getAllConversationsList(): List<ChatEntity>

    @Query("SELECT COUNT(*) FROM conversations WHERE $VISIBLE_CONVERSATION")
    suspend fun visibleConversationCount(): Int

    /** An empty UI placeholder is not evidence that older user history survived. */
    @Query("SELECT EXISTS(SELECT 1 FROM messages LIMIT 1)")
    suspend fun hasBackupHistory(): Boolean

    @Query("SELECT id FROM conversations WHERE $VISIBLE_CONVERSATION")
    suspend fun visibleConversationIds(): List<String>

    /** Repairs derived Run-selection metadata without making the conversation look newly edited. */
    @Query(
        """
        UPDATE conversations
        SET selectedRunBranchesJson = :replacement
        WHERE id = :conversationId AND selectedRunBranchesJson = :expected
        """
    )
    suspend fun compareAndSetRunBranchSelections(
        conversationId: String,
        expected: String,
        replacement: String,
    ): Int

    @Query("SELECT id FROM conversations")
    suspend fun getAllConversationIds(): List<String>

    @Query("SELECT id FROM tasks")
    suspend fun getAllTaskIds(): List<String>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY id LIMIT :limit")
    suspend fun getConversationMessagesFirstPage(conversationId: String, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun getConversationMessagesNextPage(conversationId: String, afterId: String, limit: Int): List<MessageEntity>

    suspend fun getConversationMessagesPage(conversationId: String, afterId: String?, limit: Int): List<MessageEntity> =
        if (afterId == null) getConversationMessagesFirstPage(conversationId, limit)
        else getConversationMessagesNextPage(conversationId, afterId, limit)

    @Query("SELECT id FROM messages WHERE id IN (:ids)")
    suspend fun findExistingMessageIds(ids: List<String>): List<String>


    @Transaction
    suspend fun replaceConfiguredModelReferences(
        oldModelId: String,
        newModelId: String?,
    ) {
        replaceConversationModelReferences(oldModelId, newModelId, System.currentTimeMillis())
        replaceNewChatModelReference(oldModelId, newModelId)
        replaceTaskModelReferences(oldModelId, newModelId)
    }

}
