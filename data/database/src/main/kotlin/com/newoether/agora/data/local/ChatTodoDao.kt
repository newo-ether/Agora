package com.newoether.agora.data.local

import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Narrow selected-owner projection; never included in the drawer/startup query. */
interface ChatTodoDao {
    /** Only a newly admitted input in this exact live pass may receive a reconciliation. */
    @Query(
        """
        UPDATE messages SET planSnapshotJson = :snapshot
        WHERE id = :messageId AND conversationId = :conversationId AND runId = :runId
          AND participant = 'USER' AND planSnapshotJson IS NULL AND EXISTS (
              SELECT 1 FROM runs WHERE id = :runId AND conversationId = :conversationId
              AND status = 'ACTIVE' AND activeSlot = 1 AND currentPass = :pass
              AND stopRequestedAt IS NULL
          )
        """
    )
    suspend fun setInputPlanOnce(
        conversationId: String, runId: String, pass: Int, messageId: String, snapshot: String,
    ): Int

    @Query("SELECT todoJson FROM conversations WHERE id = :conversationId")
    fun observeConversationTodo(conversationId: String): Flow<String?>

    @Query("SELECT todoJson FROM conversations WHERE id = :conversationId")
    suspend fun getConversationTodo(conversationId: String): String?

    @Query(
        """
        UPDATE conversations
        SET todoJson = :todoJson, dataChangedAt = MAX(dataChangedAt + 1, :at)
        WHERE id = :conversationId AND EXISTS (
            SELECT 1 FROM runs WHERE id = :runId AND conversationId = :conversationId
                AND status = 'ACTIVE' AND activeSlot = 1 AND currentPass = :pass
                AND stopRequestedAt IS NULL
        )
        """
    )
    suspend fun updateConversationTodo(
        conversationId: String, todoJson: String?, runId: String, pass: Int, at: Long,
    ): Int

    @Query("SELECT todoJson, goalJson FROM conversations WHERE id = :conversationId")
    fun observeConversationPlan(conversationId: String): Flow<PlanColumns?>

    @Query("SELECT goalJson FROM conversations WHERE id = :conversationId")
    suspend fun getConversationGoal(conversationId: String): String?

    @Query(
        """
        UPDATE conversations
        SET goalJson = :goalJson, dataChangedAt = MAX(dataChangedAt + 1, :at)
        WHERE id = :conversationId AND EXISTS (
            SELECT 1 FROM runs WHERE id = :runId AND conversationId = :conversationId
                AND status = 'ACTIVE' AND activeSlot = 1 AND currentPass = :pass
                AND stopRequestedAt IS NULL
        )
        """
    )
    suspend fun updateConversationGoal(
        conversationId: String, goalJson: String?, runId: String, pass: Int, at: Long,
    ): Int
}

data class PlanColumns(val todoJson: String?, val goalJson: String?)
