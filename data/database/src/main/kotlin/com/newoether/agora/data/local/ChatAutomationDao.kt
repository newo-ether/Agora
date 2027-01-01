package com.newoether.agora.data.local

import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// SQLite stores an unbounded prompt, but Android requires each result row to fit one CursorWindow.
// Keep ordinary reads in a single query and distinguish an omitted large value from a real NULL.
private const val PROMPT_BYTES = 262144
private const val LOOP_ROWS = """
    SELECT conversationId, intervalMs, nextFireAt, cycleCount, maxCycles, active, revision,
           ifnull(length(CAST(prompt AS BLOB)), 0) AS promptBytes,
           CASE WHEN length(CAST(prompt AS BLOB)) <= $PROMPT_BYTES THEN prompt END AS prompt
    FROM loops
"""

data class LoopReadRow(@Embedded val loop: LoopEntity, val promptBytes: Int)

private suspend fun ChatAutomationDao.resolveLoops(
    rows: List<LoopReadRow>,
    activeOnly: Boolean,
): List<LoopEntity> = if (rows.any { it.promptBytes > PROMPT_BYTES }) {
    readLargeLoops(null, activeOnly)
} else rows.map { it.loop }

private suspend fun ChatAutomationDao.hydrateLoop(row: LoopReadRow): LoopEntity {
    val (loop, size) = row
    if (size <= PROMPT_BYTES) return loop
    val bytes = ByteArray(size)
    for (offset in bytes.indices step PROMPT_BYTES) {
        val chunk = loopPromptChunk(loop.conversationId, offset + 1)
        check(chunk.size == minOf(PROMPT_BYTES, size - offset))
        chunk.copyInto(bytes, offset)
    }
    // A multibyte sequence can cross a slice boundary.
    return loop.copy(prompt = bytes.decodeToString())
}

/**
 * Task and Loop persistence declarations inherited by [ChatDao].
 *
 * This interface owns no mutable state and is not a second Room DAO; [ChatDao] remains the sole
 * annotated database access surface.
 */
interface ChatAutomationDao {
    // ── Tasks ─────────────────────────────────────────────────
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun getAllTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun getTask(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE enabled = 1")
    suspend fun getEnabledTasks(): List<TaskEntity>

    @Upsert
    suspend fun upsertTask(task: TaskEntity)

    @Query("UPDATE tasks SET modelId = :newModelId WHERE modelId = :oldModelId")
    suspend fun replaceTaskModelReferences(
        oldModelId: String,
        newModelId: String?,
    ): Int

    @Query(
        """
        UPDATE tasks
        SET modelId = :newProvider || substr(modelId, length(:oldProvider) + 1)
        WHERE substr(modelId, 1, length(:oldProvider) + 1) = :oldProvider || ':'
        """
    )
    suspend fun renameTaskProviderModelReferences(
        oldProvider: String,
        newProvider: String,
    ): Int

    // Model-reference edits do not take the task execution lock. Never replace their fields
    // when only the enabled state, next occurrence or execution timestamp is changing.
    @Query(
        """
        UPDATE tasks SET enabled = :enabled, nextRunAt = :nextRunAt,
                         lastRunAt = COALESCE(:finishedAt, lastRunAt)
        WHERE id = :id AND createdAt = :createdAt AND enabled = :expectedEnabled
          AND cronExpr = :cronExpr AND runAt IS :runAt AND nextRunAt = :expectedNextRunAt
        """
    )
    suspend fun updateTaskScheduleIfCurrent(
        id: String,
        createdAt: Long,
        expectedEnabled: Boolean,
        cronExpr: String,
        runAt: Long?,
        expectedNextRunAt: Long,
        enabled: Boolean,
        nextRunAt: Long,
        finishedAt: Long?,
    ): Int

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: String)

    @Query("DELETE FROM tasks")
    suspend fun deleteAllTasks()

    // Bulk export/import
    @Query("SELECT * FROM tasks")
    suspend fun getAllTasksList(): List<TaskEntity>

    // ── Loops ─────────────────────────────────────────────────
    @Query("$LOOP_ROWS WHERE conversationId = :conversationId")
    fun observeLoopRow(conversationId: String): Flow<LoopReadRow?>

    fun getLoop(conversationId: String): Flow<LoopEntity?> =
        observeLoopRow(conversationId).map { row ->
            if (row != null && row.promptBytes > PROMPT_BYTES) {
                readLargeLoops(conversationId, false).singleOrNull()
            } else row?.loop
        }

    @Query("$LOOP_ROWS WHERE active = 1")
    fun observeActiveLoopRows(): Flow<List<LoopReadRow>>

