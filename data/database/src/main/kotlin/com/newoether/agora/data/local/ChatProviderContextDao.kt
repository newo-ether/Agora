package com.newoether.agora.data.local

import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Read-only snapshot queries inherited by [ChatDao]. Get topology first, then fetch only
 * the selected payloads on the same reader connection. No mutation methods belong here.
 */
interface ChatProviderContextDao {
    @Query("SELECT * FROM conversations WHERE id = :conversationId AND $VISIBLE_CONVERSATION")
    suspend fun getConversation(conversationId: String): ChatEntity?

    @Query("SELECT * FROM messages WHERE id = :messageId")
    suspend fun getMessage(messageId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun getMessagesByIds(ids: List<String>): List<MessageEntity>

    @Query("SELECT selectedBranchesJson FROM conversations WHERE id = :conversationId")
    suspend fun getProviderContextState(
        conversationId: String,
    ): ConversationProviderContextState?

    @Query(
        """
        SELECT
            id,
            conversationId,
            parentId,
            status,
            participant,
            timestamp,
            tokenCount,
            modelName,
            runId,
            runSequence,
            consumedAtPass
        FROM messages
        WHERE conversationId = :conversationId
        ORDER BY timestamp ASC, id ASC
        """
    )
    suspend fun getMessageContextTopology(
        conversationId: String,
    ): List<MessageContextTopology>

    @Query(
        """
        SELECT
            id,
            conversationId,
            parentId,
            status,
            participant,
            timestamp,
            tokenCount,
            modelName,
            runId,
            runSequence,
            consumedAtPass
        FROM messages
        WHERE conversationId = :conversationId
        ORDER BY timestamp ASC, id ASC
        """
    )
    fun observeMessageContextTopology(
        conversationId: String,
    ): Flow<List<MessageContextTopology>>

    @Transaction
    suspend fun getProviderContextTopologySnapshot(
        conversationId: String,
    ): ProviderContextTopologySnapshot? {
        val state = getProviderContextState(conversationId) ?: return null
        return ProviderContextTopologySnapshot(
            selectedBranchesJson = state.selectedBranchesJson,
            messages = getMessageContextTopology(conversationId),
        )
    }
}
