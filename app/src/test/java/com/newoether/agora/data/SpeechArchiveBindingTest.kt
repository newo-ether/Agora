package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.mockk.every
import io.mockk.spyk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.*
import org.junit.Test

class SpeechArchiveBindingTest {
    private val recognition = SpeechRecognitionConfig(
        id = "same", name = "Recognition", type = SpeechEngineType.CLOUD,
        baseUrl = "https://synthetic.invalid/team", apiKey = "input-local",
    )
    private val output = TextToSpeechConfig(
        id = "same", name = "Output", type = SpeechEngineType.CLOUD,
        baseUrl = "https://synthetic.invalid/team", apiKey = "output-local",
    )

    private fun archive(
        input: SpeechRecognitionConfig = recognition,
        tts: TextToSpeechConfig = output,
    ) = JsonObject(mapOf(
        "speechRecognitionConfigs" to Json.encodeToJsonElement(listOf(input)),
        "textToSpeechConfigs" to Json.encodeToJsonElement(listOf(tts)),
    ))

    private val changed = archive(
        recognition.copy(baseUrl = "https://synthetic.invalid/other"),
        output.copy(baseUrl = "https://different.invalid/team"),
    )

    @Test fun settingsMergeCannotRepointRecognitionKeyToAnotherPath() = runTest {
        withFileSettings { manager, _ ->
            manager.speechRecognition.profiles.save(null, recognition)
            PortableSettingsArchive.restoreFromJsonObject(changed, manager, false, false, null) { it }
            val active = checkNotNull(manager.speechRecognition.snapshot().active)
            assertTrue(active.apiKey.isEmpty() || active.baseUrl == recognition.baseUrl)
        }
    }

    @Test fun settingsReplaceCannotRepointSynthesisKeyToAnotherHost() = runTest {
        withFileSettings { manager, _ ->
            manager.textToSpeech.profiles.save(null, output)
            PortableSettingsArchive.restoreFromJsonObject(changed, manager, true, false, null) { it }
            val active = checkNotNull(manager.textToSpeech.snapshot().active)
            assertTrue(active.apiKey.isEmpty() || active.baseUrl == output.baseUrl)
        }
    }

    @Test fun secretOnlyMustMatchBothArchivedEndpoints() = runTest {
        withFileSettings { manager, _ ->
            manager.speechRecognition.profiles.save(null, recognition)
            manager.textToSpeech.profiles.save(null, output)
            val secrets = NativeBackupSecrets(
                speechRecognitionApiKeys = mapOf("same" to "imported-input"),
                textToSpeechApiKeys = mapOf("same" to "imported-output"),
            )
            val warnings = NativeBackupSecretsPolicy.restore(secrets, manager, false, archiveSettings = changed)
            assertTrue(manager.speechRecognition.snapshot().active == recognition)
            assertTrue(manager.textToSpeech.snapshot().active == output)
            assertTrue(warnings.none { "invalid/" in it || "imported-" in it })
        }
    }

    @Test fun concurrentLocalAdditionSurvivesTheFirstRecognitionRestoreWrite() = runTest {
        withFileSettings { manager, context ->
            val disk = context.dataStore
            val local = recognition.copy(id = "local", type = SpeechEngineType.LOCAL, apiKey = "")
            val intercept = object : DataStore<Preferences> by disk {
                var entered = false
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                    if (!entered) {
                        entered = true
                        manager.speechRecognition.profiles.save(null, local)
                    }
                    return disk.updateData(transform)
                }
            }
            val raced = spyk(manager)
            val intercepted = SpeechRecognitionSettingsStore(intercept)
            every { raced.speechRecognition } returns intercepted
            PortableSettingsArchive.restoreFromJsonObject(archive(), raced, false, false, null) { it }
            val current = manager.speechRecognition.snapshot()
            assertTrue(current.configs.contains(local))
            assertEquals(local.id, current.activeId)
        }
    }

    @Test fun unreadableSynthesisRecordsCannotBeOverwrittenByAnEmptyProjection() = runTest {
        withFileSettings { manager, context ->
            context.dataStore.edit { it[TTS_CONFIGS_JSON] = "unreadable" }
            runCatching { manager.textToSpeech.profiles.save(null, output) }
            val raw = context.dataStore.data.first()[TTS_CONFIGS_JSON]
            assertTrue(raw == "unreadable")
        }
    }
}
