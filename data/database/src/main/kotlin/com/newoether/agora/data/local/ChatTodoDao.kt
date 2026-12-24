package com.newoether.agora.data.local

import androidx.room.Query
import androidx.room.Transaction
import com.newoether.agora.sync.SyncPlan
import kotlinx.coroutines.flow.Flow

/** Narrow selected-owner projection; never included in the drawer/startup query. */
interface ChatTodoDao {
    @Query("""SELECT m.* FROM sync_members m JOIN sync_roots r ON r.root=m.root
              WHERE m.conversationId=:id AND r.conversationId IS NOT NULL""")
    suspend fun activePlanMember(id: String): SyncMembership?

    @Query("UPDATE sync_members SET plan=:plan WHERE root=:root AND member=:member")
    suspend fun savePlanMember(root: String, member: String, plan: String)

    suspend fun markPlanWrite(id: String, goal: Boolean) {
        val m = activePlanMember(id) ?: return
        val plan = SyncPlan.read(m.plan).observe(getConversationTodo(id), getConversationGoal(id), goal)
        savePlanMember(m.root, m.member, plan.encode())
    }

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
    suspend fun writeConversationTodo(
        conversationId: String, todoJson: String?, runId: String, pass: Int, at: Long,
    ): Int

    @Transaction
    suspend fun updateConversationTodo(
        conversationId: String, todoJson: String?, runId: String, pass: Int, at: Long,
    ): Int {
        val rows = writeConversationTodo(conversationId, todoJson, runId, pass, at)
        if (rows > 0) markPlanWrite(conversationId, false)
        return rows
    }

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
    suspend fun writeConversationGoal(
        conversationId: String, goalJson: String?, runId: String, pass: Int, at: Long,
    ): Int

    @Transaction
    suspend fun updateConversationGoal(
        conversationId: String, goalJson: String?, runId: String, pass: Int, at: Long,
    ): Int {
        val rows = writeConversationGoal(conversationId, goalJson, runId, pass, at)
        if (rows > 0) markPlanWrite(conversationId, true)
        return rows
    }
}

data class PlanColumns(val todoJson: String?, val goalJson: String?)
