package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SettingsRepository
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FontScaleSettingsTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun repositoryPublishesIndependentNormalizedScalesAndReloadsThemFromDisk() = runTest {
        val directory = temporaryFolder.newFolder()
        withImageQualityTestSettings(storageDirectory = directory) { manager, context ->
            val job = Job(coroutineContext[Job])
            try {
                val repository = SettingsRepository(manager, CoroutineScope(coroutineContext + job))
                repository.awaitInitialLoad()
                val fonts = repository.fontScales
                assertScales(manager, ui = 100, chat = 100)
                assertEquals(100, fonts.uiFontScalePercent.value)
                assertEquals(100, fonts.chatFontScalePercent.value)

                manager.saveCodeBlockFontSizeSp(18)
                fonts.setUiFontScalePercent(124).join()
                fonts.uiFontScalePercent.first { it == 120 }
                assertEquals(100, fonts.chatFontScalePercent.value)
                assertScales(manager, ui = 120, chat = 100)

                fonts.setChatFontScalePercent(Int.MAX_VALUE).join()
                fonts.chatFontScalePercent.first { it == 150 }
                assertEquals(120, fonts.uiFontScalePercent.value)
                assertEquals(18, manager.codeBlockFontSizeSp.first())
                val saved = context.dataStore.data.first()
                assertEquals(120, saved[UI_FONT_SCALE_PERCENT])
                assertEquals(150, saved[CHAT_FONT_SCALE_PERCENT])
            } finally {
                job.cancelAndJoin()
            }
        }
        withImageQualityTestSettings(storageDirectory = directory) { reloaded, _ ->
            assertScales(reloaded, ui = 120, chat = 150)
        }
    }

    @Test
    fun settersPersistInCallOrderEvenWhenInitialDispatchRunsInReverse() = runTest {
        withImageQualityTestSettings { manager, context ->
            val caller = Thread.currentThread()
            val delegate = StandardTestDispatcher(testScheduler)
            val queued = ArrayDeque<Pair<CoroutineContext, Runnable>>()
            var reverseDispatch = false
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    if (Thread.currentThread() == caller && reverseDispatch) queued.addFirst(context to block)
                    else delegate.dispatch(context, block)
                }
            }
            val job = Job(coroutineContext[Job])
            try {
                val repository = SettingsRepository(manager, CoroutineScope(coroutineContext + job + dispatcher))
                repository.awaitInitialLoad()
                val fonts = repository.fontScales

                reverseDispatch = true
                val writes = listOf(
                    fonts.setUiFontScalePercent(150),
                    fonts.setCodeBlockFontSizeSp(20),
                    fonts.setChatFontScalePercent(80),
                    fonts.setUiFontScalePercent(100),
                    fonts.setChatFontScalePercent(130),
                    fonts.setCodeBlockFontSizeSp(16),
                )
                reverseDispatch = false
                queued.forEach { (context, block) -> delegate.dispatch(context, block) }
                writes.joinAll()

                val saved = context.dataStore.data.first()
                assertEquals(100, saved[UI_FONT_SCALE_PERCENT])
                assertEquals(130, saved[CHAT_FONT_SCALE_PERCENT])
                assertEquals(16, manager.codeBlockFontSizeSp.first())
                assertEquals(100, fonts.currentUiFontScalePercent())
                assertEquals(130, fonts.currentChatFontScalePercent())
                assertEquals(16, fonts.currentCodeBlockFontSizeSp())
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test
    fun archiveNormalizesScalesAndTreatsMissingKeysAccordingToImportMode() = runTest {
        withImageQualityTestSettings { manager, context ->
            manager.saveUiFontScalePercent(120)
            manager.saveChatFontScalePercent(110)
            val exported = PortableSettingsArchive.toJsonObject(manager, customFontIncluded = false)
            assertEquals(JsonPrimitive(120), exported["uiFontScalePercent"])
            assertEquals(JsonPrimitive(110), exported["chatFontScalePercent"])

            restore(manager, buildJsonObject { put("uiFontScalePercent", 145) }, replace = false)
            assertScales(manager, ui = 150, chat = 110)
            restore(manager, buildJsonObject { put("chatFontScalePercent", Int.MIN_VALUE) }, replace = false)
            assertScales(manager, ui = 150, chat = 80)

            restore(manager, exported, replace = true)
            assertScales(manager, ui = 120, chat = 110)

            val oldArchive = JsonObject(emptyMap())
            restore(manager, oldArchive, replace = false)
            assertScales(manager, ui = 120, chat = 110)

            context.dataStore.edit { it[AUTO_BACKUP_ENABLED] = false }
            restore(manager, oldArchive, replace = true)
            assertScales(manager, ui = 100, chat = 100)
            val reset = context.dataStore.data.first()
            assertNull(reset[UI_FONT_SCALE_PERCENT])
            assertNull(reset[CHAT_FONT_SCALE_PERCENT])
            assertEquals(false, reset[AUTO_BACKUP_ENABLED])
        }
    }

    private suspend fun assertScales(manager: SettingsManager, ui: Int, chat: Int) {
        assertEquals(ui, manager.uiFontScalePercent.first())
        assertEquals(chat, manager.chatFontScalePercent.first())
    }

    private suspend fun restore(manager: SettingsManager, archive: JsonObject, replace: Boolean) {
        PortableSettingsArchive.restoreFromJsonObject(archive, manager, replace, false, null) { it }
    }
}
