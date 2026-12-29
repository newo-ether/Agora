package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.speech.SpeechCloudPresets
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SpeechRecognitionPortableSettingsTest {
    private val cloud = SpeechRecognitionConfig(
        id = "cloud",
        name = "OpenAI",
        type = SpeechEngineType.CLOUD,
        presetId = "openai",
        baseUrl = "https://api.openai.com/v1",
        model = "gpt-transcribe",
        apiKey = "sk-cloud",
    )
    private val system = SpeechRecognitionConfig(id = "system", name = "System", type = SpeechEngineType.SYSTEM)
    private val local = SpeechRecognitionConfig(id = "local", name = "SenseVoice", type = SpeechEngineType.LOCAL)

    private suspend fun DataStore<Preferences>.seed(configs: List<SpeechRecognitionConfig>, active: String) {
        edit {
            it[SPEECH_RECOGNITION_CONFIGS_JSON] = Json.encodeToString(configs)
            it[SPEECH_RECOGNITION_ACTIVE_ID] = active
        }
    }

    private fun withStore(block: suspend (SpeechRecognitionSettingsStore, DataStore<Preferences>) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("agora-speech-settings").toFile()
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(job + Dispatchers.IO),
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                directory.resolve("settings.preferences_pb").absolutePath.toPath()
            },
        )
        mockkObject(SecretCrypto)
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>() }
        try {
            block(SpeechRecognitionSettingsStore(dataStore), dataStore)
        } finally {
            unmockkObject(SecretCrypto)
            job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    @Test
    fun saveActivatesFirstAndDeleteFallsBack() = withStore { store, _ ->
        store.profiles.save(null, cloud.copy(baseUrl = "https://api.openai.com/v1/ "))
        store.profiles.save(null, system)
        var settings = store.snapshot()
        assertEquals("cloud", settings.activeId)
        assertEquals("https://api.openai.com/v1", settings.configs.first().baseUrl)
        store.profiles.save(system, system.copy(name = "Renamed"))
        assertEquals(listOf("OpenAI", "Renamed"), store.snapshot().configs.map { it.name })
        store.profiles.remove(cloud)
        settings = store.snapshot()
        assertEquals("system", settings.activeId)
        assertFalse(settings.usable)
        store.setEnabled(true)
        assertTrue(store.snapshot().usable)
    }

    @Test
    fun exportDropsKeysAndLocalConfigs() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, local, system), "local")
        store.setEnabled(true)
        val exported = SpeechRecognitionPortableSettings.export(store.snapshot())
        assertEquals(JsonPrimitive(true), exported[SpeechRecognitionPortableSettings.ENABLED_KEY])
        val configs = exported[SpeechRecognitionPortableSettings.CONFIGS_KEY]!!.jsonArray
        assertEquals(listOf("cloud", "system"), configs.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertTrue(configs.none { (it.jsonObject["apiKey"]?.jsonPrimitive?.content).orEmpty().isNotEmpty() })
        // The active LOCAL entry is not portable, so no active id travels.
        assertEquals(JsonNull, exported[SpeechRecognitionPortableSettings.ACTIVE_KEY])
    }

    @Test
    fun replaceRestoreKeepsLocalAndSameIdKeys() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, local), "cloud")
        val imported = JsonObject(
            mapOf(
                SpeechRecognitionPortableSettings.ENABLED_KEY to JsonPrimitive(true),
                SpeechRecognitionPortableSettings.CONFIGS_KEY to JsonArray(
                    listOf(
                        portable(cloud.copy(name = "Imported", apiKey = "leaked")),
                        portable(local.copy(id = "foreign-local")),
                    ),
                ),
                SpeechRecognitionPortableSettings.ACTIVE_KEY to JsonPrimitive("cloud"),
            ),
        )
        store.restore(imported, replace = true)
        val restored = store.snapshot()
        assertTrue(restored.enabled)
        assertEquals(listOf("local", "cloud"), restored.configs.map { it.id })
        val restoredCloud = restored.configs.first { it.id == "cloud" }
        assertEquals("Imported", restoredCloud.name)
        assertEquals("sk-cloud", restoredCloud.apiKey)
        assertEquals("cloud", restored.activeId)
    }

    @Test
    fun mergeRestoreKeepsExistingEntries() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, system), "system")
        val imported = JsonObject(
            mapOf(
                SpeechRecognitionPortableSettings.CONFIGS_KEY to JsonArray(
                    listOf(portable(SpeechRecognitionConfig(id = "new", name = "Groq", type = SpeechEngineType.CLOUD))),
                ),
                SpeechRecognitionPortableSettings.ACTIVE_KEY to JsonPrimitive("missing"),
            ),
        )
        store.restore(imported, replace = false)
        val restored = store.snapshot()
        assertEquals(listOf("cloud", "system", "new"), restored.configs.map { it.id })
        assertEquals("system", restored.activeId)
        assertFalse(restored.enabled)
    }

    @Test
    fun clearWithoutLocalRemovesEverything() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud), "cloud")
        store.setEnabled(true)
        store.restore(JsonObject(emptyMap()), replace = true)
        val settings = store.snapshot()
        assertTrue(settings.configs.isEmpty())
        assertEquals("", settings.activeId)
        assertFalse(settings.enabled)
    }

    @Test
    fun secretsRoundTripAndCountOrphans() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, system), "cloud")
        assertEquals(mapOf("cloud" to "sk-cloud"), store.snapshot().configs.cloudKeys())

        dataStore.seed(listOf(cloud.copy(apiKey = "old"), system.copy(apiKey = "stale")), "cloud")
        val warnings = mutableListOf<String>()
        store.restore(
            null, null, SpeechKeys(mapOf("cloud" to "sk-new", "gone" to "x"), replace = true), warnings,
        )
        assertTrue(warnings.single().contains("ignored 1"))
        val configs = store.snapshot().configs.associateBy { it.id }
        assertEquals("sk-new", configs.getValue("cloud").apiKey)
        assertEquals("", configs.getValue("system").apiKey)

        dataStore.seed(listOf(cloud.copy(apiKey = "keep"), system.copy(apiKey = "keep2")), "cloud")
        store.restore(null, null, SpeechKeys(mapOf("cloud" to "sk-merge"), false))
        val merged = store.snapshot().configs.associateBy { it.id }
        assertEquals("sk-merge", merged.getValue("cloud").apiKey)
        assertEquals("keep2", merged.getValue("system").apiKey)
    }

    @Test
    fun qwenUsesInternationalPresetAndOnlyMigratesItsLegacyDefault() {
        val international = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"
        assertEquals(international, SpeechCloudPresets.byId("qwen").baseUrl)
        val legacy = cloud.copy(presetId = "qwen", protocol = SpeechProtocols.DASHSCOPE,
            baseUrl = " https://dashscope.aliyuncs.com/compatible-mode/v1/ ")
        assertEquals(international, normalizeSpeechConfig(legacy).baseUrl)
        val custom = legacy.copy(baseUrl = "https://example.test/dashscope/v1")
        assertEquals(custom.baseUrl, normalizeSpeechConfig(custom).baseUrl)
        val nonQwen = legacy.copy(presetId = "custom")
        assertEquals("https://dashscope.aliyuncs.com/compatible-mode/v1", normalizeSpeechConfig(nonQwen).baseUrl)
    }

    @Test
    fun inputDevicePersistsExportsRestoresAndClears() = withStore { store, _ ->
        assertEquals(SpeechInputDevices.AUTO, store.snapshot().inputDevice)
        store.setInputDevice(SpeechInputDevices.HEADSET)
        assertEquals(SpeechInputDevices.HEADSET, store.snapshot().inputDevice)
        store.setInputDevice("unknown-value")
        assertEquals(SpeechInputDevices.AUTO, store.snapshot().inputDevice)

        store.setInputDevice(SpeechInputDevices.BUILTIN)
        val exported = SpeechRecognitionPortableSettings.export(store.snapshot())
        assertEquals(
            JsonPrimitive(SpeechInputDevices.BUILTIN),
            exported[SpeechRecognitionPortableSettings.INPUT_DEVICE_KEY],
        )

        store.restore(JsonObject(emptyMap()), replace = true)
        assertEquals(SpeechInputDevices.AUTO, store.snapshot().inputDevice)

        val imported = JsonObject(
            mapOf(
                SpeechRecognitionPortableSettings.INPUT_DEVICE_KEY to JsonPrimitive(SpeechInputDevices.HEADSET),
            ),
        )
        store.restore(imported, replace = false)
        assertEquals(SpeechInputDevices.HEADSET, store.snapshot().inputDevice)
    }

    private fun portable(config: SpeechRecognitionConfig) = JsonObject(
        mapOf(
            "id" to JsonPrimitive(config.id),
            "name" to JsonPrimitive(config.name),
            "type" to JsonPrimitive(config.type.name),
            "apiKey" to JsonPrimitive(config.apiKey),
            "baseUrl" to JsonPrimitive(config.baseUrl),
        ),
    )
}
