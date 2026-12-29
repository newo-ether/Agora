package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// An empty advertised catalog is authoritative. A missing snapshot during a
// background read can retain the previous rows, but never admits new capabilities.
internal fun RemoteDevice.withDiscovery(
    desktop: RemoteDeviceStatus, advertised: List<RemoteAdapter>?, admission: Boolean,
): RemoteDevice {
    val multi = advertised != null && (advertised.isEmpty() || advertised.any { !it.legacy })
    val sources = when {
        multi -> advertised.orEmpty()
        !admission && advertised == null -> adapters
        else -> emptyList()
    }
    return copy(
        status = if (admission) RemoteDeviceStatus.CONNECTED else status,
        failure = if (admission) null else failure,
        desktopStatus = desktop, adapters = sources, multiAdapter = multi,
    )
}

/** Saved clients and their health jobs share the ViewModel lifetime and its sole page state. */
internal class RemoteDeviceDirectory(
    private val connections: RemoteConnectionStore,
    private val scope: CoroutineScope,
    private val mutableState: MutableStateFlow<RemoteState>,
    private val checkSlots: Semaphore,
    private val createClient: (String, String) -> FiloClient,
    private val selectionEpoch: () -> Long,
    private val selectDevice: (String?) -> Unit,
    private val refresh: () -> Unit,
    private val updateDevice: (String, (RemoteDevice) -> RemoteDevice) -> Unit,
    private val sourcesChanged: (String, List<RemoteAdapter>, Boolean) -> Unit,
    private val report: (String, Exception?) -> RemoteFailure?,
    private val onDeviceRemoved: (String) -> Unit = {},
) {
    private val state = mutableState.asStateFlow()
    private val mutableClients = mutableMapOf<String, FiloClient>()
    val clients: Map<String, FiloClient> get() = mutableClients
    private val configurations = mutableMapOf<String, RemoteConnection>()
    private val checks = mutableMapOf<String, Job>()
    private var desktopObservation: Job? = null
    private var observedDevice: String? = null
    private var observationGeneration = 0L
    private var storing: Job? = null
    private val infoRefreshes = mutableMapOf<String, Job>()

    fun admitted(id: String, client: FiloClient, desktop: RemoteDeviceStatus) {
        publishDiscovery(id, desktop, client.adapters, admission = true)
    }

    private fun publishDiscovery(
        id: String, desktop: RemoteDeviceStatus, advertised: List<RemoteAdapter>?, admission: Boolean,
    ) {
        val prior = state.value.devices.firstOrNull { it.id == id } ?: return
        updateDevice(id) { it.withDiscovery(desktop, advertised, admission) }
        sourcesChanged(id, prior.adapters, prior.multiAdapter)
    }

    fun restoreConnections() {
        if (storing?.isActive == true) return
        observeDesktop(null)
        report("restore_started", null)
        mutableState.value = state.value.copy(restoring = true, storageError = false)
        selectDevice(null)
        storing = scope.launch {
            try {
                val restored = connections.load().map { connection ->
                    createClient(connection.address, connection.token) to connection
                }
                checks.values.forEach { it.cancel() }
                checks.clear()
                mutableClients.clear()
                configurations.clear()
                restored.forEach { (client, _) -> mutableClients[client.address] = client }
                restored.forEach { (client, connection) -> configurations[client.address] = connection }
                mutableState.value = state.value.copy(viewedTurns = restored.flatMap { (client, connection) ->
                    connection.viewedTurns.map { (session, turn) -> "${client.address}/$session" to turn }
                }.toMap(), devices = restored.map { (client, connection) ->
                    RemoteDevice(client.address, remoteDeviceName(connection.name), client.address)
                })
                report("restore_completed", null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                report("restore_failed", error)
                mutableState.value = state.value.copy(storageError = true)
            }
            finally { mutableState.value = state.value.copy(restoring = false) }
            if (!state.value.storageError) refresh()
        }
    }

    fun editorConnection(): RemoteConnection? = configurations[state.value.editedDeviceId]

    fun saveDevice(address: String, token: String, name: String? = null) {
        if (state.value.saving || state.value.restoring) return
        val generation = selectionEpoch()
        val previous = state.value.editedDeviceId
        mutableState.value = state.value.copy(saving = true, failure = null, storageError = false)
        report("save_started", null)
        storing = scope.launch {
            try {
                val client = createClient(address, token.trim())
                val id = client.address
                if (previous != null && previous != id && id in mutableClients) throw FiloConfigurationException()
                val savedName = name?.trim()
                    ?: state.value.devices.firstOrNull { it.id == (previous ?: id) }?.name.orEmpty()
                val connection = RemoteConnection(savedName, id, token.trim())
                connections.save(connection, previous)
                val replaced = previous ?: id
                if (observedDevice == replaced) observeDesktop(null)
                checks.remove(replaced)?.cancel()
                infoRefreshes.remove(replaced)?.cancel()
                mutableClients.remove(replaced)
                configurations.remove(replaced)
                mutableClients[id] = client
                configurations[id] = connection
                val device = RemoteDevice(id, savedName, client.address)
                val devices = state.value.devices
                mutableState.value = state.value.copy(
                    devices = if (devices.any { it.id == replaced }) {
                        devices.map { if (it.id == replaced) device else it }
                    } else devices + device,
                    drafts = state.value.drafts.filterKeys { replaced == id || !it.startsWith("$replaced/") },
                    attempts = state.value.attempts.filterKeys { replaced == id || !it.startsWith("$replaced/") },
                    sessionOwners = state.value.sessionOwners.filterKeys { replaced == id || !it.startsWith("$replaced/") },
                    sessionStatuses = state.value.sessionStatuses.filterKeys { !it.startsWith("$replaced/") },
                )
                // Saving an explicitly submitted connection must not undo a later Back/navigation.
                if (generation == selectionEpoch()) selectDevice(null)
                checkDevice(id)
                report("saved", null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: RemoteStorageException) {
                report("save_failed", error)
                mutableState.value = state.value.copy(storageError = true)
            }
            catch (error: Exception) {
                val failure = report("save_failed", error)
                mutableState.value = state.value.copy(
                    failure = if (generation == selectionEpoch()) failure else state.value.failure)
            }
            finally { mutableState.value = state.value.copy(saving = false) }
        }
    }

    fun removeDevice(id: String) {
        if (state.value.saving || state.value.restoring || id !in mutableClients) return
        mutableState.value = state.value.copy(saving = true, storageError = false)
        storing = scope.launch {
            try {
                connections.remove(id)
                if (observedDevice == id) observeDesktop(null)
                checks.remove(id)?.cancel()
                infoRefreshes.remove(id)?.cancel()
                mutableClients.remove(id)
                configurations.remove(id)
                mutableState.value = state.value.copy(
                    devices = state.value.devices.filterNot { it.id == id },
                    drafts = state.value.drafts.filterKeys { !it.startsWith("$id/") },
                    attempts = state.value.attempts.filterKeys { !it.startsWith("$id/") },
                    sessionOwners = state.value.sessionOwners.filterKeys { !it.startsWith("$id/") },
                    sessionStatuses = state.value.sessionStatuses.filterKeys { !it.startsWith("$id/") },
                )
                if (state.value.deviceId == id) selectDevice(null)
                onDeviceRemoved(id)
                report("device_removed", null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                report("remove_failed", error)
                mutableState.value = state.value.copy(storageError = true)
            }
            finally { mutableState.value = state.value.copy(saving = false) }
        }
    }

    /** The selected visible Remote page observes native Desktop state through one serial owner. */
    fun observeDesktop(id: String?) {
        val admitted = id?.takeIf { requested ->
            state.value.deviceId == requested && state.value.devices.any {
                it.id == requested && it.status == RemoteDeviceStatus.CONNECTED
            }
        }
        if (observedDevice == admitted && (admitted == null || desktopObservation?.isActive == true)) return
        desktopObservation?.cancel()
        observedDevice = admitted
        val generation = ++observationGeneration
        desktopObservation = null
        val observedId = admitted ?: return
        val client = mutableClients[observedId] ?: return
        desktopObservation = scope.launch {
            while (isActive) {
                // Initial gateway admission already supplied the first Desktop snapshot.
                delay(3000)
                if (checks[observedId]?.isActive == true) continue
                if (state.value.devices.firstOrNull { it.id == observedId }?.status != RemoteDeviceStatus.CONNECTED) return@launch
                try {
                    val desktop = checkSlots.withPermit { client.connect() }
                    if (generation != observationGeneration || mutableClients[observedId] !== client) return@launch
                    publishDiscovery(observedId, desktop, client.adapters, admission = false)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (generation != observationGeneration || mutableClients[observedId] !== client) return@launch
                    // Failed observation cannot keep claiming an online Desktop or erase readable history.
                    updateDevice(observedId) { it.copy(desktopStatus = RemoteDeviceStatus.IDLE,
                        adapters = it.adapters.map { source -> source.copy(state = "disconnected") }) }
                }
            }
        }
    }

    /** New authenticated unavailability supersedes all older status reads on this page. */
    fun sourceUnavailable(id: String, adapterId: String) {
        if (observedDevice == id) observeDesktop(null)
        checks.remove(id)?.cancel()
        updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null,
            desktopStatus = if (RemoteSource.forPresentation(adapterId) == RemoteSource.CODEX_DESKTOP)
                RemoteDeviceStatus.ERROR else it.desktopStatus,
            adapters = it.adapters.map { source -> if (source.id == adapterId) source.copy(state = "unavailable") else source }) }
        observeDesktop(id)
    }
    /**
     * A user-triggered refresh re-reads /v1/info once so every adapter entry shows its current
     * state instead of the last observed snapshot. A failed refresh keeps the last known state;
     * nothing is erased and no loading indicator is involved.
     */
    fun refreshAdapters(id: String) {
        val client = mutableClients[id] ?: return
        if (infoRefreshes[id]?.isActive == true) return
        infoRefreshes[id] = scope.launch {
            try {
                val desktop = checkSlots.withPermit { client.connect() }
                if (mutableClients[id] !== client) return@launch
                admitted(id, client, desktop)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The last known adapter state is the whole fallback. */ }
            finally { infoRefreshes.remove(id) }
        }
    }

    fun checkDevice(id: String) {
        val client = mutableClients[id] ?: return
        if (checks[id]?.isActive == true) return
        if (observedDevice == id) observeDesktop(null)
        updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTING, failure = null,
            desktopStatus = RemoteDeviceStatus.IDLE) }
        checks[id] = scope.launch {
            try {
                val desktop = checkSlots.withPermit { client.connect() }
                if (!isActive || mutableClients[id] !== client) return@launch
                admitted(id, client, desktop)
                if (state.value.deviceId == id) {
                    if (state.value.isDraft) mutableState.value = state.value.copy(loading = false, failure = null)
                    refresh()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (!isActive || mutableClients[id] !== client) return@launch
                val failure = report("check_failed", error)
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.ERROR, failure = failure,
                    desktopStatus = RemoteDeviceStatus.IDLE) }
                if (state.value.deviceId == id) mutableState.value = state.value.copy(loading = false, failure = failure)
            }
        }
    }
}
