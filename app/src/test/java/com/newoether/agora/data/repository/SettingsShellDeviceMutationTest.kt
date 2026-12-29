package com.newoether.agora.data.repository

import com.newoether.agora.data.SettingsShellDeviceStore
import com.newoether.agora.data.ShellDeviceConfig
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SettingsShellDeviceMutationTest {
    private val device = ShellDeviceConfig(id = "device", name = "Build Host")

    @Test
    fun storageFailureReportsExactlyOnceAndDoesNotEscapeTheRepositoryJob() = runTest {
        val storage = mockk<SettingsShellDeviceStore>()
        val uncaught = mutableListOf<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) +
            CoroutineExceptionHandler { _, failure -> uncaught += failure })
        every { storage.shellDevices } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val repository = ShellDeviceSettings(storage, SettingsFlowPublication(scope), scope)
        val failure = IOException("Storage unavailable")
        coEvery { storage.add(device) } throws failure
        coEvery { storage.update(device, device) } throws failure
        try {
            val results = mutableListOf<Boolean>()
            val failures = mutableListOf<Exception>()
            for (creating in listOf(true, false)) {
                val job = if (creating) repository.add(device, results::add, failures::add)
                else repository.update(device, device, results::add, failures::add)
                runCurrent()
                job.join()
                assertTrue(job.isCompleted)
                assertFalse(job.isCancelled)
            }
            assertEquals(listOf(failure, failure), failures)
            assertTrue(results.isEmpty())
            assertTrue(uncaught.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationPropagatesWithoutFailureOrBooleanCompletion() = runTest {
        val storage = mockk<SettingsShellDeviceStore>()
        every { storage.shellDevices } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val repository = ShellDeviceSettings(storage, SettingsFlowPublication(backgroundScope), backgroundScope)
        coEvery { storage.add(device) } throws CancellationException("Cancelled")
        coEvery { storage.update(device, device) } throws CancellationException("Cancelled")
        var callbacks = 0
        for (creating in listOf(true, false)) {
            val job = if (creating) repository.add(device, { callbacks++ }, { callbacks++ })
            else repository.update(device, device, { callbacks++ }, { callbacks++ })
            runCurrent()
            job.join()
            assertTrue(job.isCancelled)
        }
        assertEquals(0, callbacks)
    }

    @Test
    fun successAndRejectedAdmissionKeepTheExistingBooleanContract() = runTest {
        val storage = mockk<SettingsShellDeviceStore>()
        every { storage.shellDevices } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val repository = ShellDeviceSettings(storage, SettingsFlowPublication(backgroundScope), backgroundScope)
        coEvery { storage.add(device) } returns true
        coEvery { storage.update(device, device) } returns false
        val results = mutableListOf<Boolean>()
        val failures = mutableListOf<Exception>()
        val add = repository.add(device, results::add, failures::add)
        val update = repository.update(device, device, results::add, failures::add)
        runCurrent()
        add.join()
        update.join()
        assertEquals(listOf(true, false), results)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun toggleAndDeleteReportWriteFailureAndEditorReceivesTheOriginalError() = runTest {
        val storage = mockk<SettingsShellDeviceStore>()
        every { storage.shellDevices } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val repository = ShellDeviceSettings(storage, SettingsFlowPublication(backgroundScope), backgroundScope)
        coEvery { storage.setEnabled(device, false) } throws IOException("Full")
        coEvery { storage.remove(device) } throws IOException("Full")
        coEvery { storage.update(device, device) } throws IOException("Full")
        val booleans = mutableListOf<Boolean>()
        val failures = mutableListOf<Exception>()
        repository.setEnabled(device, false, booleans::add).join()
        repository.remove(device, booleans::add).join()
        repository.update(device, device, booleans::add, failures::add).join()
        assertEquals(listOf(false, false), booleans)
        assertEquals(1, failures.size)
    }
}
