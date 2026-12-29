package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.SettingsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns the publication-before-readiness barrier for eagerly collected settings. */
internal class SettingsFlowPublication(private val scope: CoroutineScope) {
    private val initialLoadSignals = mutableListOf<CompletableDeferred<Unit>>()

    fun <T> hot(flow: Flow<T>, initial: T): StateFlow<T> {
        val state = MutableStateFlow(initial)
        publish(flow) { state.value = it }
        return state.asStateFlow()
    }

    fun <T> editable(flow: Flow<T>, initial: T, save: suspend (T) -> Unit): EditableSetting<T> =
        EditableSetting(hot(flow, initial), scope, save)

    fun <T> publish(flow: Flow<T>, publish: (T) -> Unit) {
        val loaded = CompletableDeferred<Unit>()
        initialLoadSignals += loaded
        flow.publishSetting(scope, loaded, publish)
    }

    fun conversationSettings(
        manager: SettingsManager,
        state: ConversationSettingsState,
    ): StateFlow<Map<String, ConversationSettings>> {
        publish(manager.conversationSettings, state::acceptPersisted)
        return state.state
    }

    /**
     * Suspends until every settings StateFlow has received its first on-disk DataStore value.
     * Background workers must cross this barrier before reading `.value`; otherwise a cold-start
     * alarm can briefly observe repository defaults (for example the sample model or empty custom
     * providers) and permanently consume the scheduled occurrence with the wrong configuration.
     */
    suspend fun awaitInitialLoad() {
        initialLoadSignals.toList().forEach { it.await() }
    }
}

/** Share the publication-before-readiness rule; the caller owns the target state. */
internal fun <T> Flow<T>.publishSetting(
    scope: CoroutineScope,
    loaded: CompletableDeferred<Unit>,
    publish: (T) -> Unit,
) = onEach { value ->
    // Publish first: an awaiter must never resume while `.value` exposes the eager default.
    publish(value)
    loaded.complete(Unit)
}.launchIn(scope).also { collector ->
    // A cancelled scope may prevent the collector body from starting at all.
    collector.invokeOnCompletion { failure ->
        if (!loaded.isCompleted) {
            loaded.completeExceptionally(failure ?: NoSuchElementException("Setting ended before its first value"))
        }
    }
}

/**
 * A user edit is queued at the call site. Later dispatch of an older write must never undo
 * a newer choice. Persistence still belongs to the application scope and the feature store.
 * The state only changes when published by that store, never on enqueue.
 */
internal class EditableSetting<T>(
    val state: StateFlow<T>,
    scope: CoroutineScope,
    private val save: suspend (T) -> Unit,
) {
    private val writes = SettingWrites(scope)

    fun set(value: T): Job = writes.enqueue { save(value) }
}

/** One queue per value or collection, so unrelated settings do not block each other. */
internal class SettingWrites(private val scope: CoroutineScope) {
    private val writes = Mutex()

    fun enqueue(write: suspend () -> Unit): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        ensureActive()
        writes.withLock { write() }
    }
}
