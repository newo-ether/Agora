package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** One read per selected source. Cached rows help existing chats but never grant creation. */
internal class RemoteModelLoader(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<RemoteState>,
    store: RemoteModelCatalogStore?,
    private val sameSource: (RemoteState, FiloClient) -> Boolean,
    private val report: (Exception, Boolean) -> Unit,
) {
    private val catalogs = RemoteModelCatalogCache(store, scope)
    private var loading: Job? = null
    private var epoch = 0L

    fun forgetDevice(id: String) = catalogs.forgetDevice(id)

    fun cancel() {
        epoch++
        loading?.cancel()
    }

    fun load(id: String, client: FiloClient, notifyFailure: Boolean = false) {
        val before = state.value
        if (!before.capabilities.models || loading?.isActive == true) return
        val key = remoteModelCatalogKey(id, before.selectedAdapter)
        val cached = catalogs.cached(key)?.takeIf { it.isNotEmpty() }
        val generation = ++epoch
        fun current() = generation == epoch && state.value.deviceId == id &&
            remoteModelCatalogKey(id, state.value.selectedAdapter) == key && sameSource(before, client)
        // A revalidation must not disable an open menu or replace live data with disk rows.
        state.value = when {
            before.models.isNotEmpty() -> before
            cached != null -> before.copy(models = cached, cachedModelsOnly = true)
            else -> before.copy(modelsLoading = true)
        }
        loading = scope.launch {
            try {
                val models = client.models().filter { it.id.isNotBlank() }.distinctBy { it.id }
                if (current()) {
                    state.value = state.value.copy(models = models, cachedModelsOnly = false)
                    catalogs.record(key, models)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current()) report(error, notifyFailure)
            } finally {
                if (generation == epoch) state.value = state.value.copy(modelsLoading = false)
            }
        }
    }
}
