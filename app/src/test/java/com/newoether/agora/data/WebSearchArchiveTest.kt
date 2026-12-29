package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.mockk.every
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class WebSearchArchiveTest {
    private suspend fun SettingsManager.restoreWebKeys(keys: Map<String, String>, replace: Boolean = false) =
        NativeBackupSecretsPolicy.restore(
            NativeBackupSecrets(webSearchApiKeys = keys), this, replace, bindingsHandledBySettings = true,
        )

    @Test fun mergeKeepsAnEditCommittedJustBeforeTheArchiveTransaction() = runTest {
        withFileSettings { manager, context ->
            val store = context.dataStore
            manager.webSearch.saveWebSearchApiKey("brave", "before")
            var injected = false
            val interleaved = object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                    if (!injected) {
                        injected = true
                        manager.webSearch.saveWebSearchApiKey("brave", "after")
                    }
                    return store.updateData(transform)
                }
            }
            every { context.dataStore } returns interleaved
            val importer = SettingsManager(context)
            assertTrue(importer.restoreWebKeys(mapOf("exa" to "imported")).isEmpty())
            assertTrue(injected)
            assertEquals(mapOf("brave" to "after", "exa" to "imported"),
                manager.webSearch.captureKeys())
        }
    }

    @Test fun emptyMergeAndSingleKeyEditsPreserveUnreadableData() = runTest {
        withFileSettings { manager, context ->
            val damaged = "{invalid-fixture"
            context.dataStore.edit { it[WEB_SEARCH_API_KEYS_JSON] = damaged }
            assertTrue(manager.restoreWebKeys(emptyMap()).isEmpty())
            assertEquals(damaged, context.dataStore.data.first()[WEB_SEARCH_API_KEYS_JSON])
            manager.webSearch.saveWebSearchApiKey("brave", "new")
            assertEquals(damaged, context.dataStore.data.first()[WEB_SEARCH_API_KEYS_JSON])
        }
    }

    @Test fun mergeReportsUnreadableRecordsWithoutSecretsAndExplicitReplaceCanRepairThem() = runTest {
        withFileSettings { manager, context ->
            val damaged = "{invalid-fixture"
            context.dataStore.edit { it[WEB_SEARCH_API_KEYS_JSON] = damaged }
            val keys = mapOf("brave" to "synthetic-key")
            val warning = manager.restoreWebKeys(keys).single()
            assertFalse(warning.contains("fixture") || warning.contains("synthetic-key"))
            assertEquals(damaged, context.dataStore.data.first()[WEB_SEARCH_API_KEYS_JSON])
            assertTrue(manager.restoreWebKeys(keys, replace = true).isEmpty())
            assertEquals(keys, manager.webSearch.captureKeys())
            manager.restoreWebKeys(emptyMap(), replace = true)
            assertNull(context.dataStore.data.first()[WEB_SEARCH_API_KEYS_JSON])
        }
    }

    @Test fun captureCannotSilentlyTurnUnreadableSecretsIntoAnEmptyReplacement() = runTest {
        withFileSettings { manager, context ->
            context.dataStore.edit { it[WEB_SEARCH_API_KEYS_JSON] = "{invalid-fixture" }
            val error = runCatching { NativeBackupSecretsPolicy.capture(manager) }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertFalse(error.toString().contains("fixture"))
        }
    }

    @Test fun restoredAndClearedAddressesRejectStaleDebouncedEdits() = runTest {
        withFileSettings { manager, _ ->
            val settings = manager.webSearch
            settings.saveSettings(baseUrl = "original")
            settings.saveSettings(baseUrl = "imported")
            settings.saveAddress("original", "late")
            assertEquals("imported", settings.configuration.first().baseUrl)
            settings.saveSettings(baseUrl = "")
            settings.saveAddress("imported", "late")
            assertEquals("", settings.configuration.first().baseUrl)
            settings.saveAddress("", "current")
            assertEquals("current", settings.configuration.first().baseUrl)
        }
    }

    @Test fun portableSearchChoicesAreNormalizedAndExcludeCredentials() = runTest {
        withFileSettings { manager, _ ->
            val incoming = buildJsonObject {
                put("webSearchProvider", " OpenAI ")
                put("webSearchEnabled", false)
                put("webSearchNumResults", 99)
                put("webSearchBaseUrl", "https://search.invalid")
            }
            manager.webSearch.saveWebSearchApiKey("exa", "separate-fixture")
            PortableSettingsArchive.restoreFromJsonObject(incoming, manager, false, false, null) { it }
            val exported = PortableSettingsArchive.toJsonObject(manager, customFontIncluded = false)
            assertEquals("exa", exported.getValue("webSearchProvider").jsonPrimitive.content)
            assertEquals("false", exported.getValue("webSearchEnabled").jsonPrimitive.content)
            assertEquals("10", exported.getValue("webSearchNumResults").jsonPrimitive.content)
            assertEquals("https://search.invalid", exported.getValue("webSearchBaseUrl").jsonPrimitive.content)
            assertFalse(exported.toString().contains("separate-fixture"))
            assertEquals(mapOf("exa" to "separate-fixture"), manager.webSearch.captureKeys())
        }
    }

    @Test fun onlyDedicatedSearchCredentialsAreBackedUpAndAnInertLegacyKeySurvivesMerge() = runTest {
        withFileSettings { manager, context ->
            val dedicated = mapOf("deepseek" to "manual", "openai" to "archived")
            val provider = com.newoether.agora.util.Constants.PROVIDER_DEEPSEEK
            context.dataStore.seedKeys(listOf(ApiKeyEntry("one", "Test", "model", provider)))
            manager.restoreWebKeys(dedicated)
            manager.webSearch.saveUseDeepSeekSearchKey(true)
            assertEquals("model", manager.webSearch.resolvedKeys.first()["deepseek"])
            manager.restoreWebKeys(mapOf("brave" to "added"))
            assertEquals(dedicated + ("brave" to "added"), NativeBackupSecretsPolicy.capture(manager).webSearchApiKeys)
        }
    }
}
