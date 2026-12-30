package com.newoether.agora.remote

import kotlinx.coroutines.flow.StateFlow
import java.util.WeakHashMap

/** Main-thread route cache. Resolve the live connection again when a response arrives. */
internal class RemoteClientScope(
    private val state: StateFlow<RemoteState>,
    private val baseClient: (String?) -> FiloClient?,
) {
    private val scopedClients = mutableMapOf<Pair<FiloClient, RemoteAccessPath>, FiloClient>()
    private val scopedOrigins = WeakHashMap<FiloClient, FiloClient>()

    fun clientFor(snapshot: RemoteState): FiloClient? {
        val base = baseClient(snapshot.deviceId) ?: return null
        val access = snapshot.accessPath ?: return base
        scopedClients.keys.removeAll { it.first !== base || it.second != access }
        return scopedClients.getOrPut(base to access) { base.scoped(access).also { scopedOrigins[it] = base } }
    }

    fun sameConnection(id: String?, client: FiloClient): Boolean =
        baseClient(id)?.let { it === client || scopedOrigins[client] === it } == true

    fun sameSource(snapshot: RemoteState, client: FiloClient): Boolean {
        if (!sameConnection(snapshot.deviceId, client)) return false
        if (snapshot.selectedAdapter.legacy) {
            return state.value.devices.firstOrNull { it.id == snapshot.deviceId }?.multiAdapter != true
        }
        val current = state.value.devices.firstOrNull { it.id == snapshot.deviceId }?.adapters
            ?.firstOrNull { it.id == snapshot.selectedAdapter.id } ?: return false
        return current.nativeScopeId.isNotBlank() && current.nativeScopeId == snapshot.selectedAdapter.nativeScopeId
    }

    fun forgetDevice(id: String) {
        // Evict reusable routes. In-flight clients retain their original identity via weak keys.
        scopedClients.keys.removeAll { it.first.address == id }
    }
}
