package com.newoether.agora.data

import com.newoether.agora.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FeatureSettingsTest {
    @get:Rule val directory = TemporaryFolder()

    @Test
    fun publishedDefaultsStayConservativeUntilAllPersistedSettingsAreVisible() = runTest {
        withFileSettings { manager, _ ->
            manager.appearance.saveAmoledEnabled(true)
            manager.application.saveShowUncachedNotification(false)
            manager.generation.saveThinkingBudgetTokens(517)
            manager.titles.saveTitleGenerationEnabled(false)
            manager.compaction.saveContextCompactThresholdPercent(98)
            manager.images.saveImageTranscriptionBatchSize(55)
            manager.search.saveSearchMatchLimit(13)
            manager.proxy.saveProxyHost("proxy.invalid")
            manager.automation.saveSubagentLimits(maxTotal = 4, maxConcurrent = 6)
            val job = Job(coroutineContext[Job])
            try {
                val repository = SettingsRepository(manager, CoroutineScope(coroutineContext + job))
                assertFalse(repository.appearance.amoledEnabled.state.value)
                assertTrue(repository.application.showUncachedNotification.state.value)
                assertFalse(repository.tools.shellEnabled.state.value)
                assertFalse(repository.webSearch.webSearchEnabled.state.value)
                repository.awaitInitialLoad()
                assertTrue(repository.appearance.amoledEnabled.state.value)
                assertFalse(repository.application.showUncachedNotification.state.value)
                assertTrue(repository.tools.shellEnabled.state.value)
                assertTrue(repository.webSearch.webSearchEnabled.state.value)
                assertEquals(517, repository.generation.thinkingBudgetTokens.state.value)
                assertFalse(repository.titles.titleGenerationEnabled.state.value)
                assertEquals(98, repository.compaction.contextCompactThresholdPercent.state.value)
                assertEquals(10, repository.images.imageTranscriptionBatchSize.state.value)
                assertEquals(13, repository.search.searchMatchLimit.state.value)
                assertEquals("proxy.invalid", repository.proxy.proxyHost.state.value)
                assertEquals(4, repository.automation.subagentMaxConcurrent.state.value)
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test
    fun appearanceAndCacheReminderRoundTripThroughThePortableArchiveAndReopen() = runTest {
        val storage = directory.newFolder()
        withFileSettings(storageDirectory = storage) { manager, context ->
            assertFalse(manager.appearance.amoledEnabled.first())
            assertTrue(manager.application.showUncachedNotification.first())
            manager.appearance.saveAmoledEnabled(true)
            manager.application.saveShowUncachedNotification(false)
            val exported = PortableSettingsArchive.toJsonObject(manager, false)
            assertEquals(JsonPrimitive(true), exported["amoledEnabled"])
            assertEquals(JsonPrimitive(false), exported["showUncachedNotification"])
            val empty = JsonObject(emptyMap())
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, false, false, null) { it }
            assertTrue(manager.appearance.amoledEnabled.first())
            assertFalse(manager.application.showUncachedNotification.first())
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, true, false, null) { it }
            assertNull(context.dataStore.data.first()[AMOLED_ENABLED])
            assertNull(context.dataStore.data.first()[SHOW_UNCACHED_NOTIFICATION])
            assertFalse(manager.appearance.amoledEnabled.first())
            assertTrue(manager.application.showUncachedNotification.first())
            val archive = JsonObject(exported.filterKeys { it == "amoledEnabled" || it == "showUncachedNotification" })
            PortableSettingsArchive.restoreFromJsonObject(archive, manager, true, false, null) { it }
        }
        withFileSettings(storageDirectory = storage) { manager, _ ->
            assertTrue(manager.appearance.amoledEnabled.first())
            assertFalse(manager.application.showUncachedNotification.first())
        }
    }
}
