package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.UUID

class LocalModelCatalogTest {
    @get:Rule val temporary = TemporaryFolder()

    private inner class Fixture(scope: CoroutineScope) {
        val files = temporary.newFolder("private")
        val data = PreferenceDataStoreFactory.create(
            scope = scope,
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                temporary.root.resolve("settings.preferences_pb").absolutePath.toPath()
            },
        )
        val local = LocalModelCatalog(data, Json) { files }
        val models = SettingsModelPreferenceStore(data, Json)
    }

    private fun file(root: File, prefix: String = "chat_model_") =
        root.resolve(prefix + UUID.randomUUID() + ".gguf").apply { writeText("GGUF") }

    private val one = LocalChatModelConfig(modelId = "one", alias = "First")
    private val two = LocalChatModelConfig(modelId = "two", alias = "Second")

    @Test fun overlappingEditsCannotLoseModelsAndCannotOverwriteOtherProviders() = runTest {
        val f = Fixture(backgroundScope)
        f.models.restoreSelection(replace = true, enabled = setOf("Cloud:saved"))
        f.models.restoreSelection(replace = true, selected = "Cloud:saved")
        f.data.seedCatalog("Cloud", listOf("Cloud:saved"))
        f.models.restoreSelection(replace = true, aliases = mapOf("Cloud:saved" to "External"))
        val results = listOf(one, two).map { async { f.local.add(it) } }.awaitAll()
        assertTrue(results.all { it == LocalModelResult.SAVED })
        assertEquals(setOf(one, two), f.local.models.first().toSet())
        assertEquals(setOf("Local:one", "Local:two", "Cloud:saved"), f.models.enabledModels.first())
        assertEquals("Cloud:saved", f.models.selectedModel.first())
        assertEquals(listOf("Cloud:saved"), f.models.availableModels.first()["Cloud"])
        assertEquals(setOf("Local:one", "Local:two"), f.models.availableModels.first()["Local"]?.toSet())
        assertEquals(mapOf("Cloud:saved" to "External", "Local:one" to "First", "Local:two" to "Second"),
            f.models.modelAliases.first())
    }

    @Test fun recommendedAdditionChoosesSuffixInsideTheSameTransactionAsDuplicateDetection() = runTest {
        val f = Fixture(backgroundScope)
        val second = two.copy(modelId = one.modelId)
        assertEquals(LocalModelResult.SAVED, f.local.add(one))
        assertEquals(LocalModelResult.DUPLICATE, f.local.add(second))
        assertEquals(LocalModelResult.SAVED, f.local.add(second, recommended = true))
        assertEquals(LocalModelResult.STALE, f.local.add(one, recommended = true))
        assertEquals(listOf("one", "one-2"), f.local.models.first().map { it.modelId })
    }

    @Test fun renameMovesBoundSelectionsAndAStaleRemovalCannotAffectANewerRecord() = runTest {
        val f = Fixture(backgroundScope)
        val model = one.copy(localFilePath = file(f.files).path)
        f.local.add(model)
        f.local.add(two)
        f.models.restoreSelection(replace = true, selected = "Local:one")
        f.models.addSubagentModels(setOf("Local:one"))
        f.models.saveSubagentRecommendedModel("Local:one")
        f.data.edit { it[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = setOf("Local:one") }
        f.local.markToolIncapable(model)
        val changed = model.copy(modelId = "new", alias = "New")
        assertEquals(LocalModelResult.SAVED, f.local.update(model, changed))
        val snapshot = f.data.data.first()
        assertEquals(setOf("Local:new"), snapshot[IMAGE_TRANSCRIPTION_ENABLED_MODELS])
        assertEquals(setOf("new"), snapshot[LOCAL_TOOL_INCAPABLE_MODELS])
        assertEquals("Local:new", snapshot[SUBAGENT_RECOMMENDED_MODEL])
        assertEquals("Local:new", snapshot[SELECTED_MODEL])
        assertEquals(LocalModelResult.STALE, f.local.remove(model))
        assertEquals(LocalModelResult.STALE, f.local.update(model, model.copy(alias = "Stale")))
        f.local.markToolIncapable(model)
        assertEquals(snapshot, f.data.data.first())
        assertTrue(File(model.localFilePath).exists())
        assertEquals(LocalModelResult.SAVED, f.local.remove(changed))
        assertFalse(File(model.localFilePath).exists())
        assertEquals("Local:two", f.models.selectedModel.first())
        assertTrue(f.models.modelAliases.first().keys.none { it == "Local:new" || it == "Local:one" })
    }

    @Test fun startupRepairsTheDurableListOnceAndAliasOnlyEditsPreserveItsEncoding() = runTest {
        val f = Fixture(backgroundScope)
        f.models.restoreSelection(replace = true, aliases = mapOf("Local:old" to "Legacy", "Other:name" to "Remote"))
        f.data.edit { it[LOCAL_CHAT_MODELS_JSON] = Json.encodeToString(listOf(one)) }
        f.local.reconcile()
        assertEquals(listOf("Local:one"), f.models.availableModels.first()["Local"])
        assertEquals("First", f.models.modelAliases.first()["Local:one"])
        val raw = """{ "Local" : [ "Local:one" ] }"""
        f.data.edit { it[AVAILABLE_MODELS_JSON] = raw }
        f.local.update(one, one.copy(alias = "Changed"))
        f.local.reconcile()
        assertEquals(raw, f.data.data.first()[AVAILABLE_MODELS_JSON])
        assertEquals(mapOf("Local:old" to "Legacy", "Other:name" to "Remote", "Local:one" to "Changed"),
            f.models.modelAliases.first())
    }

    @Test fun noFileIsRemovedIfDurableCommitFailsAfterPreparingTheChange() = runTest {
        val f = Fixture(backgroundScope)
        val previous = file(f.files)
        val model = one.copy(localFilePath = previous.path)
        f.local.add(model)
        val failing = object : DataStore<Preferences> by f.data {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                transform(data.first())
                throw IOException("disk failure")
            }
        }
        assertEquals(LocalModelResult.FAILED, LocalModelCatalog(failing, Json) { f.files }.remove(model))
        assertTrue(previous.exists())
        assertEquals(listOf(model), f.local.models.first())
    }

    @Test fun sharedFilesAndFilesOutsideTheOwnedNamespaceSurvive() = runTest {
        val f = Fixture(backgroundScope)
        val shared = file(f.files)
        val projector = file(f.files, "mmproj_v1_" + "a".repeat(64) + "_")
        val external = file(temporary.root)
        val arbitrary = f.files.resolve("unmanaged.gguf").apply { writeText("GGUF") }
        val first = one.copy(localFilePath = shared.path, mmprojPath = projector.path)
        val second = two.copy(localFilePath = shared.path, mmprojPath = external.path)
        f.local.add(first)
        f.local.add(second)
        f.local.remove(first)
        assertTrue(shared.exists())
        assertFalse(projector.exists())
        val embedding = EmbeddingModelConfig(name = "shared", type = EmbeddingModelType.LOCAL, localFilePath = shared.path)
        f.data.edit { it[EMBEDDING_MODELS_JSON] = Json.encodeToString(listOf(embedding)) }
        val next = second.copy(mmprojPath = arbitrary.path)
        f.local.update(second, next)
        f.local.remove(next)
        assertTrue(shared.exists())
        assertTrue(arbitrary.exists())
        assertTrue(external.exists())
    }

    @Test fun damagedCatalogCannotBeReplacedByAnEmptyProjection() = runTest {
        val f = Fixture(backgroundScope)
        f.data.edit { it[LOCAL_CHAT_MODELS_JSON] = "[" }
        val before = f.data.data.first()
        assertTrue(f.local.models.first().isEmpty())
        f.local.reconcile()
        assertEquals(LocalModelResult.FAILED, f.local.add(one))
        assertEquals(before, f.data.data.first())
    }
}
