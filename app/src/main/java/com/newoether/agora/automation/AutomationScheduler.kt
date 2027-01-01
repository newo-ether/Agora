package com.newoether.agora.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Build
import androidx.core.net.toUri
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.service.LoopWorker
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-scoped owner of one-shot alarms for Tasks and conversation Loops.
 *
 * Room remains the source of truth. The in-memory maps remember the *logical* persisted fire
 * time, not the temporary `now + 1s` catch-up time used for an overdue alarm. Consequently an
 * unrelated Room emission never replaces an already-armed alarm and cannot skip or starve an
 * occurrence that Android is delaying in Doze. All map and AlarmManager operations are serialized
 * because boot/permission refreshes can run concurrently with the database collector.
 */
class AutomationScheduler(
    private val context: Context,
    private val taskRepository: TaskRepository,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private data class Snapshot(
        val tasks: List<TaskEntity>,
        val loops: List<LoopEntity>,
        val exactRequested: Boolean,
        val appInForeground: Boolean,
    )

    private data class ArmedAlarm<T>(
        val owner: T,
        val logicalFireAt: Long,
        val exact: Boolean,
    )

    private data class ForegroundLoopTimer(
        val occurrence: LoopOccurrence,
        val logicalFireAt: Long,
        val job: Job,
    )

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val schedulingMutex = Mutex()
    private val armedTasks = mutableMapOf<String, ArmedAlarm<Long>>()
    private val armedLoops = mutableMapOf<String, ArmedAlarm<LoopOccurrence>>()
    private val foregroundLoopTimers = mutableMapOf<String, ForegroundLoopTimer>()
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(
                taskRepository.getAllTasks(),
                taskRepository.observeActiveLoops(),
                settings.automation.exactExecutionEnabled.state,
                AppForegroundTracker.foreground,
            ) { tasks, loops, exact, foreground -> Snapshot(tasks, loops, exact, foreground) }
                .observeAutomationReads("AutomationScheduler")
                .collect { snapshot ->
                    runBackgroundRefresh { schedulingMutex.withLock { rescheduleLocked(snapshot) } }
                }
        }
    }

    /** Fire-and-forget refresh for ordinary app code. Receivers use [refreshAndAwait]. */
    fun refresh(recalculateForClockChange: Boolean = false) {
        scope.launch { runBackgroundRefresh { refreshAndAwait(recalculateForClockChange) } }
    }

    // A refresh can already have changed an occurrence. Never replay its writes after an error.
    // Explicit callers of refreshAndAwait still receive failures.
    private suspend fun runBackgroundRefresh(refresh: suspend () -> Unit) {
        try {
            refresh()
        } catch (error: SQLiteException) {
            DebugLog.e("AutomationScheduler", "Database refresh failed (${error.javaClass.simpleName})")
        }
    }

    /**
     * Re-reads persisted state and does not return until every AlarmManager operation is complete.
     * This lets a BroadcastReceiver keep its `goAsync()` result alive through the actual re-arm.
     */
    suspend fun refreshAndAwait(recalculateForClockChange: Boolean = false) = schedulingMutex.withLock {
        // Acquire before reading. Otherwise a suspended receiver can apply an old snapshot
        // after a newer refresh or Room emission has already installed its alarms.
        var tasks = taskRepository.getAllTasks().first()
        var loops = taskRepository.observeActiveLoops().first()
        if (recalculateForClockChange) {
            val now = nowMillis()
            // A one-shot's instant is absolute, so a clock/timezone change must not move it —
            // only cron occurrences are re-derived from the new wall clock.
            tasks.filter { it.enabled && it.cronExpr.isNotBlank() }.forEach { task ->
                val next = CronExpression.parse(task.cronExpr)?.next(now) ?: 0L
                taskRepository.updateTaskNextRunAtIfUnchanged(task, next)
            }
            loops.forEach { loop ->
                val maxCycles = loop.maxCycles ?: LoopPolicy.DEFAULT_MAX_CYCLES
                if (LoopPolicy.validate(loop.intervalMs, maxCycles) == null) {
                    taskRepository.updateLoopNextFireAtIfUnchanged(
                        loop,
                        LoopPolicy.nextFireAt(now, loop.intervalMs),
                    )
                } else {
                    taskRepository.deactivateLoopIfUnchanged(loop, maxCycles)
                }
            }
            // Re-read after CAS operations. A concurrent edit/stop/execution that won a race is
            // now authoritative and must be the snapshot handed to AlarmManager.
            tasks = taskRepository.getAllTasks().first()
            loops = taskRepository.observeActiveLoops().first()
        }
        rescheduleLocked(
            Snapshot(
                tasks = tasks,
                loops = loops,
                exactRequested = settings.automation.exactExecutionEnabled.state.value,
                appInForeground = AppForegroundTracker.isInForeground,
            )
        )
    }

    private suspend fun rescheduleLocked(snapshot: Snapshot) {
        val now = nowMillis()
        val useExact = snapshot.exactRequested && canScheduleExactAlarms()

        val activeTasks = snapshot.tasks.filter {
            it.enabled && it.name.isNotBlank() && it.prompt.isNotBlank() && when (val runAt = it.runAt) {
                null -> it.cronExpr.isNotBlank() && CronExpression.isValid(it.cronExpr)
                // Doze can delay an armed one-shot past its due time. A Room or foreground
                // emission must not cancel that pending broadcast while it is still valid.
                else -> runAt > now || (it.nextRunAt == runAt && armedTasks[it.id]?.let { armed ->
                    armed.logicalFireAt == runAt && armed.owner == it.createdAt
                } == true)
            }
        }
        val activeTaskIds = activeTasks.mapTo(mutableSetOf()) { it.id }
        (armedTasks.keys - activeTaskIds).toList().forEach(::cancelTaskLocked)
        activeTasks.forEach { task ->
            if (task.runAt?.let { it <= now } == true) return@forEach
            // nextRunAt may be 0 for an enabled task if a prior path cleared it without recomputing
            // (e.g. a future bug or a manual edit). Arm from cron in that case, and persist the
            // computed value so executeById's stale check matches and the alarm doesn't fire into
            // a permanent H4-style skip loop.
            val logicalFireAt = task.nextRunAt.takeIf { it > 0L }
                ?: (task.runAt?.takeIf { it > now }
                    ?: CronExpression.parse(task.cronExpr)?.next(now))?.takeIf { next ->
                    taskRepository.updateTaskNextRunAtIfUnchanged(task, next)
                } ?: return@forEach
            arm(
                task.id, ArmedAlarm(task.createdAt, logicalFireAt, useExact), armedTasks, now,
            ) {
                taskIntent(task.id).putExtra(AutomationAlarmReceiver.EXTRA_TASK_CREATED_AT, task.createdAt)
            }
        }

        val activeLoopIds = snapshot.loops.mapTo(mutableSetOf()) { it.conversationId }
        (armedLoops.keys - activeLoopIds).toList().forEach(::cancelLoopLocked)
        (foregroundLoopTimers.keys - activeLoopIds).toList().forEach(::cancelForegroundLoopTimerLocked)
        snapshot.loops.forEach { loop ->
            scheduleLoopLocked(loop, snapshot.appInForeground, useExact, now)
        }
    }

    /** An early delivery consumed this occurrence only. Read before touching a live token. */
    internal suspend fun rearmEarlyLoop(observed: LoopEntity) = schedulingMutex.withLock {
        val current = taskRepository.getLoop(observed.conversationId).first() ?: return@withLock
        if (!current.active || !LoopOccurrence(observed).matches(current, observed.nextFireAt)) return@withLock
        scheduleLoopLocked(
            current,
            AppForegroundTracker.isInForeground,
            settings.automation.exactExecutionEnabled.state.value && canScheduleExactAlarms(),
            nowMillis(),
            consumed = true,
        )
    }

    private fun scheduleLoopLocked(
        loop: LoopEntity,
        foreground: Boolean,
        useExact: Boolean,
        now: Long,
        consumed: Boolean = false,
    ) {
        if (loop.nextFireAt <= 0L) return
        val occurrence = LoopOccurrence(loop)
        if (foreground) {
            cancelLoopAlarmLocked(loop.conversationId)
            if (consumed) cancelForegroundLoopTimerLocked(loop.conversationId)
            scheduleForegroundLoopTimerLocked(loop.conversationId, loop.nextFireAt, occurrence)
            return
        }

        cancelForegroundLoopTimerLocked(loop.conversationId)
        arm(
            loop.conversationId, ArmedAlarm(occurrence, loop.nextFireAt, useExact), armedLoops, now, consumed,
        ) {
            loopIntent(loop.conversationId)
                .putExtra(AutomationAlarmReceiver.EXTRA_LOOP_REVISION, loop.revision)
                .putExtra(AutomationAlarmReceiver.EXTRA_LOOP_CYCLE, loop.cycleCount)
        }
    }

    private inline fun <T> arm(
        id: String,
        desired: ArmedAlarm<T>,
        armed: MutableMap<String, ArmedAlarm<T>>,
        now: Long,
        consumed: Boolean = false,
        intent: () -> Intent,
    ) {
        val previous = armed[id]
        if (!consumed && previous == desired) return
        // Extras do not participate in PendingIntent identity. Replace an unknown (cold start)
        // or different occurrence atomically. A permission-only upgrade must keep the existing
        // token and its fallback alarm live in case Android denies the exact request.
        val replace = previous == null || previous.owner != desired.owner || previous.logicalFireAt != desired.logicalFireAt
        val flags = if (replace) PendingIntent.FLAG_CANCEL_CURRENT else 0
        val token = PendingIntent.getBroadcast(
            context, 0, intent().putExtra(AutomationAlarmReceiver.EXTRA_SCHEDULED_AT, desired.logicalFireAt),
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
        if (replace || consumed) armed.remove(id)
        val triggerAt = desired.logicalFireAt.coerceAtLeast(now + MIN_TRIGGER_DELAY_MS)
        // A consumed inexact alarm cannot serve as fallback for a failed upgrade.
        val actual = setAlarm(triggerAt, token, desired, previous.takeUnless { consumed }) ?: return
        armed[id] = actual
        DebugLog.d(
            "AutomationScheduler",
            "armed id=$id logical=${actual.logicalFireAt} actual=$triggerAt exact=${actual.exact}",
        )
    }

    private fun <T> setAlarm(
        triggerAt: Long,
        pendingIntent: PendingIntent,
        desired: ArmedAlarm<T>,
        previous: ArmedAlarm<T>?,
    ): ArmedAlarm<T>? = try {
        if (desired.exact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
        desired
    } catch (e: SecurityException) {
        // Permission can change between the capability check and setExact(). Remember what
        // Android accepted so the permission-granted refresh can upgrade the same occurrence.
        if (desired.exact) {
            DebugLog.w("AutomationScheduler", "Exact alarm permission changed; using inexact", e)
            val fallback = desired.copy(exact = false)
            if (previous == fallback) previous else setAlarm(triggerAt, pendingIntent, fallback, previous)
        } else {
            DebugLog.e("AutomationScheduler", "Failed to arm inexact alarm", e)
            null
        }
    } catch (e: RuntimeException) {
        DebugLog.e("AutomationScheduler", "Failed to arm alarm", e)
        null
    }

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    suspend fun cancelTask(taskId: String) = schedulingMutex.withLock {
        cancelTaskLocked(taskId)
    }

    suspend fun cancelLoop(conversationId: String) = schedulingMutex.withLock {
        cancelLoopLocked(conversationId)
    }

    private fun cancelTaskLocked(taskId: String) {
        cancelAlarm(taskIntent(taskId))
        armedTasks.remove(taskId)
    }

    private fun cancelLoopLocked(conversationId: String) {
        cancelLoopAlarmLocked(conversationId)
        cancelForegroundLoopTimerLocked(conversationId)
    }

    private fun cancelLoopAlarmLocked(conversationId: String) {
        cancelAlarm(loopIntent(conversationId))
        armedLoops.remove(conversationId)
    }

    private fun cancelForegroundLoopTimerLocked(conversationId: String) {
        foregroundLoopTimers.remove(conversationId)?.job?.cancel()
    }

    /** Foreground loops use a process timer so a 60-second cadence is not degraded to an hour. */
    private fun scheduleForegroundLoopTimerLocked(
        conversationId: String,
        logicalFireAt: Long,
        occurrence: LoopOccurrence,
    ) {
        val previous = foregroundLoopTimers[conversationId]
        if (previous?.logicalFireAt == logicalFireAt && previous.occurrence == occurrence) return
        cancelForegroundLoopTimerLocked(conversationId)
        val job = scope.launch {
            delay((logicalFireAt - nowMillis()).coerceAtLeast(MIN_TRIGGER_DELAY_MS))
            schedulingMutex.withLock {
                val current = foregroundLoopTimers[conversationId]
                if (current?.job === coroutineContext[Job] && AppForegroundTracker.isInForeground) {
                    // Keep the completed timer marker until Room advances the occurrence. This
                    // prevents unrelated DB emissions from enqueueing the same due cycle again.
                    LoopWorker.enqueue(context, conversationId, logicalFireAt, occurrence)
                }
            }
        }
        foregroundLoopTimers[conversationId] = ForegroundLoopTimer(occurrence, logicalFireAt, job)
    }

    private fun taskIntent(taskId: String) = Intent(context, AutomationAlarmReceiver::class.java).apply {
        action = AutomationAlarmReceiver.ACTION_FIRE_TASK
        data = "agora://automation/task/$taskId".toUri()
        putExtra(AutomationAlarmReceiver.EXTRA_TASK_ID, taskId)
    }

    private fun loopIntent(conversationId: String) = Intent(context, AutomationAlarmReceiver::class.java).apply {
        action = AutomationAlarmReceiver.ACTION_FIRE_LOOP
        data = "agora://automation/loop/$conversationId".toUri()
        putExtra(AutomationAlarmReceiver.EXTRA_CONVERSATION_ID, conversationId)
    }

    private fun cancelAlarm(intent: Intent) {
        val token = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarmManager.cancel(token)
        token.cancel()
    }

    private companion object {
        const val MIN_TRIGGER_DELAY_MS = 1_000L
    }
}
