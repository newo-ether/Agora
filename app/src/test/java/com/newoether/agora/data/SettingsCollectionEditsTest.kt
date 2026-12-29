package com.newoether.agora.data

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.ImagesSettings
import com.newoether.agora.data.repository.McpSettings
import com.newoether.agora.data.repository.SettingsFlowPublication
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsCollectionEditsTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun storage(scope: CoroutineScope) = PreferenceDataStoreFactory.create(
        scope = scope,
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            temporary.root.resolve("settings.preferences_pb").absolutePath.toPath()
        },
    )

    @Before fun useFixtureEnvelope() {
        mockkObject(SecretCrypto)
        every { SecretCrypto.encrypt(any()) } answers { "fixture:" + firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>().removePrefix("fixture:") }
        every { SecretCrypto.isEncrypted(any()) } answers { firstArg<String>().startsWith("fixture:") }
    }

    @After fun restore() = unmockkObject(SecretCrypto)

    @Test fun transcriptionEditsMergeWithDiskBeforePublicationAndRespectClickOrder() = runTest {
        val store = ImagesPreferences(storage(backgroundScope))
        store.saveImageTranscriptionEnabledModels(setOf("older", "untouched"))
        val page = ImagesSettings(store, SettingsFlowPublication(backgroundScope), backgroundScope)
        assertTrue(page.imageTranscriptionEnabledModels.value.isEmpty())
        joinAll(
            page.addImageTranscriptionModels(setOf("one", "two")),
            page.removeImageTranscriptionModel("older"),
            page.removeImageTranscriptionModel("two"),
            page.addImageTranscriptionModels(setOf("three")),
        )
        assertEquals(setOf("untouched", "one", "three"), store.imageTranscriptionEnabledModels.first())
    }

    @Test fun separateServersSurviveRapidEditsAndStaleDraftsCannotReviveDisabledTools() = runTest {
        val store = McpPreferences(storage(backgroundScope), Json)
        val original = McpServerConfig(id = "old", headers = mapOf("Test" to "retained"))
        store.saveMcpServers(listOf(original))
        val page = McpSettings(store, SettingsFlowPublication(backgroundScope), backgroundScope)
        assertTrue(page.servers.value.isEmpty())
        val one = McpServerConfig(id = "one")
        val two = McpServerConfig(id = "two")
        val results = awaitAll(
            page.save(null, one), page.save(null, two),
            page.setEnabled(original, false), page.setEnabled(original, true), page.setEnabled(original, false),
        )
        assertTrue(results.all { it })
        val disabled = original.copy(enabled = false)
        assertFalse(page.save(original, original.copy(name = "stale")).await())
        assertFalse(page.remove(original).await())
        assertFalse(page.save(null, original).await())
        assertFalse(page.save(disabled, disabled.copy(id = "two")).await())
        assertEquals(listOf(disabled, one, two), store.mcpServers.first())
        val changed = disabled.copy(url = "https://example.invalid", disabledTools = setOf("file"))
        assertTrue(page.save(disabled, changed).await())
        assertFalse(page.setEnabled(disabled, true).await())
        assertTrue(page.remove(one).await())
        assertFalse(page.save(one, one.copy(name = "deleted")).await())
        assertEquals(listOf(changed, two), store.mcpServers.first())
    }

    @Test fun aFailedReadOrEncryptionNeverOverwritesTheStoredEnvelope() = runTest {
        val data = storage(backgroundScope)
        val store = McpPreferences(data, Json)
        val server = McpServerConfig(id = "server")
        store.saveMcpServers(listOf(server))
        val before = data.data.first()
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        assertFalse(store.remove(server))
        assertEquals(before, data.data.first())
        mockkObject(DebugLog)
        try {
            every { DebugLog.e(any(), any()) } returns Unit
            data.edit { it[MCP_SERVERS_JSON] = "fixture:malformed" }
            assertTrue(store.mcpServers.first().isEmpty())
            assertFalse(store.add(server))
            assertEquals("fixture:malformed", data.data.first()[MCP_SERVERS_JSON])
        } finally {
            unmockkObject(DebugLog)
        }
    }
}
