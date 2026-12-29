package com.newoether.agora.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.CONVERSATION_SETTINGS_JSON
import com.newoether.agora.data.ConversationPreferences
import com.newoether.agora.data.ConversationSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationSettingsEditorTest {
    @get:Rule val temporary = TemporaryFolder()
    private val old = ConversationSettings(temperature = 0.1f)
    private val next = ConversationSettings(temperature = 0.5f)

    private fun TestScope.fileStore() = PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            temporary.root.resolve("settings.preferences_pb").absolutePath.toPath()
        },
    )

    @Test fun cancelledQueuedWriteRestoresTheLastPublishedValueOnly() = runTest {
        val store = ConversationPreferences(fileStore(), Json)
        store.save("local", old)
        val owner = SupervisorJob()
        val scope = CoroutineScope(backgroundScope.coroutineContext + owner)
        val touch = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(scope), scope) {
            touch.complete(Unit)
            release.await()
        }
        try {
            editor.awaitInitialLoad()
            val other = launch { editor.setAndAwait("other", next) }
            touch.await()
            editor.set("local", next)
            assertEquals(next, editor.state.value["local"])
            owner.cancelAndJoin()
            assertEquals(mapOf("local" to old, "other" to next), editor.state.value)
            editor.set("local", null)
            assertEquals(old, editor.state.value["local"])
            release.complete(Unit)
            other.join()
            assertEquals(editor.state.value, store.values.first())
        } finally {
            release.complete(Unit)
            owner.cancelAndJoin()
        }
    }

    @Test fun cancellingATransferWaitingForTheLockDoesNotLeaveAnOptimisticOverride() = runTest {
        val store = ConversationPreferences(fileStore(), Json)
        store.save("b", old)
        val touch = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) {
            if (it == "a") {
                touch.complete(Unit)
                release.await()
            }
        }
        editor.awaitInitialLoad()
        val first = launch { editor.setAndAwait("a", next) }
        touch.await()
        val cancelled = launch { editor.setAndAwait("b", next) }
        testScheduler.runCurrent()
        assertFalse(cancelled.isCompleted)
        cancelled.cancelAndJoin()
        assertEquals(old, editor.state.value["b"])
        release.complete(Unit)
        first.join()
        store.save("b", null)
        editor.state.first { "b" !in it }
        assertEquals(mapOf("a" to next), editor.state.value)
    }

    @Test fun durableTransferCannotBeAcknowledgedByALaterUncommittedEdit() = runTest {
        val data = fileStore()
        val store = ConversationPreferences(data, Json)
        val touched = mutableListOf<Pair<String, ConversationSettings?>>()
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) {
            touched.add(it to store.values.first()[it])
        }
        editor.awaitInitialLoad()
        val gate = CompletableDeferred<Unit>()
        val blocked = launch { data.edit { gate.await() } }
        testScheduler.runCurrent()
        val transfer = launch { editor.setAndAwait("a", old) }
        testScheduler.runCurrent()
        editor.set("a", next)
        editor.update("a") { it.copy(webSearchEnabled = true) }
        assertEquals(next.copy(webSearchEnabled = true), editor.state.value["a"])
        gate.complete(Unit)
        blocked.join()
        transfer.join()
        store.values.first { it["a"]?.webSearchEnabled == true }
        testScheduler.runCurrent()
        assertEquals(listOf("a" to old, "a" to next.copy(webSearchEnabled = true)), touched)
        assertEquals(store.values.first(), editor.state.value)
    }

    @Test fun toggleDuringAReplayUsesItsIncomingValuesAsTheBase() = runTest {
        val data = fileStore()
        val store = ConversationPreferences(data, Json)
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) { }
        editor.awaitInitialLoad()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocker = launch { data.edit { entered.complete(Unit); release.await() } }
        entered.await()
        val replay = launch { editor.setAndAwait("chat", next) }
        testScheduler.runCurrent()
        editor.update("chat") { it.copy(shellEnabled = false) }
        val expected = next.copy(shellEnabled = false)
        assertEquals(expected, editor.state.value["chat"])
        release.complete(Unit)
        blocker.join()
        replay.join()
        store.values.first { it["chat"]?.shellEnabled == false }
        assertEquals(expected, store.values.first()["chat"])
    }

    @Test fun replaceCannotDiscardNewerEditsSubmittedWhileTheFileWasBusy() = runTest {
        val data = fileStore()
        val store = ConversationPreferences(data, Json)
        store.save("removed", old)
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) { }
        editor.awaitInitialLoad()
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val blocker = launch { data.edit { entered.complete(Unit); release.await() } }
        entered.await()
        val replacing = async { editor.applyImportAndAwait(mapOf("chat" to old), replace = true) }
        testScheduler.runCurrent()
        editor.set("chat", next)
        editor.set("other", old)
        release.complete(Unit)
        blocker.join()
        replacing.await()
        assertEquals(mapOf("chat" to next, "other" to old), editor.state.value)
        store.values.first { it["other"] == old }
        assertEquals(editor.state.value, store.values.first())
    }

    @Test fun mergingDoesNotEraseAnUnseenRecordOrOverwriteAnUnreadableOne() = runTest {
        val data = fileStore()
        val store = ConversationPreferences(data, Json)
        store.save("untouched", old)
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) { }
        editor.applyImportAndAwait(mapOf("new" to next), replace = false)
        assertEquals(mapOf("untouched" to old, "new" to next), store.values.first())
        data.edit { it[CONVERSATION_SETTINGS_JSON] = "damaged" }
        assertTrue(runCatching { editor.setAndAwait("other", next) }.isFailure)
        assertTrue(runCatching { editor.applyImportAndAwait(mapOf("x" to old), replace = false) }.isFailure)
        assertEquals("damaged", data.data.first()[CONVERSATION_SETTINGS_JSON])
        editor.applyImportAndAwait(mapOf("new" to next), replace = true)
        assertEquals(mapOf("new" to next), store.values.first())
    }

    @Test fun cancellationAfterCommitReconcilesEvenWhenTheCallerNeverSeesSuccess() = runTest {
        val durable = fileStore()
        val committed = CompletableDeferred<Unit>()
        val delayed = object : DataStore<Preferences> by durable {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                durable.updateData(transform)
                committed.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val store = ConversationPreferences(delayed, Json)
        val editor = ConversationSettingsEditor(store, SettingsFlowPublication(backgroundScope), backgroundScope) { }
        editor.awaitInitialLoad()
        val replay = launch { editor.setAndAwait("id", next) }
        committed.await()
        replay.cancelAndJoin()
        assertEquals(mapOf("id" to next), editor.state.value)
        assertEquals(store.values.first(), editor.state.value)
    }
}
