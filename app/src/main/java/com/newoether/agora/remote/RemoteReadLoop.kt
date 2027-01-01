package com.newoether.agora.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One subscription owns its retry count. A cancelled visit never reports into the replacement visit. */
internal class RemoteReadLoop(
    private val mutableState: MutableStateFlow<RemoteState>,
    private val sessionCaches: SessionCatalogCaches,
    private val catalogObserver: RemoteCatalogObserver,
    private val deviceDirectory: RemoteDeviceDirectory,
    private val checkSlots: Semaphore,
    private val updateDevice: (String, (RemoteDevice) -> RemoteDevice) -> Unit,
    private val trace: (String, Exception) -> RemoteFailure,
    private val selectionEpoch: () -> Long,
    private val notify: (RemoteNotice) -> Unit,
) {
    suspend fun collect(
        id: String,
        session: RemoteSession?,
        client: FiloClient,
        live: Boolean,
        current: () -> Boolean,
        visible: () -> Boolean,
        publish: suspend (RemoteConversationPage, Boolean) -> Unit,
    ) {
        var consecutiveFailures = 0
        var notifiedFailure: RemoteFailure? = null
        var liveSubscription = live
        do {
            if (mutableState.value.devices.firstOrNull { it.id == id }?.status == RemoteDeviceStatus.ERROR) {
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTING, failure = null) }
            }
            try {
                if (session == null) {
                    val page = client.refreshSessionCatalog(mutableState.value.sessions)
                    if (!current()) return
                    mutableState.value = mutableState.value.copy(
                        sessions = page.sessions, sessionCursor = page.nextCursor,
                        sessionStatuses = mutableState.value.mergeListedSessionStatuses(page),
                        loading = false, failure = null,
                    )
                    sessionCaches.put(id, mutableState.value.selectedAdapter, page.sessions, page.nextCursor)
                } else {
                    if (!liveSubscription) {
                        val page = client.conversation(session.id)
                        val grant = page.access?.capabilities?.intersect(mutableState.value.selectedAdapter.capabilities)
                        val controlsAvailable = grant?.let {
                            it.live || it.idleSend || it.activeSend == "native-steer" || it.stop || it.settings.isNotEmpty()
                        } == true
                        // A fresh session grant can permit idle controls without a live subscription.
                        publish(page, controlsAvailable)
                        if (!current()) return
                        liveSubscription = mutableState.value.capabilities.live
                        if (!liveSubscription && !mutableState.value.awaitingDesktopAccess(session.id)) break
                    }
                    if (liveSubscription) client.events(session.id).collect { page ->
                        if (current()) {
                            publish(page, true)
                            consecutiveFailures = 0
                            notifiedFailure = null
                        }
                    }
                }
                if (!current()) return
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null) }
                if (session == null) catalogObserver.start()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (current()) {
                    val readFailure = trace("read_failed", error)
                    val display = mutableState.value.presentation
                    mutableState.value = mutableState.value.copy(runtime = null, resumingTurn = null, presentation =
                        if (readFailure == RemoteFailure.NETWORK || readFailure == RemoteFailure.SERVICE) display
                        else RemotePresentation(display.model))
                    if (remoteErrorCode(error) in setOf("desktop_unavailable", "adapter_unavailable"))
                        deviceDirectory.sourceUnavailable(id, mutableState.value.selectedAdapter.id)
                    val (failure, reachable) = recover(id, session, client, readFailure, current, publish) ?: return
                    consecutiveFailures++
                    // One interrupted GET may recover on the existing three-second loop.
                    // Health failure and non-network errors remain immediately visible.
                    val recovering = session != null && readFailure == RemoteFailure.NETWORK &&
                        reachable && consecutiveFailures == 1
                    mutableState.value = mutableState.value.copy(loading = false, failure = if (recovering) mutableState.value.failure else failure)
                    if (!recovering && notifiedFailure != failure) {
                        notify(RemoteNotice("read_failed", failure, selectionEpoch(),
                            remoteErrorDetail(error).takeIf { failure == readFailure },
                            remoteErrorCode(error).takeIf { failure == readFailure }))
                        notifiedFailure = failure
                    }
                }
            }
            if (session == null) break
            delay(3000)
        } while (currentCoroutineContext().isActive && visible() && current())
    }

    private data class Recovery(val failure: RemoteFailure, val reachable: Boolean)

    private suspend fun recover(
        id: String, session: RemoteSession?, client: FiloClient, readFailure: RemoteFailure,
        current: () -> Boolean, publish: suspend (RemoteConversationPage, Boolean) -> Unit,
    ): Recovery? {
        // A failed native read is not proof that the device is offline.
        var reachable = false
        if (session != null && readFailure in setOf(RemoteFailure.NETWORK, RemoteFailure.SERVICE)) {
            try {
                // Read the same original owner when subscription fails; never admit another host.
                publish(client.conversation(session.id), false)
                if (!current()) return null
                reachable = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (snapshotError: Exception) {
                if (!current()) return null
                trace("read_snapshot_failed", snapshotError)
            }
        }
        val failure = if (readFailure == RemoteFailure.NETWORK && !reachable) {
            updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTING, failure = null) }
            try {
                val connection = deviceDirectory.clients[id] ?: return null
                val desktop = checkSlots.withPermit { connection.connect() }
                if (!current()) return null
                deviceDirectory.admitted(id, connection, desktop)
                if (!current()) return null
                deviceDirectory.observeDesktop(id)
                reachable = true
                RemoteFailure.SERVICE
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (healthError: Exception) {
                if (!current()) return null
                val healthFailure = trace("read_health_failed", healthError)
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.ERROR, failure = healthFailure,
                    desktopStatus = RemoteDeviceStatus.IDLE) }
                healthFailure
            }
        } else {
            if (readFailure == RemoteFailure.AUTHENTICATION) {
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.ERROR, failure = readFailure,
                    desktopStatus = RemoteDeviceStatus.IDLE) }
            } else if (readFailure in setOf(RemoteFailure.SERVICE, RemoteFailure.PROTOCOL,
                    RemoteFailure.SESSION_BUSY, RemoteFailure.CONTENT_TOO_LARGE)) {
                updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null) }
            }
            if (readFailure == RemoteFailure.NETWORK) RemoteFailure.SERVICE else readFailure
        }
        return Recovery(failure, reachable)
    }
}
