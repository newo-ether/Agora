package com.newoether.agora.data

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(NativeConversationGraphImportTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeBackupIntegrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun realHomeOnlyArchiveCanBePreviewedSkippedOrRestoredIntoItsOwnFolder() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val settings = mockk<SettingsManager>()
        every { settings.systemPromptStore.systemPrompts } returns flowOf(emptyList())
        val home = context.filesDir.resolve("sandbox-home").apply { mkdirs() }
        home.resolve("script.sh").writeText("archived")
        val exporter = DataExporter(context, settings, mockk(), mockk())
        val importer = DataImporter(context, mockk(), mockk(), settings, mockk(), mockk(), mockk())
        val uri = Uri.fromFile(temp.newFile("home.agora"))
        val category = DataExporter.ExportCategory.SANDBOX_HOME
        exporter.export(uri, setOf(category), false)
        val preview = importer.preview(uri)
        assertEquals(7, preview.manifest.version)
        assertTrue(preview.hasImportableData)
        assertNotNull(preview.homeBytes)
        home.resolve("script.sh").writeText("live")
        assertNull(importer.import(uri, mapOf(category to DataImporter.ImportStrategy.SKIP)).restoredHome)
        assertEquals(1, home.listFiles()!!.size)
        val result = importer.import(uri, mapOf(category to DataImporter.ImportStrategy.MERGE))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        val restored = home.resolve(checkNotNull(result.restoredHome).substringAfterLast('/'))
        assertEquals("archived", restored.resolve("script.sh").readText())
        assertEquals("live", home.resolve("script.sh").readText())
        val nested = home.resolve("recursive.agora")
        assertTrue(runCatching { exporter.export(Uri.fromFile(nested), setOf(category), false) }.isFailure)
        assertFalse(nested.exists())
    }

    @Test
    fun emptyWorkspaceCannotDisplaceLastPopulatedSnapshot() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val directory = temp.newFolder()
        val prior = directory.resolve("Agora_backup_2025-01-01_00-00-00.agora").apply { writeText("previous") }
        val settings = SettingsManager(context)
        val store = settings.backupPreferenceStore
        store.saveAutoBackupDirectory(directory.path)
        store.saveAutoBackupCategories("sandbox_home")
        store.saveAutoBackupMaxCount(1)
        store.saveLastBackupTimestamp(1L, true, 42)
        val manager = AutoBackupManager(context, settings, mockk(), mockk()) { true }
        assertEquals(BackupResult.SUCCESS, manager.checkAndBackup())
        assertEquals("previous", prior.readText())
        assertEquals("paused", store.snapshot().review)
        assertFalse(manager.isBackupDue())
    }

    @Test
    fun startupAndWorkerLatchOldArchiveEvenIfNewMessagesArrive() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val directory = temp.newFolder()
        val original = File(directory, "Agora_backup_2026-04-01_00-00-00.agora").apply { writeText("survivor") }
        val settings = SettingsManager(context)
        val store = settings.backupPreferenceStore
        store.saveAutoBackupDirectory(directory.path)
        var messages = false
        val manager = AutoBackupManager(context, settings, mockk(), mockk()) { messages }
        assertEquals(BackupResult.NOT_DUE, manager.checkAndBackup())
        assertEquals("paused", store.snapshot().review)
        messages = true
        assertTrue(manager.recoveryPending())
        assertFalse(manager.isBackupDue())
        assertEquals(0L, store.snapshot().lastBackup)
        assertEquals("survivor", original.readText())
        assertEquals(1, directory.listFiles()!!.size)
        manager.resumeAfterReview()
        assertFalse(manager.recoveryPending())
        assertTrue(manager.isBackupDue())
    }
}
