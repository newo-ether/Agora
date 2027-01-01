package com.newoether.agora.automation

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.sqlite.SQLiteDatabaseLockedException
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.newoether.agora.automation.AutomationAlarmReceiver.Companion.EXTRA_LOOP_CYCLE
import com.newoether.agora.automation.AutomationAlarmReceiver.Companion.EXTRA_LOOP_REVISION
import com.newoether.agora.automation.AutomationAlarmReceiver.Companion.EXTRA_TASK_CREATED_AT
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.TaskRepository
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.service.LoopWorker
import com.newoether.agora.service.TaskWorker
import com.newoether.agora.util.DebugLog
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutomationSchedulerTest {
    private val alarms = mockk<AlarmManager>(relaxed = true)
    private val context = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.ALARM_SERVICE) alarms else super.getSystemService(name)
    }
    private var now = 1_800_000_000_000L
    private val at = now + 60_000
    private val task = TaskEntity("t", "Task", "Test", cronExpr = "", runAt = at, nextRunAt = at)
    private val tasks = MutableStateFlow(listOf(task))
    private val loops = MutableStateFlow(emptyList<LoopEntity>())
    private val repository = mockk<TaskRepository> {
        every { getAllTasks() } returns tasks
        every { observeActiveLoops() } returns loops
        every { getLoop("chat") } returns flow { emit(loops.value.singleOrNull()) }
    }
    private val settings = mockk<SettingsRepository> {
        every { automation.exactExecutionEnabled.state } returns MutableStateFlow(true)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun backgroundRefreshReportsFailedWriteOnceButAwaitedRefreshStillThrows() = runTest {
        tasks.value = listOf(task.copy(nextRunAt = 0))
        val failure = SQLiteDatabaseLockedException("private payload")
        coEvery { repository.updateTaskNextRunAtIfUnchanged(any(), any()) } throws failure
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        mockkObject(DebugLog)
        try {
            every { DebugLog.e(any(), any()) } returns Unit
            scheduler.refresh()
            runCurrent()
            coVerify(exactly = 1) { repository.updateTaskNextRunAtIfUnchanged(any(), any()) }
            verify(exactly = 1) {
                DebugLog.e("AutomationScheduler", "Database refresh failed (SQLiteDatabaseLockedException)")
            }
            try {
                scheduler.refreshAndAwait()
                throw AssertionError("Expected the database error")
            } catch (caught: SQLiteDatabaseLockedException) {
                assertTrue(caught === failure)
            }
        } finally {
            unmockkObject(DebugLog)
        }
    }

    @Test
    fun permissionRaceDoesNotCacheInexactFallbackAsExactOrReplaceFallbackOnEveryRefresh() = runTest {
        loops.value = listOf(LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at))
        every { alarms.canScheduleExactAlarms() } returns true
        every { alarms.setExactAndAllowWhileIdle(any(), any(), any()) } throws SecurityException()
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        scheduler.refreshAndAwait()
        scheduler.refreshAndAwait()
        verify(exactly = 2) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }

        var armed = 0
        every { alarms.setExactAndAllowWhileIdle(any(), any(), any()) } answers { armed++; Unit }
        scheduler.refreshAndAwait()
        scheduler.refreshAndAwait()
        assertEquals(2, armed)
    }

    @Test
    fun refreshPastDueDoesNotCancelAnArmedOneShotOrResurrectAnExpiredOne() = runTest {
        every { alarms.canScheduleExactAlarms() } returns false
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        scheduler.refreshAndAwait()
        now = at + 1
        scheduler.refreshAndAwait()
        verify(exactly = 0) { alarms.cancel(any<PendingIntent>()) }
        tasks.value = emptyList()
        scheduler.refreshAndAwait()
        verify(exactly = 1) { alarms.cancel(any<PendingIntent>()) }
        tasks.value = listOf(task)
        scheduler.refreshAndAwait()
        verify(exactly = 1) { alarms.setAndAllowWhileIdle(any(), any(), any()) }
    }

    @Test
    fun delayedRefreshCannotCancelNewerTaskAndLoopAlarms() = runTest {
        // A receiver pauses with an empty snapshot while a second refresh sees new rows.
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        tasks.value = emptyList()
        var firstRead = true
        every { repository.observeActiveLoops() } returns flow {
            val snapshot = loops.value
            if (firstRead) {
                firstRead = false
                captured.complete(Unit)
                release.await()
            }
            emit(snapshot)
        }
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        val old = launch { scheduler.refreshAndAwait() }
        captured.await()
        tasks.value = listOf(task)
        loops.value = listOf(LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at))
        val recent = launch(start = CoroutineStart.UNDISPATCHED) { scheduler.refreshAndAwait() }
        release.complete(Unit)
        old.join()
        recent.join()
        verify(exactly = 2) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }
        verify(exactly = 0) { alarms.cancel(any<PendingIntent>()) }
    }

    @Test
    fun lostClockRepairDoesNotArmAnOccurrenceThatNeverCommitted() = runTest {
        val missingClock = task.copy(nextRunAt = 0L)
        tasks.value = listOf(missingClock)
        coEvery { repository.updateTaskNextRunAtIfUnchanged(missingClock, at) } returns false
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        scheduler.refreshAndAwait()
        verify(exactly = 0) { alarms.setAndAllowWhileIdle(any(), any(), any()) }
        tasks.value = listOf(task)
        scheduler.refreshAndAwait()
        verify(exactly = 1) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }
    }

    @Test fun sameCronTimeOnARecreatedTaskNeedsAFreshAlarm() = runTest {
        val cron = task.copy(runAt = null, cronExpr = "0 9 * * *", createdAt = 1L)
        tasks.value = listOf(cron)
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        scheduler.refreshAndAwait()
        tasks.value = listOf(cron.copy(createdAt = 2L))
        scheduler.refreshAndAwait()
        scheduler.refreshAndAwait()
        verify(exactly = 2) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }
    }

    @Test fun repeatedTimeOnRestartOrNextCycleNeedsAFreshLoopAlarm() = runTest {
        tasks.value = emptyList()
        val original = LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at)
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        for (loop in listOf(original, original.copy(revision = 2), original.copy(revision = 2, cycleCount = 1))) {
            loops.value = listOf(loop)
            scheduler.refreshAndAwait()
            scheduler.refreshAndAwait()
        }
        verify(exactly = 3) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }
    }

    private val names = mutableListOf<String>()
    private val requests = mutableListOf<OneTimeWorkRequest>()

    private inline fun captureWork(block: () -> Unit) {
        val manager = mockk<WorkManager>(relaxed = true)
        mockkObject(WorkManager.Companion)
        try {
            every { WorkManager.getInstance(any()) } returns manager
            every {
                manager.enqueueUniqueWork(capture(names), ExistingWorkPolicy.KEEP, capture(requests))
            } returns mockk()
            block()
        } finally {
            unmockkObject(WorkManager.Companion)
        }
    }

    @Test fun taskAlarmBindsWorkToTheCreationAndPreservesLegacyExecutionId() = runTest {
        val tokens = mutableListOf<PendingIntent>()
        every { alarms.setAndAllowWhileIdle(any(), any(), capture(tokens)) } returns Unit
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        tasks.value = listOf(task.copy(createdAt = 1L))
        scheduler.refreshAndAwait()
        val old = Intent(shadowOf(tokens.single()).savedIntent)
        tasks.value = listOf(task.copy(createdAt = 2L))
        scheduler.refreshAndAwait()
        assertTrue(shadowOf(tokens.first()).isCanceled)
        assertFalse(shadowOf(tokens.last()).isCanceled)
        val current = Intent(shadowOf(tokens.last()).savedIntent)
        val legacy = Intent(old).apply { removeExtra(EXTRA_TASK_CREATED_AT) }
        val receiver = AutomationAlarmReceiver()
        captureWork {
            listOf(legacy, old, current, current).forEach { receiver.onReceive(context, it) }
        }
        assertEquals("task_t_$at", names.first())
        assertEquals(3, names.distinct().size)
        assertEquals(names[2], names[3])
        val inputs = requests.map { it.workSpec.input }
        assertEquals(listOf(null, 1L, 2L, 2L), inputs.map { it.keyValueMap[EXTRA_TASK_CREATED_AT] })
        val uuid = UUID.nameUUIDFromBytes("t:$at".toByteArray()).toString()
        assertEquals(listOf(uuid), inputs.map { it.getString("execution_id") }.distinct())
        assertTrue(requests.all { "task_t" in it.tags })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun foregroundTimerAndAlarmAgreeOnTheLatestCycleAndIgnoreReplacedTimers() = runTest {
        tasks.value = emptyList()
        val tokens = mutableListOf<PendingIntent>()
        every { alarms.setAndAllowWhileIdle(any(), any(), capture(tokens)) } returns Unit
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        val original = LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at)
        val restarted = original.copy(revision = 1)
        val current = restarted.copy(cycleCount = 1)
        val receiver = AutomationAlarmReceiver()
        val before = AppForegroundTracker.isInForeground
        try {
            captureWork {
                for (loop in listOf(original, restarted, current)) {
                    loops.value = listOf(loop)
                    scheduler.refreshAndAwait()
                    val alarm = Intent(shadowOf(tokens.last()).savedIntent)
                    if (loop == original) {
                        receiver.onReceive(context, Intent(alarm).apply {
                            removeExtra(EXTRA_LOOP_REVISION)
                            removeExtra(EXTRA_LOOP_CYCLE)
                        })
                    }
                    receiver.onReceive(context, alarm)
                }
                AppForegroundTracker.setInForeground(true)
                for (loop in listOf(original, restarted, current)) {
                    loops.value = listOf(loop)
                    scheduler.refreshAndAwait()
                    runCurrent()
                }
                advanceTimeBy(at - now)
                runCurrent()
                scheduler.refreshAndAwait()
                advanceTimeBy(at - now + 1L)
            }
        } finally {
            scheduler.cancelLoop("chat")
            AppForegroundTracker.setInForeground(before)
        }
        assertEquals("loop_chat_$at", names.first())
        assertEquals(5, names.size)
        assertEquals(4, names.distinct().size)
        assertEquals(names[3], names[4])
        val inputs = requests.map { it.workSpec.input.keyValueMap }
        assertEquals(listOf(null, 0L, 1L, 1L, 1L), inputs.map { it[EXTRA_LOOP_REVISION] })
        assertEquals(listOf(null, 0, 0, 1, 1), inputs.map { it[EXTRA_LOOP_CYCLE] })
        assertTrue(requests.all { "loop_chat" in it.tags })
    }

    @Test fun partialOrMistypedOwnerIsNeverTreatedAsALegacyAlarmOrWorker() = runTest {
        val receiver = AutomationAlarmReceiver()
        val loop = Intent(AutomationAlarmReceiver.ACTION_FIRE_LOOP)
            .putExtra("conversation_id", "chat").putExtra("scheduled_at", at)
        val task = Intent(AutomationAlarmReceiver.ACTION_FIRE_TASK)
            .putExtra("task_id", "t").putExtra("scheduled_at", at)
        captureWork {
            receiver.onReceive(context, Intent(loop).putExtra(EXTRA_LOOP_REVISION, 0L))
            receiver.onReceive(context, Intent(loop).putExtra(EXTRA_LOOP_CYCLE, 0))
            receiver.onReceive(context, Intent(task).putExtra(EXTRA_TASK_CREATED_AT, "wrong"))
            receiver.onReceive(context, Intent(task).putExtra(EXTRA_TASK_CREATED_AT, 1L).putExtra("scheduled_at", 0L))
        }
        assertTrue(requests.isEmpty())

        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns UUID.randomUUID()
        every { params.inputData } returns workDataOf(
            "conversation_id" to "chat", "scheduled_at" to at, EXTRA_LOOP_REVISION to 0L,
        )
        assertEquals(ListenableWorker.Result.failure(), LoopWorker(context, params).doWork())
        every { params.inputData } returns workDataOf(
            "task_id" to "t", "scheduled_at" to at, "execution_id" to "run", EXTRA_TASK_CREATED_AT to "bad",
        )
        assertEquals(ListenableWorker.Result.failure(), TaskWorker(context, params).doWork())
    }

    @Test fun earlyWakeFromAnOlderRevisionCannotCancelTheReplacementAlarm() = runTest {
        tasks.value = emptyList()
        val tokens = mutableListOf<PendingIntent>()
        every { alarms.setAndAllowWhileIdle(any(), any(), capture(tokens)) } returns Unit
        val original = LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at)
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        loops.value = listOf(original)
        scheduler.refreshAndAwait()
        loops.value = listOf(original.copy(revision = 2))
        scheduler.refreshAndAwait()
        val replacement = tokens.last()
        scheduler.rearmEarlyLoop(original)
        assertFalse(shadowOf(replacement).isCanceled)
        assertEquals(2, tokens.size)
    }

    @Test fun earlyWakeOfCurrentOccurrenceRearmsEvenWhenExactPermissionWasLost() = runTest {
        tasks.value = emptyList()
        val original = LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at)
        loops.value = listOf(original)
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        scheduler.refreshAndAwait()
        every { alarms.canScheduleExactAlarms() } returns true
        every { alarms.setExactAndAllowWhileIdle(any(), any(), any()) } throws SecurityException()
        scheduler.rearmEarlyLoop(original)
        verify(exactly = 2) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, any()) }
    }

    @Test fun cancellationDuringEarlyWakeReadCannotDropANewerAlarm() = runTest {
        tasks.value = emptyList()
        val original = LoopEntity("chat", intervalMs = 60_000L, nextFireAt = at)
        val scheduler = AutomationScheduler(context, repository, settings, this) { now }
        loops.value = listOf(original.copy(cycleCount = 1))
        scheduler.refreshAndAwait()
        every { repository.getLoop("chat") } returns flow { throw kotlinx.coroutines.CancellationException() }
        val failure = runCatching { scheduler.rearmEarlyLoop(original) }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        verify(exactly = 0) { alarms.cancel(any<PendingIntent>()) }
    }
}
