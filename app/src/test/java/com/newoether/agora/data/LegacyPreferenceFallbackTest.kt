package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.ThinkingSoundMode.CHIME
import com.newoether.agora.data.ThinkingSoundMode.OFF
import com.newoether.agora.data.ThinkingSoundMode.SENTENCE
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyPreferenceFallbackTest {
    @get:Rule val storage = TemporaryFolder()

    @Test fun legacyVoiceSwitchesAreReadWithoutRewritingAndExplicitModeSurvivesReopen() = runTest {
        withFileSettings(storageDirectory = storage.root) { _, context ->
            val store = VoiceCallSettingsStore(context.dataStore)
            val cases = listOf(
                Triple(null, null, SENTENCE),
                Triple(null, false, OFF),
                Triple(null, true, SENTENCE),
                Triple(false, null, OFF),
                Triple(false, false, OFF),
                Triple(false, true, SENTENCE),
                Triple(true, null, CHIME),
                Triple(true, false, CHIME),
                Triple(true, true, SENTENCE),
            )
            for ((chime, filler, expected) in cases) {
                context.dataStore.edit { prefs ->
                    if (chime == null) prefs.remove(VOICE_CALL_THINKING_CHIME)
                    else prefs[VOICE_CALL_THINKING_CHIME] = chime
                    if (filler == null) prefs.remove(VOICE_CALL_THINKING_FILLER)
                    else prefs[VOICE_CALL_THINKING_FILLER] = filler
                }
                assertEquals("chime=$chime filler=$filler", expected, store.settings.first().thinkingSound)
                assertNull(context.dataStore.data.first()[VOICE_CALL_THINKING_SOUND])
            }
            context.dataStore.edit {
                it[VOICE_CALL_THINKING_SOUND] = "unknown"
                it[VOICE_CALL_THINKING_FILLER] = false
            }
            assertEquals(CHIME, store.settings.first().thinkingSound)
            store.setThinkingSound(OFF)
        }
        withFileSettings(storageDirectory = storage.root) { _, context ->
            val values = context.dataStore.data.first()
            assertEquals(true, values[VOICE_CALL_THINKING_CHIME])
            assertEquals(false, values[VOICE_CALL_THINKING_FILLER])
            assertEquals("OFF", values[VOICE_CALL_THINKING_SOUND])
            assertEquals(OFF, VoiceCallSettingsStore(context.dataStore).settings.first().thinkingSound)
        }
    }

    @Test fun oldWindowOnlyFillsMissingOrUnparseableBudgetAndResetClearsBothKeys() = runTest {
        withFileSettings(storageDirectory = storage.root) { manager, context ->
            val budget = manager.generation.maxContextWindow
            assertEquals(262_144, budget.first())
            for ((value, expected) in listOf("invalid" to 262_144, "1" to 4096, "100" to 102_400,
                "101" to 4096, "1048577" to 1_048_576, "32" to 32_768)) {
                context.dataStore.edit { it[MAX_CONTEXT_WINDOW] = value }
                assertEquals(value, expected, budget.first())
                assertNull(context.dataStore.data.first()[CONTEXT_TOKEN_BUDGET])
            }
            context.dataStore.edit { it[CONTEXT_TOKEN_BUDGET] = "invalid" }
            assertEquals(32_768, budget.first())
            // Zero parses successfully. It selects the default even with an old value of 32.
            context.dataStore.edit { it[CONTEXT_TOKEN_BUDGET] = "0" }
            assertEquals(262_144, budget.first())
            manager.generation.saveMaxContextWindow(64)
        }
        withFileSettings(storageDirectory = storage.root) { manager, context ->
            val values = context.dataStore.data.first()
            assertEquals("32", values[MAX_CONTEXT_WINDOW])
            assertEquals("65536", values[CONTEXT_TOKEN_BUDGET])
            assertEquals(65_536, manager.generation.maxContextWindow.first())
            context.dataStore.edit { clearPortableSettings(it) }
            val cleared = context.dataStore.data.first()
            assertNull(cleared[MAX_CONTEXT_WINDOW])
            assertNull(cleared[CONTEXT_TOKEN_BUDGET])
            assertEquals(262_144, manager.generation.maxContextWindow.first())
        }
    }
}
