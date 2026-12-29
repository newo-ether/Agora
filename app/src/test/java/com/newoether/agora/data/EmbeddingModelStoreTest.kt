package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SearchSettings
import com.newoether.agora.data.repository.SettingsFlowPublication
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddingModelStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private val remote = EmbeddingModelConfig(
        id = "remote", name = "Remote", type = EmbeddingModelType.REMOTE,
        remoteBaseUrl = "https://provider.invalid/team", remoteApiKey = "synthetic",
    )

    private inner class Fixture(scope: CoroutineScope) {
        val files = temporary.newFolder()
        val data = PreferenceDataStoreFactory.create(
            scope = scope,
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                temporary.root.resolve("settings.preferences_pb").absolutePath.toPath()
            },
        )
        val preferences = SearchPreferences(data, json) { files }
        val store = preferences.embeddings

        fun local(root: File = files, prefix: String = "embedding_"): EmbeddingModelConfig {
            val file = root.resolve(prefix + UUID.randomUUID() + ".gguf").apply { writeText("GGUF") }
            return EmbeddingModelConfig(name = "Local", type = EmbeddingModelType.LOCAL, localFilePath = file.path)
        }
    }

    @Test fun concurrentEditsUseTheCommittedCatalogAndOnlyOneFirstModelIsActivated() = runTest {
        val f = Fixture(backgroundScope)
        val local = f.local()
        val edits = listOf(local, remote).map { async { checkNotNull(f.store.add(it)) } }.awaitAll()
        val first = edits.single { it.before.models.isEmpty() }
        val second = edits.single { it.before.models.size == 1 }
        assertEquals(first.after, second.before)
        assertEquals(first.after.models.single(), second.after.active)
        assertEquals(setOf(local, remote), second.after.models.toSet())
        assertEquals(second.after, f.store.current())
        assertNull(f.store.add(remote.copy(name = "duplicate")))
        val updated = listOf(local, remote).map { async { f.store.update(it, "Edited", 11, null) } }.awaitAll()
        assertTrue(updated.all { it != null })
        assertTrue(f.store.current().models.all { it.name == "Edited" && it.batchSize == 11 })
        assertEquals("synthetic", f.store.current().models.single { it.id == remote.id }.remoteApiKey)
    }

    @Test fun recommendedAdditionDoesNotSelectAndLateEmptyNotificationCannotClearNewMethods() = runTest {
        val f = Fixture(backgroundScope)
        val settings = SearchSettings(f.preferences, SettingsFlowPublication(backgroundScope))
        val local = f.local(prefix = recommendedGgufs.first { it.embedding }.prefix)
        val change = checkNotNull(settings.modelEdits.add(local))
        assertNull(change.after.active)
        f.store.saveManualSearchMethod("rag")
        f.store.saveModelSearchMethod("rag")
        settings.settleSearchMethodsWithoutEmbeddingModel()
        assertEquals("rag", f.preferences.manualSearchMethod.first())
        assertEquals("rag", f.preferences.modelSearchMethod.first())
        assertEquals(local, settings.modelEdits.select(local)?.after?.active)
        assertEquals(EmbeddingCatalog(), settings.modelEdits.remove(local)?.after)
        assertEquals("keyword", f.preferences.manualSearchMethod.first())
        // A delayed tap from before the deletion cannot restore a stale semantic selection.
        f.store.saveModelSearchMethod("rag")
        assertEquals("keyword", f.preferences.modelSearchMethod.first())
    }

    @Test fun combinedRestoreCommitsExactlyOnceAndRejectsCommandsFromPreviousBinding() = runTest {
        val f = Fixture(backgroundScope)
        f.store.add(remote)
        val local = f.local()
        f.store.add(local)
        val replacement = remote.copy(remoteBaseUrl = "https://provider.invalid/other", remoteApiKey = "structural")
        val request = EmbeddingImport(
            JsonObject(mapOf(
                "remoteEmbeddingModels" to json.encodeToJsonElement(listOf(replacement)),
                "activeEmbeddingModelId" to JsonPrimitive(remote.id),
                "manualSearchMethod" to JsonPrimitive("rag"),
            )),
            replace = true,
            legacySecrets = false,
            keys = EmbeddingKeys(mapOf(remote.id to "restored"), replace = false),
        )
        val commits = mutableListOf<Preferences>()
        val monitored = object : DataStore<Preferences> by f.data {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                f.data.updateData(transform).also { commits.add(it) }
        }
        val imported = checkNotNull(EmbeddingModelStore(monitored, json) { f.files }.restore(request, mutableListOf()))
        val expected = replacement.copy(remoteApiKey = "restored")
        assertEquals(EmbeddingCatalog(listOf(local, expected), remote.id), imported.after)
        assertEquals(1, commits.size)
        assertEquals("rag", commits.single()[MANUAL_SEARCH_METHOD])
        assertEquals(imported.after, f.store.current())
        assertNull(f.store.update(remote, "Stale", null, "stale-key"))
        assertNull(f.store.remove(remote))
        f.store.select(local)
        assertNull(f.store.select(remote))
        assertEquals(local, f.store.current().active)
        assertEquals(expected, f.store.remove(local)?.after?.active)
    }

    @Test fun storageFailureKeepsFileSelectionAndSearchPolicy() = runTest {
        val f = Fixture(backgroundScope)
        val local = f.local()
        f.store.add(local)
        f.store.saveManualSearchMethod("rag")
        val failing = object : DataStore<Preferences> by f.data {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                transform(data.first())
                throw IOException("disk full")
            }
        }
        val result = runCatching { EmbeddingModelStore(failing, json) { f.files }.remove(local) }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(local, f.store.current().active)
        assertEquals("rag", f.preferences.manualSearchMethod.first())
        assertEquals("GGUF", File(local.localFilePath).readText())
    }

    @Test fun fileRetirementHonorsSharedOwnershipAndGeneratedNames() = runTest {
        val f = Fixture(backgroundScope)
        suspend fun remove(local: EmbeddingModelConfig) {
            val removal = checkNotNull(f.store.remove(local))
            removal.retireRemovedFile()
        }
        val shared = f.local()
        val other = shared.copy(id = "other")
        f.store.add(shared)
        f.store.add(other)
        remove(shared)
        assertTrue(File(shared.localFilePath).isFile)
        val committed = checkNotNull(f.store.remove(other))
        val file = File(shared.localFilePath)
        assertTrue(file.exists())
        committed.retireRemovedFile()
        assertFalse(file.exists())
        file.writeText("replacement")
        committed.retireRemovedFile()
        assertEquals("replacement", file.readText())
        val chat = f.local()
        f.data.edit {
            it[LOCAL_CHAT_MODELS_JSON] = json.encodeToString(listOf(
                LocalChatModelConfig(modelId = "chat", alias = "Chat", mmprojPath = chat.localFilePath),
            ))
        }
        for (survivor in listOf(chat, f.local(temporary.root), f.local(prefix = "other_"))) {
            f.store.add(survivor)
            remove(survivor)
            assertTrue(File(survivor.localFilePath).isFile)
        }
    }

    @Test fun unreadableRecordsAreNeverReplacedWithTheEmptyProjection() = runTest {
        val f = Fixture(backgroundScope)
        f.data.edit {
            it[EMBEDDING_MODELS_JSON] = "corrupt"
            it[MODEL_SEARCH_METHOD] = "rag"
        }
        assertTrue(runCatching { f.store.add(remote) }.isFailure)
        f.store.settleIfEmpty()
        assertEquals("corrupt", f.data.data.first()[EMBEDDING_MODELS_JSON])
        assertEquals("rag", f.preferences.modelSearchMethod.first())
    }

    @Test fun preserveDeviceExtensionsOnKnownBindingsButNeverCopyThemToANewEndpoint() = runTest {
        val f = Fixture(backgroundScope)
        val local = f.local()
        val records = listOf(local, remote).map {
            JsonObject(json.encodeToJsonElement(it).jsonObject + ("future" to JsonPrimitive(42)))
        }
        f.data.edit { it[EMBEDDING_MODELS_JSON] = json.encodeToString(records) }
        suspend fun extensions() = json.parseToJsonElement(
            checkNotNull(f.data.data.first()[EMBEDDING_MODELS_JSON]),
        ).jsonArray.map { it.jsonObject["future"] }
        f.store.update(remote, "Edited", null, "")
        assertEquals(listOf(JsonPrimitive(42), JsonPrimitive(42)), extensions())
        assertEquals("", f.store.current().models.last().remoteApiKey)
        val incoming = remote.copy(remoteBaseUrl = "https://other.invalid/path")
        val request = EmbeddingImport(
            JsonObject(mapOf("remoteEmbeddingModels" to json.encodeToJsonElement(listOf(incoming)))),
            replace = true, legacySecrets = false,
        )
        f.store.restore(request, mutableListOf())
        assertEquals(listOf(JsonPrimitive(42), null), extensions())
        assertEquals("", f.store.current().models.last().remoteApiKey)
    }
}
