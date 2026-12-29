package com.newoether.agora.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingSettingsArchiveTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val local = EmbeddingModelConfig(
        id = "local", name = "Local", type = EmbeddingModelType.LOCAL,
        localFilePath = "/device/models/local.gguf",
    )
    private val remote = EmbeddingModelConfig(
        id = "remote", name = "Remote", type = EmbeddingModelType.REMOTE,
        remoteApiKey = "device-secret", remoteModelName = "embedding-v1",
    )
    private val incoming = EmbeddingModelConfig(
        id = "incoming", name = "Imported", type = EmbeddingModelType.REMOTE,
        remoteModelName = "embedding-v2",
    )

    /** Commit an independent edit exactly before the archive's first search transaction. */
    private fun beforeSearchWrite(
        manager: SettingsManager,
        before: suspend (DataStore<Preferences>) -> Unit,
    ): SettingsManager {
        val disk = manager.context.dataStore
        val intercept = object : DataStore<Preferences> by disk {
            var entered = false
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                if (!entered) {
                    entered = true
                    before(disk)
                }
                return disk.updateData(transform)
            }
        }
        val intercepted = SearchPreferences(intercept, json) { manager.context.filesDir }
        return spyk(manager).also { interceptedManager ->
            every { interceptedManager.search } returns intercepted
        }
    }

    @Test fun mergeKeepsConcurrentLocalModelAndItsActiveSelection() = runTest {
        withSettings { manager ->
            val raced = beforeSearchWrite(manager) { disk ->
                disk.edit {
                    it[EMBEDDING_MODELS_JSON] = json.encodeToJsonElement(listOf(local)).toString()
                    it[ACTIVE_EMBEDDING_MODEL_ID] = local.id
                }
            }
            restore(raced, archive(), false)
            assertEquals(listOf(local, incoming), manager.search.embeddingModels.first())
            assertEquals(local.id, manager.search.embeddingCatalog.first().activeId)
        }
    }

    @Test fun secretsOnlyRecheckTheEndpointInsideTheWrite() = runTest {
        withSettings { manager ->
            val replacement = remote.copy(remoteBaseUrl = "https://gateway.invalid/replaced")
            val disk = manager.context.dataStore
            disk.edit { it[EMBEDDING_MODELS_JSON] = json.encodeToJsonElement(listOf(remote)).toString() }
            val raced = beforeSearchWrite(manager) { current ->
                current.edit { it[EMBEDDING_MODELS_JSON] = json.encodeToJsonElement(listOf(replacement)).toString() }
            }
            val warnings = NativeBackupSecretsPolicy.restore(
                NativeBackupSecrets(embeddingApiKeys = mapOf(remote.id to "synthetic")),
                raced, false, JsonObject(mapOf("remoteEmbeddingModels" to json.encodeToJsonElement(listOf(remote)))),
            )
            assertEquals(replacement, manager.search.embeddingModels.first().single())
            assertTrue(warnings.any { "ignored 1 embedding" in it })
        }
    }

    @Test fun secretRestoreCannotApplyTheArchivedSelectionOrChangeSearchMethods() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(local.id)
            manager.search.embeddings.saveManualSearchMethod("custom")
            val settings = JsonObject(mapOf(
                "remoteEmbeddingModels" to json.encodeToJsonElement(listOf(remote, incoming)),
                "activeRemoteEmbeddingModelId" to JsonPrimitive(remote.id),
                "manualSearchMethod" to JsonPrimitive("rag"),
            ))
            NativeBackupSecretsPolicy.restore(
                NativeBackupSecrets(embeddingApiKeys = mapOf(remote.id to "restored")),
                manager, false, settings,
            )
            val snapshot = manager.search.embeddingCatalog.first()
            assertEquals(local, snapshot.active)
            assertEquals(listOf(local, remote.copy(remoteApiKey = "restored")), snapshot.models)
            assertEquals("custom", manager.search.manualSearchMethod.first())
        }
    }

    @Test fun importedRemoteIdCannotShadowALocalModelOrItsFile() = runTest {
        withSettings { manager ->
            val existing = local.copy(id = incoming.id)
            manager.context.dataStore.edit {
                it[EMBEDDING_MODELS_JSON] = json.encodeToJsonElement(listOf(existing)).toString()
                it[ACTIVE_EMBEDDING_MODEL_ID] = existing.id
            }
            restore(manager, archive(), true)
            assertEquals(listOf(existing), manager.search.embeddingModels.first())
            assertEquals(existing.id, manager.search.embeddingCatalog.first().activeId)
        }
    }

    @Test
    fun mergeWithoutActiveFieldKeepsSurvivingRemoteSelection() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(remote.id)
            restore(manager, archive(), replace = false)
            assertEquals(remote.id, manager.search.embeddingCatalog.first().activeId)
            assertEquals(listOf(local, remote, incoming), manager.search.embeddingModels.first())
            restore(manager, archive("activeRemoteEmbeddingModelId" to JsonPrimitive(incoming.id)), false)
            assertEquals(incoming.id, manager.search.embeddingCatalog.first().activeId)
            restore(manager, archive("activeRemoteEmbeddingModelId" to JsonNull), false)
            assertEquals("", manager.search.embeddingCatalog.first().activeId)
        }
    }

    @Test
    fun mergeAppliesActiveOnlyFieldsWithoutReplacingTheModelList() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(local.id)
            restore(manager, JsonObject(mapOf("activeRemoteEmbeddingModelId" to JsonPrimitive(remote.id))), false)
            assertEquals(remote.id, manager.search.embeddingCatalog.first().activeId)
            restore(manager, JsonObject(mapOf("activeRemoteEmbeddingModelId" to JsonNull)), false)
            assertEquals("", manager.search.embeddingCatalog.first().activeId)
            restore(manager, JsonObject(mapOf("activeEmbeddingModelId" to JsonPrimitive(remote.id))), false)
            assertEquals(remote.id, manager.search.embeddingCatalog.first().activeId)
            assertEquals(listOf(local, remote), manager.search.embeddingModels.first())
        }
    }

    @Test
    fun explicitAndLegacyActiveReferencesSelectOnlySurvivingRemoteModels() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(remote.id)
            restore(manager, archive("activeEmbeddingModelId" to JsonPrimitive(incoming.id)), false)
            assertEquals(incoming.id, manager.search.embeddingCatalog.first().activeId)
            restore(manager, archive("activeRemoteEmbeddingModelId" to JsonPrimitive("missing")), false)
            assertEquals("", manager.search.embeddingCatalog.first().activeId)
            restore(manager, archive("activeEmbeddingModelId" to JsonPrimitive(local.id)), false)
            assertEquals("", manager.search.embeddingCatalog.first().activeId)
        }
    }

    @Test
    fun replaceWithoutActiveReferenceClearsRemoteSelectionButPreservesLocalRecords() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(remote.id)
            restore(manager, archive(), replace = true)
            assertEquals("", manager.search.embeddingCatalog.first().activeId)
            assertEquals(listOf(local, incoming), manager.search.embeddingModels.first())
        }
    }

    @Test
    fun replaceSelectsImportedRemoteButDoesNotTrustStructuralCredentialsOrPaths() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(local.id)
            val imported = remote.copy(name = "Updated", remoteModelName = "new-model",
                remoteApiKey = "archive-secret", localFilePath = "/archive/hostile.gguf")
            val archive = JsonObject(mapOf(
                "remoteEmbeddingModels" to json.encodeToJsonElement(listOf(imported)),
                "activeRemoteEmbeddingModelId" to JsonPrimitive(remote.id),
            ))
            restore(manager, archive, replace = true)
            assertEquals(remote.id, manager.search.embeddingCatalog.first().activeId)
            assertEquals(listOf(local, imported.copy(remoteApiKey = remote.remoteApiKey, localFilePath = "")),
                manager.search.embeddingModels.first())
        }
    }

    @Test
    fun localActiveSelectionSurvivesMergeReplaceAndExplicitRemoteClear() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote))
            manager.seedActive(local.id)
            restore(manager, archive(), replace = false)
            assertEquals(local.id, manager.search.embeddingCatalog.first().activeId)
            restore(manager, archive(), replace = true)
            assertEquals(local.id, manager.search.embeddingCatalog.first().activeId)
            restore(manager, archive("activeRemoteEmbeddingModelId" to JsonNull), true)
            assertEquals(local.id, manager.search.embeddingCatalog.first().activeId)
            assertTrue(manager.search.embeddingModels.first().contains(local))
        }
    }

    @Test
    fun structuralExportExcludesLocalPathsSecretsAndConversationMetadata() = runTest {
        withSettings { manager ->
            manager.seedModels(listOf(local, remote.copy(localFilePath = "/device/stale.gguf")))
            manager.seedActive(local.id)
            val exported = PortableSettingsArchive.toJsonObject(manager, false)
            assertEquals(JsonNull, exported["activeRemoteEmbeddingModelId"])
            val models = json.decodeFromJsonElement<List<EmbeddingModelConfig>>(
                exported.getValue("remoteEmbeddingModels"),
            )
            assertEquals(listOf(remote.copy(remoteApiKey = "", localFilePath = "")), models)
            assertFalse(exported.toString().contains("/device/"))
            assertFalse(exported.toString().contains("device-secret"))
            assertFalse(exported.containsKey("todoJson"))
            assertFalse(exported.containsKey("parentConversationId"))
            assertFalse(exported.containsKey("subagentResultJson"))
            assertFalse(exported.containsKey("sourceJson"))
        }
    }

    private fun archive(vararg active: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(
        mapOf("remoteEmbeddingModels" to json.encodeToJsonElement(listOf(incoming))) + active,
    )

    private suspend fun restore(manager: SettingsManager, archive: JsonObject, replace: Boolean) {
        PortableSettingsArchive.restoreFromJsonObject(archive, manager, replace, false, null) { it }
    }

    private suspend fun SettingsManager.seedModels(models: List<EmbeddingModelConfig>) {
        context.dataStore.edit { it[EMBEDDING_MODELS_JSON] = json.encodeToJsonElement(models).toString() }
    }

    private suspend fun SettingsManager.seedActive(id: String) {
        context.dataStore.edit { it[ACTIVE_EMBEDDING_MODEL_ID] = id }
    }

    private suspend fun withSettings(block: suspend (SettingsManager) -> Unit) {
        val directory = Files.createTempDirectory("agora-embedding-archive").toFile()
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns directory
        val movesClass = "androidx.datastore.core.FileMoves_androidKt"
        val atomicMove = Class.forName(movesClass)
            .getDeclaredMethod("atomicMoveTo", File::class.java, File::class.java)
        mockkStatic(movesClass)
        every { atomicMove.invoke(null, any<File>(), any<File>()) } answers {
            Files.move(firstArg<File>().toPath(), secondArg<File>().toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        }
        mockkObject(SecretCrypto)
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>() }
        try {
            block(SettingsManager(context))
        } finally {
            unmockkObject(SecretCrypto)
            unmockkStatic(movesClass)
            directory.deleteRecursively()
        }
    }

    @Test fun sameIdWithADifferentEndpointCannotInheritTheLocalCredential() = runTest {
        withSettings { manager ->
            val existing = remote.copy(remoteBaseUrl = "https://gateway.invalid/team-one")
            for (replace in listOf(false, true)) {
                for (target in listOf("https://gateway.invalid/team-two", "https://other.invalid/team-one")) {
                    manager.seedModels(listOf(existing))
                    val changed = existing.copy(remoteBaseUrl = target, remoteApiKey = "untrusted")
                    val archive = JsonObject(mapOf("remoteEmbeddingModels" to json.encodeToJsonElement(listOf(changed))))
                    val warnings = PortableSettingsArchive.restoreFromJsonObject(archive, manager, replace, false, null) { it }
                    assertTrue(warnings.any { "ignored 1 embedding" in it })
                    assertEquals(changed.copy(remoteApiKey = ""), manager.search.embeddingModels.first().single())
                }
            }
        }
    }

    @Test fun archiveSecretsBindToTheExportedEndpointWhileKeysOnlyStillUseUniqueRemoteIds() = runTest {
        withSettings { manager ->
            val snapshot = listOf(remote.copy(remoteBaseUrl = "https://gateway.invalid/one"))
            val structural = PortableSettingsArchive.toJsonObject(manager, false, EmbeddingCatalog(snapshot, remote.id))
            val replacement = remote.copy(remoteBaseUrl = "https://gateway.invalid/two", remoteApiKey = "changed")
            manager.seedModels(listOf(replacement))
            val secrets = NativeBackupSecretsPolicy.capture(manager, snapshot)
            assertEquals(mapOf(remote.id to "device-secret"), secrets.embeddingApiKeys)
            assertEquals(JsonPrimitive(remote.id), structural["activeRemoteEmbeddingModelId"])
            val warnings = NativeBackupSecretsPolicy.restore(secrets, manager, false, structural)
            assertTrue(warnings.any { "ignored 1 embedding" in it })
            assertEquals(replacement, manager.search.embeddingModels.first().single())

            NativeBackupSecretsPolicy.restore(secrets, manager, false)
            assertEquals("device-secret", manager.search.embeddingModels.first().single().remoteApiKey)
            manager.seedModels(listOf(snapshot.single().copy(remoteApiKey = "", remoteBaseUrl = "https://gateway.invalid/one/")))
            NativeBackupSecretsPolicy.restore(secrets, manager, false, structural)
            assertEquals("device-secret", manager.search.embeddingModels.first().single().remoteApiKey)

            manager.seedModels(listOf(replacement, local.copy(id = replacement.id)))
            assertTrue(NativeBackupSecretsPolicy.capture(manager).embeddingApiKeys.isEmpty())
            val ambiguous = NativeBackupSecretsPolicy.restore(secrets, manager, false)
            assertTrue(ambiguous.any { "ignored 1 embedding" in it })
            assertEquals("changed", manager.search.embeddingModels.first().first().remoteApiKey)
        }
    }
}
