package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val onDeviceRegistered: (String, String) -> Unit = { _, _ -> },
    private val onDeviceRemoved: (String) -> Unit = {},
    private val discardAttachments: (List<com.newoether.agora.model.SelectedAttachment>) -> Unit = {},
) {
    private val state = mutableState.asStateFlow()
    private val mutableClients = mutableMapOf<String, FiloClient>()
    val clients: Map<String, FiloClient> get() = mutableClients
    private val configurations = mutableMapOf<String, RemoteConnection>()
    // Queue before dispatching to IO, where writes could otherwise reach the store out of order.
    private val viewedWrites = Mutex()
    private val checks = mutableMapOf<String, Job>()
    private var desktopObservation: Job? = null
    private var observedDevice: String? = null
    private var observationGeneration = 0L
    private var storing: Job? = null
    private val infoRefreshes = mutableMapOf<String, Job>()

    fun markViewed(turn: String) {
        val snapshot = state.value
        val address = snapshot.deviceId ?: return
        val connection = configurations[address] ?: return
        val session = snapshot.session ?: return
        val key = snapshot.canonicalOwner(session)
        if (snapshot.viewedTurns[key] == turn) return
        val storedSession = if (snapshot.selectedAdapter.legacy) session.id else "@canonical/" +
            remoteIdentity(session.access?.nativeScopeId.orEmpty(), session.access?.canonicalSessionRef.orEmpty())
        mutableState.value = snapshot.copy(viewedTurns = snapshot.viewedTurns + (key to turn))
        val selection = selectionEpoch()
        scope.launch {
            viewedWrites.withLock {
                if (configurations[address] !== connection) return@withLock
                try {
                    connections.markViewed(address, connection.cacheId, storedSession, turn)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (configurations[address] !== connection) return@withLock
                    if (selection == selectionEpoch()) report("mark_viewed_failed", error)
                    mutableState.value = state.value.copy(storageError = true)
                }
            }
        }
    }

    fun admitted(id: String, client: FiloClient, desktop: RemoteDeviceStatus) {
        publishDiscovery(id, desktop, client.adapters, admission = true)
    }

    private fun publishDiscovery(
        id: String, desktop: RemoteDeviceStatus, advertised: List<RemoteAdapter>?, admission: Boolean,
    ) {
        val prior = state.value.devices.firstOrNull { it.id == id } ?: return
        updateDevice(id) { it.withDiscovery(desktop, advertised, admission) }
        val snapshot = state.value
        val current = snapshot.devices.firstOrNull { it.id == id } ?: return
        if (prior.adapters != current.adapters || prior.multiAdapter != current.multiAdapter) {
            // A lost native scope must not strand its input in Busy or authorize a resumed
            // upload when the same account appears again. Keep the draft and original receipt ID.
            val validPaths = if (!current.multiAdapter) setOf(null) else current.adapters
                .filter { it.nativeScopeId.isNotBlank() }
                .mapTo(mutableSetOf<String?>()) { "$id/@source/" + remoteIdentity(it.id, it.nativeScopeId) }
            val attempts = snapshot.attempts.mapValues { (owner, attempt) ->
                if (owner.startsWith("$id/") && attempt.delivery == RemoteDelivery.SUBMITTING &&
                    attempt.accessKey !in validPaths) {
                    attempt.copy(delivery = RemoteDelivery.UNKNOWN, scrollSelection = null)
                } else attempt
            }
            if (attempts != snapshot.attempts) mutableState.value = snapshot.copy(attempts = attempts)
        }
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
                val retained = restored.mapTo(mutableSetOf()) { it.first.address }
                mutableClients.keys.toList().forEach { id ->
                    mutableState.value = detach(id, keepDrafts = id in retained)
                }
                restored.forEach { (client, _) -> mutableClients[client.address] = client }
                restored.forEach { (client, connection) ->
                    configurations[client.address] = connection
                    onDeviceRegistered(client.address, connection.cacheId)
                }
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

    /** Retire only after storage commits. A replaced client can no longer settle its own HTTP attempt. */
    private fun detach(id: String, keepDrafts: Boolean = false): RemoteState {
        if (observedDevice == id) observeDesktop(null)
        checks.remove(id)?.cancel()
        infoRefreshes.remove(id)?.cancel()
        val priorClient = mutableClients.remove(id)
        configurations.remove(id)
        if (priorClient != null) onDeviceRemoved(id)
        val previous = state.value
        fun belongs(owner: String) = owner.startsWith("$id/")
        val detached = previous.copy(
            sessionStatuses = previous.sessionStatuses.filterKeys { !belongs(it) },
            optimisticSettings = previous.optimisticSettings.filterKeys { !belongs(it) },
            pendingControls = previous.pendingControls.filterKeys { !belongs(it) },
        )
        if (keepDrafts) return detached.copy(attempts = previous.attempts.mapValues { (owner, attempt) ->
            if (belongs(owner) && attempt.delivery == RemoteDelivery.SUBMITTING)
                attempt.copy(delivery = RemoteDelivery.UNKNOWN, scrollSelection = null) else attempt
        })
        val abandoned = previous.attachments.filterKeys(::belongs).values.flatten()
        discardAttachments(abandoned)
        return detached.copy(
            drafts = previous.drafts.filterKeys { !belongs(it) },
            attachments = previous.attachments.filterKeys { !belongs(it) },
            attempts = previous.attempts.filterKeys { !belongs(it) },
            sessionOwners = previous.sessionOwners.filterKeys { !belongs(it) },
            adapterSelections = previous.adapterSelections - id,
            viewedTurns = previous.viewedTurns.filterKeys { !belongs(it) },
            draftPermission = previous.draftPermission?.takeUnless { belongs(it.first) },
        )
    }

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
                val connection = RemoteConnection(savedName, id, token.trim(), cacheId = java.util.UUID.randomUUID().toString())
                connections.save(connection, previous)
                val replaced = previous ?: id
                val detached = detach(replaced, keepDrafts = replaced == id)
                mutableClients[id] = client
                configurations[id] = connection
                onDeviceRegistered(id, connection.cacheId)
                val device = RemoteDevice(id, savedName, client.address)
                val devices = detached.devices
                mutableState.value = detached.copy(
                    devices = if (devices.any { it.id == replaced }) {
                        devices.map { if (it.id == replaced) device else it }
                    } else devices + device,
                )
                // Saving an explicitly submitted connection must not undo a later Back/navigation.
                when {
                    generation == selectionEpoch() -> selectDevice(null)
                    // A user can reopen the outgoing connection during storage I/O. Re-admit
                    // that address before displaying anything from the replacement client.
                    state.value.deviceId == replaced -> selectDevice(id.takeIf { it == replaced })
                }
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
                val detached = detach(id)
                mutableState.value = detached.copy(devices = detached.devices.filterNot { it.id == id })
                if (state.value.deviceId == id) selectDevice(null)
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
                if (!isActive || mutableClients[id] !== client) return@launch
                admitted(id, client, desktop)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* The last known adapter state is the whole fallback. */ }
            finally { if (infoRefreshes[id] === coroutineContext[Job]) infoRefreshes.remove(id) }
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