    fun observeActiveLoops(): Flow<List<LoopEntity>> =
        observeActiveLoopRows().map { resolveLoops(it, activeOnly = true) }

    @Query("$LOOP_ROWS WHERE active = 1")
    suspend fun activeLoopRows(): List<LoopReadRow>

    suspend fun getActiveLoops(): List<LoopEntity> = resolveLoops(activeLoopRows(), activeOnly = true)

    @Query(LOOP_ROWS)
    suspend fun allLoopRows(): List<LoopReadRow>

    suspend fun getAllLoopsList(): List<LoopEntity> = resolveLoops(allLoopRows(), activeOnly = false)

    @Query("$LOOP_ROWS WHERE conversationId = :conversationId")
    suspend fun loopRows(conversationId: String): List<LoopReadRow>

    /** Already in the export's deferred read transaction. Never promote it to a writer. */
    suspend fun getLoopsForConversationSnapshot(conversationId: String): List<LoopEntity> =
        loopRows(conversationId).map { hydrateLoop(it) }

    @Query("SELECT substr(CAST(prompt AS BLOB), :start, $PROMPT_BYTES) FROM loops WHERE conversationId = :id")
    suspend fun loopPromptChunk(id: String, start: Int): ByteArray

    // Re-read metadata and every slice in the same transaction. A concurrent stop, replacement
    // or deletion between the initial query and this fallback must not mix revisions.
    @Transaction
    suspend fun readLargeLoops(conversationId: String?, activeOnly: Boolean): List<LoopEntity> {
        val rows = when {
            conversationId != null -> loopRows(conversationId)
            activeOnly -> activeLoopRows()
            else -> allLoopRows()
        }
        return rows.map { hydrateLoop(it) }
    }

    /** Raw row write; callers use [ChatDao.upsertLoop], which also marks the conversation changed. */
    @Upsert
    suspend fun upsertLoopRow(loop: LoopEntity)

    /** A Stop preserves the last scheduled time. A repair can only move its own occurrence. */
    @Query(
        """
        UPDATE loops
        SET active = :active, revision = :revision, maxCycles = :maxCycles,
            nextFireAt = COALESCE(:nextFireAt, nextFireAt)
        WHERE conversationId = :conversationId AND active = 1
          AND revision = :expectedRevision AND cycleCount = :expectedCycleCount
          AND intervalMs = :expectedIntervalMs AND maxCycles IS :expectedMaxCycles
          AND (:nextFireAt IS NULL OR nextFireAt = :expectedNextFireAt)
        """
    )
    suspend fun updateLoopTimerRowIfCurrent(
        conversationId: String,
        expectedRevision: Long,
        expectedCycleCount: Int,
        expectedIntervalMs: Long,
        expectedMaxCycles: Int?,
        expectedNextFireAt: Long,
        active: Boolean,
        revision: Long,
        maxCycles: Int?,
        nextFireAt: Long?,
    ): Int

    /** Clock-change CAS: only the observed active loop revision/cycle may be moved. */
    @Query(
        """
        UPDATE loops SET nextFireAt = :replacementNextFireAt
        WHERE conversationId = :conversationId AND active = 1
          AND revision = :expectedRevision AND cycleCount = :expectedCycleCount
          AND intervalMs = :expectedIntervalMs AND nextFireAt = :expectedNextFireAt
        """
    )
    suspend fun updateLoopNextFireAtIfUnchanged(
        conversationId: String,
        expectedRevision: Long,
        expectedCycleCount: Int,
        expectedIntervalMs: Long,
        expectedNextFireAt: Long,
        replacementNextFireAt: Long,
    ): Int

    /** Safely quarantines an invalid legacy loop without reviving or clobbering a newer state. */
    @Query(
        """
        UPDATE loops
        SET active = 0, nextFireAt = 0, revision = revision + 1,
            maxCycles = :normalizedMaxCycles
        WHERE conversationId = :conversationId AND active = 1
          AND revision = :expectedRevision AND cycleCount = :expectedCycleCount
          AND intervalMs = :expectedIntervalMs AND nextFireAt = :expectedNextFireAt
        """
    )
    suspend fun deactivateLoopRowIfUnchanged(
        conversationId: String,
        expectedRevision: Long,
        expectedCycleCount: Int,
        expectedIntervalMs: Long,
        expectedNextFireAt: Long,
        normalizedMaxCycles: Int,
    ): Int

    @Query("DELETE FROM loops WHERE conversationId = :conversationId")
    suspend fun deleteLoopRow(conversationId: String): Int

    @Query("DELETE FROM loops")
    suspend fun deleteAllLoops()
}
