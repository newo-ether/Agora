package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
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

class TextToSpeechPortableSettingsTest {
    private val cloud = TextToSpeechConfig(
        id = "cloud",
        name = "OpenAI TTS",
        type = SpeechEngineType.CLOUD,
        protocol = TtsProtocols.OPENAI,
        presetId = "openai",
        baseUrl = "https://api.openai.com/v1",
        model = "gpt-4o-mini-tts",
        apiKey = "sk-tts",
        voice = "marin",
        speed = 1.25f,
    )
    private val system = TextToSpeechConfig(id = "system", name = "System", type = SpeechEngineType.SYSTEM)
    private val local = TextToSpeechConfig(
        id = "local",
        name = "Kokoro v1.1-zh",
        type = SpeechEngineType.LOCAL,
        presetId = "kokoro-v1_1-zh-int8",
        voice = "3",
    )

    private suspend fun DataStore<Preferences>.seed(configs: List<TextToSpeechConfig>, active: String) {
        edit {
            it[TTS_CONFIGS_JSON] = Json.encodeToString(configs)
            it[TTS_ACTIVE_ID] = active
        }
    }

    private fun withStore(block: suspend (TextToSpeechSettingsStore, DataStore<Preferences>) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("agora-tts-settings").toFile()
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
            block(TextToSpeechSettingsStore(dataStore), dataStore)
        } finally {
            unmockkObject(SecretCrypto)
            job.cancelAndJoin()
            directory.deleteRecursively()
        }
    }

    private fun portable(config: TextToSpeechConfig) = Json.encodeToJsonElement(config)

    @Test
    fun saveNormalizesSpeedAndActivatesFirst() = withStore { store, _ ->
        store.profiles.save(null, cloud.copy(baseUrl = "https://api.openai.com/v1/ ", speed = 5.0f))
        store.profiles.save(null, system)
        var settings = store.snapshot()
        assertEquals("cloud", settings.activeId)
        assertEquals("https://api.openai.com/v1", settings.configs.first().baseUrl)
        assertEquals(2.0f, settings.configs.first().speed, 0.001f)
        store.profiles.remove(settings.configs.first())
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
        val exported = TextToSpeechPortableSettings.export(store.snapshot())
        assertEquals(JsonPrimitive(true), exported[TextToSpeechPortableSettings.ENABLED_KEY])
        val configs = exported[TextToSpeechPortableSettings.CONFIGS_KEY]!!.jsonArray
        assertEquals(listOf("cloud", "system"), configs.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertTrue(configs.none { (it.jsonObject["apiKey"]?.jsonPrimitive?.content).orEmpty().isNotEmpty() })
        assertEquals(JsonNull, exported[TextToSpeechPortableSettings.ACTIVE_KEY])
    }

    @Test
    fun replaceRestoreKeepsLocalAndSameIdKeys() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, local), "cloud")
        val imported = JsonObject(
            mapOf(
                TextToSpeechPortableSettings.ENABLED_KEY to JsonPrimitive(true),
                TextToSpeechPortableSettings.CONFIGS_KEY to JsonArray(
                    listOf(
                        portable(cloud.copy(name = "Imported", apiKey = "leaked")),
                        portable(local.copy(id = "foreign-local")),
                    ),
                ),
                TextToSpeechPortableSettings.ACTIVE_KEY to JsonPrimitive("cloud"),
            ),
        )
        store.restore(imported, replace = true)
        val restored = store.snapshot()
        assertTrue(restored.enabled)
        assertEquals(listOf("local", "cloud"), restored.configs.map { it.id })
        assertEquals("sk-tts", restored.configs.first { it.id == "cloud" }.apiKey)
        assertEquals("cloud", restored.activeId)
    }

    @Test
    fun captureAndRestoreSecretsRoundTrip() = withStore { store, dataStore ->
        dataStore.seed(listOf(cloud, system), "cloud")
        val secrets = store.snapshot().configs.cloudKeys()
        assertEquals(mapOf("cloud" to "sk-tts"), secrets)

        dataStore.seed(listOf(cloud.copy(apiKey = ""), system), "cloud")
        val warnings = mutableListOf<String>()
        store.restore(
            null, null, SpeechKeys(mapOf("cloud" to "sk-restored", "ghost" to "sk-ignored"), true), warnings,
        )
        assertTrue(warnings.single().contains("ignored 1"))
        assertEquals("sk-restored", store.snapshot().configs.first { it.id == "cloud" }.apiKey)
    }
}
