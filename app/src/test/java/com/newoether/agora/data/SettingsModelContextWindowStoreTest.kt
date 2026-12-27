package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.newoether.agora.util.DebugLog
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The per-model context-window cache is provider-sync data: it must survive restarts, replace a
 * provider's own entries on refresh, and never leak between providers, models, or namespaces.
 */
class SettingsModelContextWindowStoreTest {
    @Before
    fun silenceAndroidLoggingForJvmTests() {
        val context = mockk<android.content.Context> {
            every { applicationInfo } returns android.content.pm.ApplicationInfo().apply { flags = 0 }
        }
        DebugLog.forceEnabled = false
        DebugLog.init(context)
    }

    @Test
    fun catalogAndMetadataPersistInOneEditAndSurviveRestart() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelContextWindowStore(dataStore)
        store.saveAvailableModelCatalog(
            provider = "OpenRouter",
            models = listOf("OpenRouter:openai/gpt-4o", "OpenRouter:subq/savant-1.4"),
            contextWindows = mapOf("OpenRouter:subq/savant-1.4" to 4_194_304),
            namespace = "OpenRouter",
        )

        // Catalog and metadata land in the same transaction: read both back through the
        // existing catalog format plus the new metadata flow.
        val restarted = SettingsModelContextWindowStore(dataStore)
        assertEquals(
            mapOf(
                "OpenRouter" to listOf("OpenRouter:openai/gpt-4o", "OpenRouter:subq/savant-1.4"),
            ),
            jsonMap(dataStore, AVAILABLE_MODELS_JSON),
        )
        assertEquals(
            mapOf("OpenRouter:subq/savant-1.4" to 4_194_304),
            restarted.modelContextWindows.first(),
        )
    }

    @Test
    fun refreshReplacesTheProviderNamespaceAndKeepsOtherProviders() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelContextWindowStore(dataStore)
        store.saveAvailableModelCatalog(
            provider = "Alpha",
            models = listOf("Alpha:old", "Alpha:kept"),
            contextWindows = mapOf("Alpha:old" to 131_072, "Alpha:kept" to 278_528),
            namespace = "Alpha",
        )
        store.saveAvailableModelCatalog(
            provider = "Beta",
            models = listOf("Beta:x"),
            contextWindows = mapOf("Beta:x" to 1_048_576),
            namespace = "Beta",
        )

        // A refresh that no longer lists Alpha:old must not leave its window behind.
        store.saveAvailableModelCatalog(
            provider = "Alpha",
            models = listOf("Alpha:kept", "Alpha:new"),
            contextWindows = mapOf("Alpha:kept" to 278_528),
            namespace = "Alpha",
        )

        assertEquals(
            mapOf("Alpha:kept" to 278_528, "Beta:x" to 1_048_576),
            store.modelContextWindows.first(),
        )
    }

    @Test
    fun identicalUnprefixedIdsAcrossProvidersNeverCollide() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelContextWindowStore(dataStore)
        store.saveAvailableModelCatalog(
            provider = "Alpha",
            models = listOf("Alpha:same-name"),
            contextWindows = mapOf("Alpha:same-name" to 278_528),
            namespace = "Alpha",
        )
        store.saveAvailableModelCatalog(
            provider = "Beta",
            models = listOf("Beta:same-name"),
            contextWindows = mapOf("Beta:same-name" to 4_194_304),
            namespace = "Beta",
        )

        assertEquals(
            mapOf("Alpha:same-name" to 278_528, "Beta:same-name" to 4_194_304),
            store.modelContextWindows.first(),
        )
    }

    @Test
    fun modelsWithoutMetadataNeverInheritAnotherModelsWindow() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelContextWindowStore(dataStore)
        store.saveAvailableModelCatalog(
            provider = "OpenAI",
            models = listOf("OpenAI:gpt-4o", "OpenAI:gpt-4o-mini"),
            // Only one model reported metadata; the other must stay unknown.
            contextWindows = mapOf("OpenAI:gpt-4o" to 131_072),
            namespace = "OpenAI",
        )

        assertEquals(
            mapOf("OpenAI:gpt-4o" to 131_072),
            store.modelContextWindows.first(),
        )
    }

    @Test
    fun clearingOneProviderKeepsUnrelatedEntries() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelContextWindowStore(dataStore)
        store.saveAvailableModelCatalog(
            provider = "Alpha",
            models = listOf("Alpha:a"),
            contextWindows = mapOf("Alpha:a" to 131_072),
            namespace = "Alpha",
        )
        store.saveAvailableModelCatalog(
            provider = "Custom",
            models = listOf("custom-id:b"),
            contextWindows = mapOf("custom-id:b" to 1_048_576),
            namespace = "custom-id",
        )

        store.clearModelContextWindows("Alpha")

        assertEquals(
            mapOf("custom-id:b" to 1_048_576),
            store.modelContextWindows.first(),
        )

        store.clearModelContextWindows("custom-id")
        assertEquals(emptyMap<String, Int>(), store.modelContextWindows.first())
        assertTrue(dataStore.data.first()[MODEL_CONTEXT_WINDOWS_JSON] == null)
    }

    @Test
    fun corruptMetadataFailsSafeToUnknownInsteadOfCrashing() = runTest {
        val dataStore = InMemoryPreferencesDataStore(
            initial = mutablePreferencesOf(MODEL_CONTEXT_WINDOWS_JSON to "{not json"),
        )
        val store = SettingsModelContextWindowStore(dataStore)

        assertEquals(emptyMap<String, Int>(), store.modelContextWindows.first())
    }

    private suspend fun jsonMap(dataStore: DataStore<Preferences>, key: Preferences.Key<String>) =
        testJson.decodeFromString<Map<String, List<String>>>(dataStore.data.first()[key] ?: "{}")

    private class InMemoryPreferencesDataStore(
        initial: Preferences = emptyPreferences(),
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(initial)

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = mutex.withLock {
            transform(state.value).also { state.value = it }
        }
    }

    private companion object {
        val testJson = Json { ignoreUnknownKeys = true }
    }
}
