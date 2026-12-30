package com.newoether.agora.automation

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.local.TaskEntity
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.TaskRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
    }
    private val settings = mockk<SettingsRepository> {
        every { automation.exactExecutionEnabled.state } returns MutableStateFlow(true)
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
}
