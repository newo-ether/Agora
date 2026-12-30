package com.newoether.agora.data.repository

import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.local.TaskEntity
import kotlinx.coroutines.flow.Flow

/**
 * Repository for the automation layer — saved [TaskEntity] templates and per-conversation
 * [LoopEntity] state. Kept separate from [ConversationRepository] so the conversation/message
 * concern stays focused; both wrap the single [ChatDao].
 */
class TaskRepository(
    private val chatDao: ChatDao
) {
    // ── Tasks ─────────────────────────────────────────────────

    fun getAllTasks(): Flow<List<TaskEntity>> = chatDao.getAllTasks()

    suspend fun getTask(id: String): TaskEntity? = chatDao.getTask(id)

    suspend fun getEnabledTasks(): List<TaskEntity> = chatDao.getEnabledTasks()

    suspend fun getAllTasksSnapshot(): List<TaskEntity> = chatDao.getAllTasksList()

    suspend fun upsertTask(task: TaskEntity) = chatDao.upsertTask(task)

    internal suspend fun updateTaskScheduleIfCurrent(
        expected: TaskEntity,
        enabled: Boolean,
        nextRunAt: Long,
        finishedAt: Long? = null,
    ): Boolean = chatDao.updateTaskScheduleIfCurrent(
        id = expected.id,
        createdAt = expected.createdAt,
        expectedEnabled = expected.enabled,
        cronExpr = expected.cronExpr,
        runAt = expected.runAt,
        expectedNextRunAt = expected.nextRunAt,
        enabled = enabled,
        nextRunAt = nextRunAt,
        finishedAt = finishedAt,
    ) == 1

    suspend fun updateTaskNextRunAtIfUnchanged(
        task: TaskEntity,
        replacementNextRunAt: Long,
    ): Boolean = chatDao.updateTaskNextRunAtIfUnchanged(
        id = task.id,
        expectedCronExpr = task.cronExpr,
        expectedNextRunAt = task.nextRunAt,
        replacementNextRunAt = replacementNextRunAt,
    ) > 0

    suspend fun deleteTask(id: String) = chatDao.deleteTask(id)

    suspend fun deleteAllTasks() = chatDao.deleteAllTasks()

    // ── Loops ─────────────────────────────────────────────────

    fun getLoop(conversationId: String): Flow<LoopEntity?> = chatDao.getLoop(conversationId)

    suspend fun getActiveLoops(): List<LoopEntity> = chatDao.getActiveLoops()

    suspend fun getAllLoopsSnapshot(): List<LoopEntity> = chatDao.getAllLoopsList()

    fun observeActiveLoops(): Flow<List<LoopEntity>> = chatDao.observeActiveLoops()

    suspend fun upsertLoop(loop: LoopEntity) = chatDao.upsertLoop(loop)

    internal suspend fun updateLoopTimerIfCurrent(
        expected: LoopEntity,
        active: Boolean,
        revision: Long,
        maxCycles: Int?,
        nextFireAt: Long?,
    ): Boolean = chatDao.updateLoopTimerIfCurrent(expected, active, revision, maxCycles, nextFireAt)

    suspend fun updateLoopNextFireAtIfUnchanged(
        loop: LoopEntity,
        replacementNextFireAt: Long,
    ): Boolean = chatDao.updateLoopNextFireAtIfUnchanged(
        conversationId = loop.conversationId,
        expectedRevision = loop.revision,
        expectedCycleCount = loop.cycleCount,
        expectedIntervalMs = loop.intervalMs,
        expectedNextFireAt = loop.nextFireAt,
        replacementNextFireAt = replacementNextFireAt,
    ) > 0

    suspend fun deactivateLoopIfUnchanged(
        loop: LoopEntity,
        normalizedMaxCycles: Int,
    ): Boolean = chatDao.deactivateLoopIfUnchanged(
        conversationId = loop.conversationId,
        expectedRevision = loop.revision,
        expectedCycleCount = loop.cycleCount,
        expectedIntervalMs = loop.intervalMs,
        expectedNextFireAt = loop.nextFireAt,
        normalizedMaxCycles = normalizedMaxCycles,
    ) > 0

    suspend fun deleteLoop(conversationId: String) = chatDao.deleteLoop(conversationId)

    suspend fun deleteAllLoops() = chatDao.deleteAllLoops()
}
