package com.newoether.agora.automation

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.TaskTitleTarget
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * App-scoped orchestrator for saved automation [TaskEntity]s.
 *
 * Every mutation and execution for the same task is serialized. Scheduled workers additionally
 * carry the task creation and persisted occurrence time, so a queued worker becomes harmless as soon as the
 * user disables, edits, or deletes its Task. Manual jobs and WorkManager jobs share one reservation
 * set; this closes the run-now double-tap window and makes the running indicator exact.
 */
class TaskManager(
    private val taskRepository: TaskRepository,
    private val conversationRepository: ConversationRepository,
    private val engine: TaskExecutionEngine,
    private val scope: CoroutineScope,
    private val cancelScheduledExecution: suspend (String) -> Unit = {},
    private val cancelConversationLoop: suspend (String) -> Unit = {},
    private val refreshScheduling: () -> Unit = {},
    private val conversationExecutionCoordinator: ConversationExecutionCoordinator =
        ConversationExecutionCoordinator(),
    private val automationExecutionGate: AutomationExecutionGate = AutomationExecutionGate(),
    private val titleExecutionConversation: suspend (
        target: TaskTitleTarget,
        response: String,
    ) -> Unit = { _, _ -> },
) {
    data class ExecutionSummary(
        val conversation: ChatConversation,
        val preview: String,
        val status: MessageStatus?,
        val timestamp: Long,
    )

    sealed interface ExecutionResult {
        data class Success(val conversationId: String, val response: String) : ExecutionResult
        data class Failure(
            val conversationId: String,
            val reason: String,
            val retryable: Boolean,
        ) : ExecutionResult
        /** No input/Run was persisted; a scheduled caller may safely retry this occurrence. */
        data class Deferred(val conversationId: String, val reason: String) : ExecutionResult
        data class Skipped(val reason: String, val advancesSchedule: Boolean = false) : ExecutionResult
    }

    sealed interface DeleteResult {
        data class Deleted(val task: TaskEntity) : DeleteResult
        data object NotFound : DeleteResult
        data class Ambiguous(val matches: List<TaskEntity>) : DeleteResult
    }

    private val mutableTasks = MutableStateFlow<List<TaskEntity>>(emptyList())
    val tasks: StateFlow<List<TaskEntity>> = mutableTasks.asStateFlow()
    @Volatile
    private var started = false

    /** Starts the Task list projection after the conversation list has published. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            taskRepository.getAllTasks().observeAutomationReads("TaskManager")
                .collect { mutableTasks.value = it }
        }
    }

    private class Reservation(val createdAt: Long, val manualJob: Job?)

    private val reservationMonitor = Any()
    private val reservations = mutableMapOf<String, Reservation>()
    private val _runningTaskIds = MutableStateFlow<Set<String>>(emptySet())
    val runningTaskIds: StateFlow<Set<String>> = _runningTaskIds.asStateFlow()

    private val taskCoordinator = ConversationExecutionCoordinator()

    /** A scheduled occurrence delayed beyond this window is dropped (not made up). Prevents a
     *  "9am daily" from firing at 3am after the phone was off; a few-minute Doze lag still runs. */
    private companion object {
        const val MAX_OCCURRENCE_LATENCY_MS = 15L * 60_000L
    }

    fun executionsForTask(taskId: String): Flow<List<ChatConversation>> =
        conversationRepository.getExecutionsForTask(taskId)

    /** Observes both tables so a message status transition refreshes the execution log instantly. */
    fun executionSummariesForTask(taskId: String): Flow<List<ExecutionSummary>> = combine(
        conversationRepository.getExecutionsForTask(taskId),
        conversationRepository.observeExecutionMessagesForTask(taskId),
    ) { executions, messages ->
        val latestByConversation = messages
            .asSequence()
            .filter { it.participant == Participant.MODEL || it.participant == Participant.ERROR }
            .filterNot { isSyntheticToolMessageId(it.id) }
            .groupBy { it.conversationId }
            .mapValues { (_, values) -> values.maxByOrNull { it.timestamp } }
        executions.map { conversation ->
            val last = latestByConversation[conversation.id]
            ExecutionSummary(
                conversation = conversation,
                preview = last?.preview.orEmpty(),
                status = last?.status,
                timestamp = last?.timestamp ?: 0L,
            )
        }
    }

    suspend fun getTask(id: String): TaskEntity? = taskRepository.getTask(id)

    /** The switch edits the visible state only. A stale list row must never replace an editor draft. */
    suspend fun setTaskEnabled(shown: TaskEntity, enabled: Boolean) {
        if (shown.enabled == enabled) return
        withTaskExecution<Unit>(shown.id) {
            val current = taskRepository.getTask(shown.id) ?: return@withTaskExecution
            if (current.createdAt != shown.createdAt || current.enabled != shown.enabled) return@withTaskExecution
            if (current.name.isBlank() || current.prompt.isBlank()) return@withTaskExecution
            val changed = current.copy(enabled = enabled)
            validateTask(changed)
            val updated = taskRepository.updateTaskScheduleIfCurrent(
                current, enabled, nextRunFor(changed, System.currentTimeMillis()),
            )
            // The switch renders the Room projection. A rejected update has no local state to undo.
            if (updated && (!enabled || !changed.hasSchedule())) cancelExecutions(shown.id)
        }
    }

    suspend fun saveTask(task: TaskEntity, isNew: Boolean = false) {
        if (task.name.isBlank() || task.prompt.isBlank()) return
        validateTask(task)
        withTaskExecution<Unit>(task.id) {
            val previous = taskRepository.getTask(task.id)
            if (!canSave(task, previous, isNew)) return@withTaskExecution
            // A running worker owns this same lock. Compare schedules only after it has settled.
            if (previous != null && (!task.enabled || !task.hasSchedule() ||
                    previous.cronExpr != task.cronExpr || previous.runAt != task.runAt)
            ) cancelExecutions(task.id)
            saveTaskLocked(task, previous)
        }
    }

    private fun canSave(task: TaskEntity, previous: TaskEntity?, isNew: Boolean): Boolean =
        if (previous == null) isNew else previous.createdAt == task.createdAt

    private fun nextOccurrence(task: TaskEntity, previous: TaskEntity?): Long {
        val now = System.currentTimeMillis()
        return when {
            !task.enabled || !task.hasSchedule() -> 0L
            previous != null && previous.enabled && previous.cronExpr == task.cronExpr &&
                previous.runAt == task.runAt && previous.nextRunAt > now -> previous.nextRunAt
            else -> nextRunFor(task, now)
        }
    }

    private suspend fun saveTaskLocked(task: TaskEntity, previous: TaskEntity?) {
        validateTask(task)
        taskRepository.upsertTask(
            task.copy(
                name = task.name.trim(),
                prompt = task.prompt.trim(),
                cronExpr = task.cronExpr.trim(),
                modelId = task.modelId?.trim()?.takeIf { it.isNotEmpty() },
                nextRunAt = nextOccurrence(task, previous),
                lastRunAt = if (previous != null) previous.lastRunAt else task.lastRunAt,
            )
        )
    }

    suspend fun createTask(
        name: String,
        prompt: String,
        cronExpr: String,
        modelId: String?,
        systemPromptId: String? = null,
    ): TaskEntity {
        require(name.isNotBlank()) { "Task name is required" }
        require(prompt.isNotBlank()) { "Task prompt is required" }
        require(cronExpr.isBlank() || CronExpression.isValid(cronExpr)) {
            "Invalid cron expression: $cronExpr"
        }
        val task = TaskEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            prompt = prompt.trim(),
            modelId = modelId?.trim()?.takeIf { it.isNotEmpty() },
            systemPromptId = systemPromptId?.trim()?.takeIf { it.isNotEmpty() },
            cronExpr = cronExpr.trim(),
            nextRunAt = 0L,
        )
        return withTaskExecution(task.id, waitForImport = false) {
            check(taskRepository.getTask(task.id) == null) { "Task ID is already in use" }
            saveTaskLocked(task, previous = null)
            taskRepository.getTask(task.id) ?: task
        }
    }

    suspend fun listTasksSnapshot(): List<TaskEntity> = taskRepository.getAllTasksSnapshot()

    /** Cancels manual jobs and all queued/running WorkManager occurrences before graph import. */
    suspend fun cancelAllExecutionsForImport() {
        taskRepository.getAllTasksSnapshot().forEach { cancelExecutions(it.id) }
    }

    fun refreshSchedulingAfterImport() = refreshScheduling()

    suspend fun deleteTask(task: TaskEntity) {
        // The confirmation can outlive a restore. Reject an obsolete row before even
        // cancelling its ID's queued work, then recheck after waiting for the task lock.
        if (taskRepository.getTask(task.id)?.createdAt != task.createdAt) return
        deleteResolvedTask(task, requestedName = null, fromTool = false)
    }

    suspend fun deleteTaskByIdOrName(value: String): DeleteResult {
        val all = taskRepository.getAllTasksSnapshot()
        val exactId = all.firstOrNull { it.id == value }
        if (exactId != null) return deleteResolvedTask(exactId, requestedName = null, fromTool = true)
        val matches = all.filter { it.name == value }
        return when (matches.size) {
            0 -> DeleteResult.NotFound
            1 -> deleteResolvedTask(matches.single(), requestedName = value, fromTool = true)
            else -> DeleteResult.Ambiguous(matches)
        }
    }

    private suspend fun deleteResolvedTask(
        task: TaskEntity,
        requestedName: String?,
        fromTool: Boolean,
    ): DeleteResult {
        cancelExecutions(task.id)
        return withTaskExecution(task.id, waitForImport = !fromTool) {
            // Cancelling scheduled work and waiting for a running task both suspend. Bind the
            // command to the resolved creation, not a new task restored under the same ID.
            val fresh = taskRepository.getTask(task.id)
            if (fresh == null || fresh.createdAt != task.createdAt) return@withTaskExecution DeleteResult.NotFound
            if (requestedName != null) {
                val all = taskRepository.getAllTasksSnapshot()
                if (fresh.name != requestedName || all.any { it.id == requestedName }) {
                    return@withTaskExecution DeleteResult.NotFound
                }
                val matches = all.filter { it.name == requestedName }
                if (matches.size > 1) return@withTaskExecution DeleteResult.Ambiguous(matches)
                if (matches.singleOrNull()?.id != task.id) return@withTaskExecution DeleteResult.NotFound
            }
            deleteTaskAndExecutionsLocked(fresh)
            DeleteResult.Deleted(fresh)
        }
    }

    private suspend fun deleteTaskAndExecutionsLocked(task: TaskEntity) {
        conversationRepository.getExecutionsForTask(task.id).first().forEach { execution ->
            conversationExecutionCoordinator.withConversationLock(execution.id) {
                val entity = conversationRepository.getConversation(execution.id)
                    ?: return@withConversationLock
                if (entity.taskId != task.id) return@withConversationLock
                // A Task owns all of its execution conversations. Stop a nested Loop before the
                // FK cascade removes the loop row and conversation underneath a running worker.
                cancelConversationLoop(execution.id)
                conversationRepository.deleteConversation(execution.id)
            }
        }
        taskRepository.deleteTask(task.id)
    }

    fun nextRunFor(task: TaskEntity, now: Long): Long {
        if (!task.enabled) return 0L
        val runAt = task.runAt
        return when {
            // One-shot: its instant IS the next run, and only while still in the future. Returning 0
            // once it has passed is what retires the task after it fires (see finishScheduledRun).
            runAt != null -> runAt.takeIf { it > now } ?: 0L
            task.cronExpr.isNotBlank() -> CronExpression.parse(task.cronExpr)?.next(now) ?: 0L
            else -> 0L
        }
    }

    /** Starts one exclusive manual run. A second tap while queued/running is ignored. */
    fun runNow(
        task: TaskEntity,
        preservePersistedEnabled: Boolean = true,
        isNew: Boolean = false,
    ) {
        if (task.name.isBlank() || task.prompt.isBlank()) return

        val job = scope.launch(start = CoroutineStart.LAZY) {
            withTaskExecution<Unit>(task.id) {
                if (manualJob(task.id) !== coroutineContext[Job]) return@withTaskExecution
                val current = taskRepository.getTask(task.id)
                if (!canSave(task, current, isNew)) return@withTaskExecution
                // A list action refers to a saved task. Only the editor can save a new draft.
                if (preservePersistedEnabled) {
                    val saved = current ?: return@withTaskExecution
                    validateTask(saved)
                    val next = nextOccurrence(saved, saved)
                    if (next != saved.nextRunAt &&
                        !taskRepository.updateTaskScheduleIfCurrent(saved, saved.enabled, next)
                    ) return@withTaskExecution
                } else {
                    saveTaskLocked(task, current)
                }
                val persisted = taskRepository.getTask(task.id) ?: return@withTaskExecution
                if (persisted.createdAt != task.createdAt) return@withTaskExecution
                executeLocked(
                    task = persisted,
                    requestedConversationId = UUID.randomUUID().toString(),
                    foregroundServiceManagedExternally = false,
                    finishManualSchedule = true,
                )
                Unit
            }
        }
        val reservation = reserve(task, job) ?: return job.cancel()
        // Cancellation can win before the lazy coroutine enters its body.
        job.invokeOnCompletion { release(task.id, reservation) }
        job.start()
    }

    /** WorkManager entry point. [expectedRunAt] invalidates stale queued occurrences. */
    suspend fun executeById(
        id: String,
        executionId: String,
        expectedRunAt: Long = 0L,
        expectedCreatedAt: Long? = null,
        onTaskResolved: (createdAt: Long) -> Unit = {},
    ): ExecutionResult = withTaskExecution(id) {
        val task = taskRepository.getTask(id)
            ?: return@withTaskExecution ExecutionResult.Skipped("Task no longer exists")
        // An old alarm must not reserve a replacement, disable it as incomplete, or grant
        // the worker a finalization identity. Pre-upgrade requests only have the deadline.
        if (expectedCreatedAt != null && (
                task.createdAt != expectedCreatedAt || expectedRunAt <= 0L || task.nextRunAt != expectedRunAt
            )
        ) return@withTaskExecution ExecutionResult.Skipped("Scheduled occurrence was replaced")
        val reservation = reserve(task, manualJob = null)
            ?: return@withTaskExecution ExecutionResult.Skipped("Task is already running")
        try {
            onTaskResolved(task.createdAt)
            if (task.name.isBlank() || task.prompt.isBlank()) {
                taskRepository.updateTaskScheduleIfCurrent(task, enabled = false, nextRunAt = 0L)
                return@withTaskExecution ExecutionResult.Skipped(
                    "Task is incomplete and was disabled", advancesSchedule = true,
                )
            }
            if (!task.enabled || !task.hasSchedule()) {
                return@withTaskExecution ExecutionResult.Skipped("Task is disabled", advancesSchedule = true)
            }
            if (expectedRunAt > 0L && task.nextRunAt != expectedRunAt) {
                return@withTaskExecution ExecutionResult.Skipped(
                    "Scheduled occurrence is stale", advancesSchedule = true,
                )
            }
            // Drop an occurrence that was delayed far past its slot (device was off, Doze, etc.)
            // rather than running a "9am report" at 3am after a reboot. The schedule advances to
            // the next real occurrence via finishScheduledRun. A short delay (under the threshold)
            // still runs, so a few-minute Doze lag doesn't silently drop a legitimate firing.
            if (expectedRunAt > 0L) {
                val lateByMs = System.currentTimeMillis() - expectedRunAt
                if (lateByMs > MAX_OCCURRENCE_LATENCY_MS) {
                    return@withTaskExecution ExecutionResult.Skipped(
                        "Scheduled occurrence is too late ($lateByMs ms)", advancesSchedule = true,
                    )
                }
            }
            executeLocked(
                task = task,
                requestedConversationId = executionId,
                foregroundServiceManagedExternally = true,
                finishManualSchedule = false,
            )
        } finally {
            release(id, reservation)
        }
    }

    /** Finalization can run after a graph restore. Keep the read and write in one admission. */
    internal suspend fun finishScheduledRun(taskId: String, expectedRunAt: Long, expectedCreatedAt: Long) {
        withTaskExecution<Unit>(taskId) {
            val fresh = taskRepository.getTask(taskId) ?: return@withTaskExecution
            if (fresh.createdAt != expectedCreatedAt) return@withTaskExecution
            val now = System.currentTimeMillis()
            val next = when {
                // The expected occurrence ran (or was skipped-as-stale after the alarm fired).
                expectedRunAt <= 0L || fresh.nextRunAt == expectedRunAt -> nextRunFor(fresh, now)
                // A concurrent edit moved nextRunAt forward to a still-future time: respect it.
                fresh.nextRunAt > now -> fresh.nextRunAt
                // The persisted nextRunAt is in the past (e.g. a stale occurrence that was never
                // advanced). Recompute from cron so the scheduler re-arms the next real occurrence
                // instead of leaving the task permanently un-armed (the old H4 silent-death path).
                else -> nextRunFor(fresh, now)
            }
            // A one-shot has no "next": once its instant is behind us the task retires itself, so
            // it can never re-arm (and the editor shows it as un-armed rather than silently idle).
            val retireOneShot = fresh.runAt != null && next <= 0L
            if (retireOneShot || next != fresh.nextRunAt || fresh.lastRunAt != now) {
                taskRepository.updateTaskScheduleIfCurrent(
                    fresh, enabled = fresh.enabled && !retireOneShot, nextRunAt = next, finishedAt = now,
                )
            }
        }
    }

    private suspend fun finishManualRunLocked(taskId: String) {
        val fresh = taskRepository.getTask(taskId) ?: return
        val now = System.currentTimeMillis()
        val next = fresh.nextRunAt.takeIf { it > now } ?: nextRunFor(fresh, now)
        taskRepository.updateTaskScheduleIfCurrent(fresh, fresh.enabled, next, finishedAt = now)
    }

    private suspend fun executeLocked(
        task: TaskEntity,
        requestedConversationId: String,
        foregroundServiceManagedExternally: Boolean,
        finishManualSchedule: Boolean,
    ): ExecutionResult {
        val requestedResult = conversationExecutionCoordinator
            .withAutomationConversationLock(requestedConversationId) {
                conversationRepository.recoverConversationRuntime(requestedConversationId)
                val existing = conversationRepository.getConversation(requestedConversationId)
                if (existing != null && existing.taskId != task.id) {
                    null
                } else {
                    executeConversationLocked(
                        task = task,
                        conversationId = requestedConversationId,
                        existing = existing,
                        foregroundServiceManagedExternally = foregroundServiceManagedExternally,
                        finishManualSchedule = finishManualSchedule,
                    )
                }
            }
        if (requestedResult != null) return requestedResult

        val conversationId = UUID.randomUUID().toString()
        return conversationExecutionCoordinator.withAutomationConversationLock(conversationId) {
            conversationRepository.recoverConversationRuntime(conversationId)
            executeConversationLocked(
                task = task,
                conversationId = conversationId,
                existing = null,
                foregroundServiceManagedExternally = foregroundServiceManagedExternally,
                finishManualSchedule = finishManualSchedule,
            )
        }
    }

    private suspend fun executeConversationLocked(
        task: TaskEntity,
        conversationId: String,
        existing: ChatEntity?,
        foregroundServiceManagedExternally: Boolean,
        finishManualSchedule: Boolean,
    ): ExecutionResult {
        if (existing != null) {
            val recovery = recoverExistingExecution(existing)
            if (recovery != null) return recovery
            conversationRepository.deleteConversation(conversationId)
        }

        val execution = ChatEntity(
            id = conversationId,
            title = task.name,
            modelId = task.modelId,
            // A saved prompt is resolved per run through the ordinary conversation path, so its
            // placeholders expand with this run's values instead of a frozen copy.
            systemPromptId = task.systemPromptId,
            taskId = task.id,
            origin = "task",
        )
        conversationRepository.upsertConversation(execution)

        val result = engine.runOnceWithAutomationGuardsHeld(
            conversationId = conversationId,
            userText = task.prompt,
            modelId = task.modelId,
            // null hands prompt resolution back to the conversation, which carries the task's saved
            // prompt id. Without a saved prompt the literal text (blank = no prompt) still wins.
            systemPromptOverride = if (task.systemPromptId != null) null else task.systemPrompt ?: "",
            foregroundServiceManagedExternally = foregroundServiceManagedExternally,
            requestKind = "task",
        )
        val outcome = when (result) {
            is TaskExecutionEngine.Result.Success ->
                ExecutionResult.Success(conversationId, result.text)
            is TaskExecutionEngine.Result.Busy ->
                ExecutionResult.Deferred(conversationId, result.reason)
            is TaskExecutionEngine.Result.Failure -> {
                DebugLog.e("TaskManager", "Task run failed")
                ExecutionResult.Failure(
                    conversationId = conversationId,
                    reason = result.reason,
                    retryable = isRetryableFailure(result.reason),
                )
            }
        }
        if (finishManualSchedule) finishManualRunLocked(task.id)
        if (result is TaskExecutionEngine.Result.Success) {
            val target = TaskTitleTarget(execution, result.modelMessageId)
            // Title generation is post-processing, not part of the Task's running reservation.
            scope.launch {
                try {
                    titleExecutionConversation(target, result.text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DebugLog.e(
                        "TaskManager",
                        "Task execution title update failed for conversation=$conversationId",
                        e,
                    )
                }
            }
        }
        return outcome
    }

    /**
     * Recovers a deterministic WorkManager execution without replaying an uncertain side effect.
     * A clean terminal provider failure may be retried; successful, stopped, tool-bearing, or
     * process-interrupted attempts are terminal for this occurrence.
     */
    private suspend fun recoverExistingExecution(existing: ChatEntity): ExecutionResult? {
        val recoverySnapshot = conversationRepository.withReadSnapshot { reader ->
            val topology =
                reader.getProviderContextTopologySnapshot(existing.id)
                    ?: return@withReadSnapshot null
            if (topology.messages.isEmpty()) return@withReadSnapshot null
            val assistantId = topology.messages
                .asSequence()
                .filter {
                    it.participant == Participant.MODEL || it.participant == Participant.ERROR
                }
                .filterNot { isSyntheticToolMessageId(it.id) }
                .maxByOrNull { it.timestamp }
                ?.id
            topology to assistantId?.let { reader.getMessage(it) }
        } ?: return null
        val (topology, assistant) = recoverySnapshot
        return when (assistant?.status) {
            MessageStatus.SUCCESS -> ExecutionResult.Success(existing.id, assistant.text)
            MessageStatus.ERROR -> {
                if (topology.messages.any { isSyntheticToolMessageId(it.id) }) {
                    ExecutionResult.Failure(
                        existing.id,
                        assistant.text.ifBlank { "Previous attempt failed after executing a tool" },
                        retryable = false,
                    )
                } else {
                    null
                }
            }
            MessageStatus.STOPPED -> ExecutionResult.Failure(
                existing.id,
                assistant.text.ifBlank { "Previous attempt was stopped" },
                retryable = false,
            )
            MessageStatus.SENDING,
            MessageStatus.THINKING,
            MessageStatus.TOOL_CALLING,
            MessageStatus.TRANSCRIBING,
            null -> {
                assistant?.let {
                    conversationRepository.upsertMessage(
                        it.copy(
                            text = "Execution interrupted before completion",
                            status = MessageStatus.ERROR,
                        )
                    )
                }
                ExecutionResult.Failure(
                    existing.id,
                    "Execution interrupted before completion",
                    retryable = false,
                )
            }
        }
    }

    private fun isSyntheticToolMessageId(messageId: String): Boolean =
        messageId.startsWith(Constants.TOOL_MSG_PREFIX) ||
            messageId.startsWith(Constants.RESULT_MSG_PREFIX)

    private fun isRetryableFailure(reason: String): Boolean =
        !reason.startsWith("No model selected") &&
            !reason.startsWith("Provider not configured") &&
            !reason.startsWith("Conversation not found") &&
            !reason.startsWith("Execution cancelled")

    private fun validateTask(task: TaskEntity) {
        require(task.name.isNotBlank()) { "Task name is required" }
        require(task.prompt.isNotBlank()) { "Task prompt is required" }
        require(task.cronExpr.isBlank() || CronExpression.isValid(task.cronExpr)) {
            "Invalid cron expression: ${task.cronExpr}"
        }
    }

    private suspend fun cancelExecutions(taskId: String) {
        manualJob(taskId)?.cancel()
        try {
            cancelScheduledExecution(taskId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.w("TaskManager", "Failed to cancel work for $taskId", error)
        }
    }

    private fun manualJob(taskId: String): Job? = synchronized(reservationMonitor) {
        reservations[taskId]?.manualJob
    }

    private fun reserve(task: TaskEntity, manualJob: Job?): Reservation? = synchronized(reservationMonitor) {
        val previous = reservations[task.id]
        // Only the scheduled caller holds the task lock and has checked the persisted creation.
        // It may displace a queued manual action for a creation that no longer exists.
        if (previous != null && (manualJob != null || previous.createdAt == task.createdAt)) {
            return@synchronized null
        }
        val reservation = Reservation(task.createdAt, manualJob)
        reservations[task.id] = reservation
        _runningTaskIds.value = reservations.keys.toSet()
        reservation
    }

    private fun release(taskId: String, reservation: Reservation) = synchronized(reservationMonitor) {
        if (reservations[taskId] !== reservation) return@synchronized
        reservations.remove(taskId)
        _runningTaskIds.value = reservations.keys.toSet()
    }

    /**
     * Task lock -> automation admission -> conversation lease. Never hold the task lock while
     * waiting for maintenance. A subagent inside the gate may itself need that lock to finish.
     * Tool calls must fail on closed admission because import may be waiting for their caller.
     */
    private suspend fun <T : Any> withTaskExecution(
        taskId: String,
        waitForImport: Boolean = true,
        block: suspend () -> T,
    ): T {
        while (true) {
            lateinit var awaitImport: suspend () -> Unit
            val result = withTaskLock(taskId) {
                automationExecutionGate.tryWithExecution({ awaitImport = it }, block)
            }
            if (result != null) return result
            check(waitForImport) { "A conversation import is in progress. Retry after import." }
            awaitImport()
        }
    }

    private suspend fun <T> withTaskLock(taskId: String, block: suspend () -> T): T =
        taskCoordinator.withConversationLock("task:$taskId", block)
}
