package com.newoether.agora.sandbox

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.LocalModelRuntime
import com.newoether.agora.data.SANDBOX_SHARED_STORAGE_ENABLED
import com.newoether.agora.data.ToolsPreferences
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.di.AppContainer
import com.newoether.agora.ui.chat.bottombar.ChatComposerState
import com.newoether.agora.util.Constants
import io.mockk.Called
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaySandboxFlavorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun appContainerSharesOneProductionSandboxWithoutOpeningTheDatabase() {
        val application = RuntimeEnvironment.getApplication()
        val originalNativeDirectory = application.applicationInfo.nativeLibraryDir
        val nativeDirectory = temporaryFolder.newFolder("native-libraries").absolutePath
        application.applicationInfo.nativeLibraryDir = nativeDirectory
        val database = mockk<ChatDatabase>()
        // Only replace the unrelated native-model boundary; factory selection remains real.
        mockkObject(LocalModelRuntime)
        try {
            every { LocalModelRuntime.initialize(any()) } just Runs
            every { LocalModelRuntime.bindIdleRetention(any(), any()) } just Runs
            val container = AppContainer(application, database)

            val factory = container.sandboxManagerFactory
            assertTrue(factory is ProotSandboxManagerFactory)
            assertSame(factory, container.sandboxManagerFactory)
            assertTrue(factory.isAvailable())
            verify(exactly = 0) { LocalModelRuntime.bindIdleRetention(any(), any()) }
            assertTrue(factory.create() is ProotSandboxManager)
            assertSame(factory.create(), factory.create())
            verify(exactly = 1) { LocalModelRuntime.initialize(nativeDirectory) }
            verify(exactly = 1) { LocalModelRuntime.bindIdleRetention(any(), any()) }
            verify { database wasNot Called }
        } finally {
            application.applicationInfo.nativeLibraryDir = originalNativeDirectory
            unmockkObject(LocalModelRuntime)
        }
    }

    @Test
    fun sharedSandboxReadsAttachmentFilesWithoutDeviceStoragePermission() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val settings = mockk<SettingsRepository>()
        every { settings.tools.sharedStorage.state } returns MutableStateFlow(true)
        val factory = ProotSandboxManagerFactory(context) { settings }
        val manager = factory.create()
        assertFalse(SandboxSharedStorageAccess.isGranted(context))
        assertTrue(runCatching { manager.resolveHostFile("/mnt/shared/example.csv") }.exceptionOrNull() is SecurityException)
        val attachment = File(requireNotNull(manager.getSandboxHomeDir()), "attachments/example.csv")
        attachment.parentFile!!.mkdirs()
        attachment.writeText("a,b")
        val guest = "/home/agora/attachments/example.csv"
        assertEquals(attachment.canonicalFile, manager.resolveHostFile(guest)?.canonicalFile)
        assertEquals("a,b", manager.fileRead(guest).content)
        assertTrue(manager.selectDistribution(SandboxDistribution.DEBIAN))
        assertEquals("a,b", manager.fileRead(guest).content)
        assertTrue(runCatching { manager.resolveHostFile("/home/agora/../private") }.isFailure)
    }

    @Test
    fun playComposerFollowsSandboxAndAttachmentModeSettings() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val factory = ProotSandboxManagerFactory(context) { mockk(relaxed = true) }
        val manager = factory.create()
        var enabled = false
        var mode = Constants.ATTACHMENT_MODE_SANDBOX_LINK
        val composer = ChatComposerState(
            context, mockk(relaxed = true), this,
            sandboxEnabled = { enabled && manager.isAvailableSync() },
            isSandboxFlavor = factory.isAvailable(), attachmentMode = { mode },
        )
        assertFalse(composer.acceptsLocalSandboxAttachments())
        enabled = true
        assertFalse(composer.acceptsLocalSandboxAttachments())
        val root = File(context.filesDir, "${manager.distribution.value.id}-rootfs")
        fun installFile(name: String) {
            val file = File(root, name)
            file.parentFile!!.mkdirs()
            file.writeText("fixture")
        }
        installFile("bin/sh")
        assertFalse(composer.acceptsLocalSandboxAttachments())
        installFile("lib/ld-musl-aarch64.so.1")
        assertTrue(composer.acceptsLocalSandboxAttachments())
        mode = Constants.ATTACHMENT_MODE_INLINE
        assertFalse(composer.acceptsLocalSandboxAttachments())
    }

    @Test
    fun oldMountSettingCannotEnableSharedStorage() = runTest {
        val application = RuntimeEnvironment.getApplication()
        // The process-wide dataStore delegate may still point to another Robolectric application's files.
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
                temporaryFolder.root.resolve("settings.preferences_pb")
            }
            store.edit { it[SANDBOX_SHARED_STORAGE_ENABLED] = true }
            val tools = ToolsPreferences(store, Json { ignoreUnknownKeys = true })
            assertFalse(tools.sharedStorage.first())
            assertFalse(SandboxSharedStorageAccess.isGranted(application))
            assertTrue(SandboxSharedStorageAccess.settingsIntent(application) == null)
            assertTrue(SandboxSharedStorageAccess.legacyPermissions.isEmpty())
            tools.saveSharedStorage(false)
            assertTrue(store.data.first()[SANDBOX_SHARED_STORAGE_ENABLED] == true)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    @Config(sdk = [29])
    fun oldRuntimeGrantsCannotEnableSharedStorage() {
        val application = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(application).grantPermissions(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
        assertFalse(SandboxSharedStorageAccess.isGranted(application))
        assertTrue(SandboxSharedStorageAccess.legacyPermissions.isEmpty())
    }

    @Test
    fun mergedPlayManifestExcludesSharedStorageAndPhoneUse() {
        val application = RuntimeEnvironment.getApplication()
        @Suppress("DEPRECATION")
        val info = application.packageManager.getPackageInfo(application.packageName, PackageManager.GET_PERMISSIONS)
        val permissions = info.requestedPermissions.orEmpty().toSet()

        assertTrue(Manifest.permission.INTERNET in permissions)
        assertFalse(Manifest.permission.MANAGE_EXTERNAL_STORAGE in permissions)
        assertFalse(Manifest.permission.READ_EXTERNAL_STORAGE in permissions)
        assertFalse(Manifest.permission.WRITE_EXTERNAL_STORAGE in permissions)
        assertFalse(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS in permissions)
        assertFalse(Manifest.permission.SYSTEM_ALERT_WINDOW in permissions)
    }
}
