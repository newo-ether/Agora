package com.newoether.agora.viewmodel

import com.newoether.agora.data.AutoBackupManager
import com.newoether.agora.data.BackupResult
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.DebugLog
import io.mockk.Called
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.BackupSettingsSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DataControlControllerTest {
    @Test
    fun `backup due checks propagate settings cancellation`() = runTest {
        val settings = mockk<com.newoether.agora.data.SettingsManager>()
        val cancelled = kotlinx.coroutines.CancellationException("settings cancelled")
        val store = mockk<com.newoether.agora.data.SettingsBackupPreferenceStore>()
        every { settings.backupPreferenceStore } returns store
        coEvery { store.snapshot() } throws cancelled
        val manager = AutoBackupManager(mockk(), settings, mockk(), mockk())
        assertEquals(cancelled, runCatching { manager.isBackupDue() }.exceptionOrNull())
        assertEquals(cancelled, runCatching { manager.checkAndBackup() }.exceptionOrNull())
    }

    @Test
    fun failedSnapshotNeverUsesTheDestinationOrRecordsSuccess() = runTest {
        val settings = mockk<com.newoether.agora.data.SettingsManager>()
        val store = mockk<com.newoether.agora.data.SettingsBackupPreferenceStore>()
        every { settings.backupPreferenceStore } returns store
        val error = java.io.IOException("unavailable")
        coEvery { store.snapshot() } throws error
        val context = mockk<android.content.Context>()
        val manager = AutoBackupManager(context, settings, mockk(), mockk())
        io.mockk.mockkObject(DebugLog)
        try {
            every { DebugLog.e("AutoBackup", any(), error) } just Runs
            assertEquals(error, runCatching { manager.isBackupDue() }.exceptionOrNull())
            assertEquals(BackupResult.FAILED, manager.checkAndBackup())
            verify { context wasNot Called }
            io.mockk.coVerify(exactly = 0) { store.saveLastBackupTimestamp(any()) }
        } finally {
            io.mockk.unmockkObject(DebugLog)
        }
    }

    @Test
    fun `refresh counts conversations files active memory and prompts on owned dispatcher`() =
        runTest {
            val conversations = mockk<ConversationRepository>()
            val memory = mockk<MemoryManager>()
            val skills = mockk<SkillManager>()
            val settings = mockk<SettingsRepository>()
            coEvery { conversations.visibleConversationCount() } returns 2
            every { memory.listFiles() } returns listOf(
                MemoryManager.MemoryFileInfo("memory.md"),
            )
            every { memory.getActiveMemory() } returns "active"
            every { skills.listFiles() } returns listOf(
                SkillManager.SkillFileInfo("review.md"),
            )
            coEvery { settings.getSystemPrompts() } returns emptyList()
            val controller = controller(conversations, memory, skills, settings)

            controller.refreshCounts()
            runCurrent()

            assertEquals(2, controller.conversationCount.value)
            assertEquals(3, controller.memoryCount.value)
            assertEquals(0, controller.systemPromptCount.value)
        }

    @Test
    fun settingsAndWorkManagerCompleteInInputOrderAcrossSuspension() = runTest {
        val events = mutableListOf<String>()
        val firstWrite = CompletableDeferred<Unit>()
        val firstSchedule = CompletableDeferred<Unit>()
        val store = mockk<SettingsBackupPreferenceStore>()
        coEvery { store.saveAutoBackupEnabled(any()) } coAnswers {
            val enabled = firstArg<Boolean>()
            events += "save:$enabled"
            if (enabled) firstWrite.await()
        }
        val backup = AutoBackupSettings(store, object : AutoBackupSchedulePort {
            override suspend fun schedule() {
                events += "start"
                firstSchedule.await()
            }

            override suspend fun cancel() { events += "stop" }
        }, this, StandardTestDispatcher(testScheduler))
        backup.setAutoBackupEnabled(true)
        backup.setAutoBackupEnabled(false)
        runCurrent()
        assertEquals(listOf("save:true"), events)
        firstWrite.complete(Unit)
        runCurrent()
        assertEquals(listOf("save:true", "start"), events)
        firstSchedule.complete(Unit)
        runCurrent()
        assertEquals(listOf("save:true", "start", "save:false", "stop"), events)
    }

    @Test
    fun failedWriteSkipsSchedulingAndStartupRetriesTheSavedChoiceAfterAnAsyncFailure() = runTest {
        val store = mockk<SettingsBackupPreferenceStore>()
        val scheduler = mockk<AutoBackupSchedulePort>()
        val writeError = java.io.IOException("write")
        val scheduleError = java.io.IOException("scheduler")
        coEvery { store.saveAutoBackupEnabled(true) } throws writeError
        coEvery { store.saveAutoBackupEnabled(false) } just Runs
        coEvery { scheduler.cancel() } coAnswers {
            kotlinx.coroutines.yield()
            throw scheduleError
        } andThen Unit
        coEvery { store.snapshot() } returns BackupSettingsSnapshot(false, 24, "", "", true, 2, 0)
        val backup = AutoBackupSettings(store, scheduler, this, StandardTestDispatcher(testScheduler))
        io.mockk.mockkObject(DebugLog)
        try {
            every { DebugLog.e("AutoBackup", any(), any()) } just Runs
            backup.setAutoBackupEnabled(true)
            backup.setAutoBackupEnabled(false)
            backup.reconcile()
            runCurrent()
            verify(exactly = 1) { DebugLog.e("AutoBackup", "Backup preference access failed", match { it is java.io.IOException && it.message == "write" }) }
            verify(exactly = 1) { DebugLog.e("AutoBackup", "WorkManager update failed (enabled=false)", match { it is java.io.IOException && it.message == "scheduler" }) }
            io.mockk.coVerify(exactly = 0) { scheduler.schedule() }
            io.mockk.coVerifyOrder {
                store.saveAutoBackupEnabled(true)
                store.saveAutoBackupEnabled(false)
                scheduler.cancel()
                store.snapshot()
                scheduler.cancel()
            }
        } finally {
            io.mockk.unmockkObject(DebugLog)
        }
    }

    @Test
    fun cancellationReleasesTheQueueWithoutSchedulingOrInvalidRetentionWrites() = runTest {
        val store = mockk<SettingsBackupPreferenceStore>()
        val scheduler = mockk<AutoBackupSchedulePort>()
        coEvery { store.saveAutoBackupEnabled(true) } throws kotlinx.coroutines.CancellationException()
        coEvery { store.saveAutoBackupPeriodHours(any()) } just Runs
        coEvery { store.saveAutoBackupMaxCount(any()) } just Runs
        val backup = AutoBackupSettings(store, scheduler, this, StandardTestDispatcher(testScheduler))
        backup.setAutoBackupEnabled(true)
        backup.setAutoBackupPeriodHours(168)
        backup.setAutoBackupMaxCount(0)
        backup.setAutoBackupMaxCount(1)
        runCurrent()
        verify { scheduler wasNot Called }
        io.mockk.coVerifySequence {
            store.saveAutoBackupEnabled(true)
            store.saveAutoBackupPeriodHours(168)
            store.saveAutoBackupMaxCount(1)
        }
    }

    @Test
    fun ledgerReplaysOnePendingReadButStorageSharesTheRunningScan() = runTest {
        val release = CompletableDeferred<Unit>()
        val report = mockk<com.newoether.agora.data.StorageReport>()
        var reads = 0
        var scans = 0
        val control = DataControlController(
            mockk(), mockk(), mockk(), mockk(), mockk(), this, StandardTestDispatcher(testScheduler),
            storageReportSource = { scans++; release.await(); report },
            usageRowsSource = { reads++; release.await(); emptyList() },
        )
        control.refreshUsage()
        control.refreshStorage()
        runCurrent()
        repeat(20) {
            control.refreshUsage()
            control.refreshStorage()
        }
        runCurrent()
        assertEquals(1, reads)
        assertEquals(1, scans)
        release.complete(Unit)
        runCurrent()
        assertEquals(2, reads)
        assertEquals(1, scans)
        assertEquals(report, control.storageReport.value)
        assertEquals(false, control.usageRefreshing.value)
        assertEquals(false, control.storageRefreshing.value)
    }

    private fun TestScope.controller(
        conversations: ConversationRepository = mockk(),
        memory: MemoryManager = mockk(),
        skills: SkillManager = mockk(),
        settings: SettingsRepository = mockk(),
    ) = DataControlController(
        conversations = conversations,
        memory = memory,
        skills = skills,
        settings = settings,
        backup = mockk(),
        scope = this,
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )
}
