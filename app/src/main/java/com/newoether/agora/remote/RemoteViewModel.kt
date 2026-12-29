package com.newoether.agora.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.newoether.agora.diagnostics.DeveloperDiagnostics
import com.newoether.agora.diagnostics.DiagnosticRequestContext
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

/** Remote owns saved connections and presentation; native Codex owns durable execution. */
internal class RemoteViewModel(
    private val connections: RemoteConnectionStore,
    private val imageStore: com.newoether.agora.tool.ToolImageStore? = null,
    private val imageCache: RemoteImageCache? = null,
    projectionDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    private val attachmentStore: RemoteAttachmentStore? = null,
    modelCatalogStore: RemoteModelCatalogStore? = null,
    notifications: RemoteTurnNotifications? = null,
    formatRetry: (RemoteRetry) -> String? = { null },
    createClient: (String, String) -> FiloClient = { address, token -> FiloClient(address, token) },
) : ViewModel() {
    private val mutableState = MutableStateFlow(RemoteState())
    private val attachmentDrafts = RemoteAttachmentDrafts(attachmentStore, viewModelScope, mutableState) { owner, error ->
        if (state.value.owner == owner) trace("attachment_failed", error)
    }
    fun addAttachments(owner: String, uris: List<android.net.Uri>): kotlinx.coroutines.Job? = attachmentDrafts.add(owner, uris)
    fun removeAttachment(owner: String, id: String) = attachmentDrafts.remove(owner, id)
    fun retryAttachment(owner: String, id: String) = attachmentDrafts.retry(owner, id)
    val state = mutableState.asStateFlow()
    private val noticeChannel = Channel<RemoteNotice>(Channel.BUFFERED)
    val notices = noticeChannel.receiveAsFlow()
    val files = RemoteFileAccess(viewModelScope, state, ::clientFor)
    private val hydration = RemoteMessageHydration(state, { owner, cursor ->
        val snapshot = state.value
        if (snapshot.payloadOwner != owner) throw CancellationException()
        val client = clientFor(snapshot) ?: throw CancellationException()
        client.conversation(snapshot.session!!.id, cursor)
    }, { trace("payload_failed", it) }, { owner, request ->
        val snapshot = state.value
        if (snapshot.payloadOwner != owner) throw CancellationException()
        val client = clientFor(snapshot) ?: throw CancellationException()
        val store = imageStore ?: throw java.io.IOException("Image storage is unavailable")
        val cache = imageCache ?: throw java.io.IOException("Image cache is unavailable")
        val identity = request.displayLink?.let { "link:$it" } ?: "revision:${request.revision}"
        cache.loadShared(viewModelScope, remoteIdentity(files.attachmentScope(client), owner, request.id, identity,
            request.imageIndex.toString())) {
            client.image(snapshot.session!!.id, request, store::persistStream)
        }
    }, projectionDispatcher = projectionDispatcher, formatRetry = formatRetry)
    private val historyMutation = kotlinx.coroutines.sync.Mutex()
    private fun payloadOwner(owner: String): String = state.value.takeIf { it.owner == owner }?.payloadOwner
        ?: throw CancellationException()
    fun cachedMessage(payloadOwner: String, id: String) = state.value.messageGroups.firstOrNull { it.stub.id == id }
        ?.let { hydration.cachedMessage(payloadOwner, it) }
    fun observeMessage(payloadOwner: String, id: String) = hydration.observeMessage(payloadOwner, id)
    suspend fun loadToolDetail(owner: String, segment: com.newoether.agora.model.MessageSegment) =
        loadRemoteToolDetail(state, owner, segment, { selectionEpoch }, ::clientFor, ::sameSource)
    suspend fun loadToolImage(payloadOwner: String, id: String, revision: String) =
        hydration.loadToolImage(payloadOwner, id, revision)
    suspend fun searchMessages(payloadOwner: String, ids: List<String>) = try {
        hydration.loadMessages(payloadOwner, ids)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { trace("payload_failed", error); emptyList() }
    private val scrollRequests = ScrollRequestCoordinator()
    val animatedScrollRequest = scrollRequests.request
    fun completeAnimatedScroll(id: Long) = scrollRequests.complete(id)
    private val checkSlots = Semaphore(2)
    private var epoch = 0L
    private var selectionEpoch = 0L
    private var visible = false
    private var polling: Job? = null
    private var paging: Job? = null
    private var statusPolling: Job? = null
    private var visibleSessions: List<String> = emptyList()
    private val sessionCaches = SessionCatalogCaches()
    private val catalogs = RemoteModelLoader(viewModelScope, mutableState, modelCatalogStore, ::sameSource) { error, notify ->
        trace("models_failed", error, notify)
    }
    private val createdAt = System.nanoTime()
    private val diagnosticContext = DiagnosticRequestContext(
        requestId = UUID.randomUUID().toString(), provider = "Filo", model = "Codex", requestKind = "remote",
    )
    private val deviceDirectory = RemoteDeviceDirectory(
        connections = connections,
        scope = viewModelScope,
        mutableState = mutableState,
        checkSlots = checkSlots,
        createClient = createClient,
        selectionEpoch = { selectionEpoch },
        selectDevice = ::selectDevice,
        refresh = ::refresh,
        updateDevice = ::updateDevice,
        sourcesChanged = ::sourcesChanged,
        report = { stage, error -> trace(stage, error) },
        onDeviceRegistered = files::registerDevice,
        onDeviceRemoved = ::forgetDevice,
        discardAttachments = attachmentDrafts::reclaim,
    )
    private fun forgetDevice(id: String) {
        sessionCaches.forgetDevice(id)
        catalogs.forgetDevice(id)
        hydration.forgetDevice(id)
        controls.forgetDevice(id)
        files.forgetDevice(id)
        scopedClients.keys.removeAll { it.first.address == id }
    }
    private val clients get() = deviceDirectory.clients
    private val scopedClients = mutableMapOf<Pair<FiloClient, RemoteAccessPath>, FiloClient>()
    private val scopedOrigins = java.util.WeakHashMap<FiloClient, FiloClient>()
    private fun clientFor(snapshot: RemoteState): FiloClient? {
        val base = clients[snapshot.deviceId] ?: return null
        val access = snapshot.accessPath ?: return base
        scopedClients.keys.removeAll { it.first !== base || it.second != access }
        return scopedClients.getOrPut(base to access) { base.scoped(access).also { scopedOrigins[it] = base } }
    }
    private fun sameConnection(id: String?, client: FiloClient): Boolean =
        clients[id]?.let { it === client || scopedOrigins[client] === it } == true
    private fun sameSource(snapshot: RemoteState, client: FiloClient): Boolean {
        if (!sameConnection(snapshot.deviceId, client)) return false
        if (snapshot.selectedAdapter.legacy) return state.value.devices.firstOrNull {
            it.id == snapshot.deviceId }?.multiAdapter != true
        val current = state.value.devices.firstOrNull { it.id == snapshot.deviceId }?.adapters
            ?.firstOrNull { it.id == snapshot.selectedAdapter.id } ?: return false
        return current.nativeScopeId.isNotBlank() && current.nativeScopeId == snapshot.selectedAdapter.nativeScopeId
    }
    private val settingsMutation = RemoteSettingsMutation(
        scope = viewModelScope, mutableState = mutableState,
        clientForState = ::clientFor, connectionForDevice = { clients[it] }, sameSource = ::sameSource,
        selectionEpoch = { selectionEpoch }, readEpoch = { epoch },
        acceptPage = { client, id, generation, page -> applyPage(client, id, generation, page, confirmedSettings = true) },
        readsSettled = { refresh(preserveRuntime = true, refreshInfo = false) }, report = { trace("control_failed", it) },
    )
    private val controls = RemoteControl(viewModelScope, mutableState, ::clientFor, ::sameSource,
        settingsMutation::hasConflict, { selectionEpoch }, { trace("control_failed", it) })
    val regenerationTransitions get() = controls.replacements
    val branchSwitches get() = controls.branches
    private val submission = RemoteSubmission(
        viewModelScope, mutableState, ::clientFor, ::sameSource, { selectionEpoch }, { visible }, ::refresh,
        attachmentStore, scrollRequests, { stage, error, notify -> trace(stage, error, notify) },
        { noticeChannel.trySend(it) }, settingsMutation::hasConflict,
    )

    val notificationNavigator = RemoteNotificationNavigator(
        state, clients::get, { selectionEpoch }, deviceDirectory::admitted,
        ::selectDevice, ::selectAdapter, ::selectSession,
    )
    init { trace("owner_created"); restoreConnections() }
    private fun trace(stage: String, error: Exception? = null, notify: Boolean = true): RemoteFailure? {
        val failure = error?.let(::classifyRemoteFailure)
        if (failure != null && notify) noticeChannel.trySend(RemoteNotice(stage, failure, selectionEpoch, remoteErrorDetail(error), remoteErrorCode(error)))
        val suffix = if (failure == null) "" else ".${failure.name}.${error.javaClass.simpleName}"
        // Preserve the existing privacy wrapper and diagnostic logging preferences.
        if (failure != null) runCatching {
            com.newoether.agora.util.DebugLog.w("AgoraRemote", "remote.$stage$suffix" +
                (if (error is FiloHttpException) " code=${error.status}" else "") +
                " cause=${error.cause?.javaClass?.simpleName.orEmpty()}")
        }
        DeveloperDiagnostics.recordHttpStage(diagnosticContext, "remote.$stage$suffix",
            (System.nanoTime() - createdAt) / 1_000_000,
            "addresses=${state.value.devices.size}" + if (error is FiloHttpException) " code=${error.status}" else "")
        return failure
    }
    fun isNoticeCurrent(notice: RemoteNotice): Boolean = notice.selection == selectionEpoch
    fun retryNotice(notice: RemoteNotice) {
        if (!isNoticeCurrent(notice)) return
        when (notice.stage) {
            "restore_failed" -> restoreConnections()
            "page_failed" -> loadMore()
            "payload_failed" -> mutableState.value = state.value.copy(hydrationRevision = state.value.hydrationRevision + 1)
            "models_failed" -> refreshModels()
            "check_failed", "read_failed" -> retryConnection()
        }
    }

    override fun onCleared() {
        trace("owner_cleared")
        attachmentDrafts.reclaim(state.value.attachments.values.flatten())
        noticeChannel.close()
        super.onCleared()
    }
    fun restoreConnections() = deviceDirectory.restoreConnections()
    suspend fun usage(): RemoteUsage? {
        val snapshot = state.value
        if (!snapshot.capabilities.usage) return null
        val selected = selectionEpoch
        return try { clientFor(snapshot)?.usage()?.takeIf { selected == selectionEpoch } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { if (selected == selectionEpoch) trace("usage_failed", error); null }
    }
    fun addDevice() = editDevice(null)
    fun editorConnection(): RemoteConnection? = deviceDirectory.editorConnection()
    fun editDevice(id: String?) {
        if (state.value.saving || state.value.restoring || (id != null && id !in clients)) return
        selectionEpoch++
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
        invalidateReads()
        mutableState.value = state.value.copy(deviceId = null, session = null, addingDevice = true,
            editedDeviceId = id, storageError = false, failure = null, lastKnownModel = null)
    }
    fun saveDevice(address: String, token: String, name: String? = null) =
        deviceDirectory.saveDevice(address, token, name)
    fun removeDevice(id: String) = deviceDirectory.removeDevice(id)
    private fun updateDevice(id: String, update: (RemoteDevice) -> RemoteDevice) {
        mutableState.value = state.value.copy(devices = state.value.devices.map { if (it.id == id) update(it) else it })
    }
    fun selectDevice(id: String?) {
        if (id != null && id !in clients) return
        resetPresentation()
        selectionEpoch++
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
        invalidateReads()
        catalogs.cancel()
        mutableState.value = state.value.copy(deviceId = id, addingDevice = false, editedDeviceId = null,
            sessions = emptyList(), sessionCursor = null, otherTerminals = null,
            session = null, nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null,
            runtime = null, lastKnownModel = null, models = emptyList(), modelsLoading = false, cachedModelsOnly = false, composerFocusOwner = null,
            draftSessionId = null, draftSettings = RemoteSettings())
        val current = state.value
        val selectedSource = current.selectedAdapter
        mutableState.value = current.copy(adapterSelections = if (id != null &&
            current.devices.firstOrNull { it.id == id }?.multiAdapter == true && id !in current.adapterSelections)
            current.adapterSelections + (id to selectedSource.id) else current.adapterSelections)
        // Repaint the last catalog for this tab immediately; the refresh below replaces it silently.
        if (id != null && state.value.capabilities.history) sessionCaches.get(id, state.value.selectedAdapter, state.value.devices)?.let { mutableState.value = state.value.copy(sessions = it.sessions, sessionCursor = it.cursor) }
        refresh()
    }
    private fun sourcesChanged(id: String, previous: List<RemoteAdapter>, wasMulti: Boolean) {
        val snapshot = state.value
        if (snapshot.deviceId != id) return
        val current = snapshot.selectedAdapter
        val old = previous.firstOrNull { it.id == current.id }
        val multi = snapshot.devices.firstOrNull { it.id == id }?.multiAdapter == true
        val scopeChanged = multi && old != null && old.nativeScopeId != current.nativeScopeId
        val terminalChange = snapshot.session == null && current.isOpenCodeTerminal &&
            previous.filter { it.isOpenCodeTerminal }.map { it.id } != snapshot.terminalSources.map { it.id }
        if (terminalChange && snapshot.terminalSources.none { it.id == current.id }) {
            snapshot.terminalSources.firstOrNull()?.let { selectAdapter(it.id); return }
        }
        if (scopeChanged || wasMulti != multi || terminalChange) {
            if (multi && id !in snapshot.adapterSelections) mutableState.value = snapshot.copy(
                adapterSelections = snapshot.adapterSelections + (id to current.id))
            selectDevice(id)
        }
    }
    fun selectAdapter(id: String) {
        val snapshot = state.value
        val device = snapshot.deviceId ?: return
        if (snapshot.selectedAdapter.id == id || snapshot.devices.firstOrNull { it.id == device }
                ?.adapters.orEmpty().none { it.id == id }) return
        mutableState.value = snapshot.copy(adapterSelections = snapshot.adapterSelections + (device to id))
        selectDevice(device)
    }
    fun selectSession(session: RemoteSession?) {
        if (session?.terminalRoute != null) mutableState.value = state.value.forCatalogRow(session) ?: return
        resetPresentation()
        selectionEpoch++
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
        invalidateReads()
        catalogs.cancel()
        mutableState.value = state.value.copy(modelsLoading = false)
        mutableState.value = state.value.copy(session = session, nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null, runtime = null, lastKnownModel = null, composerFocusOwner = null,
            draftSessionId = null, draftSettings = RemoteSettings())
        refresh()
    }
    init {
        notifications?.watch(viewModelScope, { state.value }, { visible }, ::clientFor) { statuses ->
            val snapshot = state.value
            val merged = snapshot.sessionStatuses.toMutableMap()
            for (item in statuses) {
                if (visible && snapshot.session?.id == item.id) continue
                val key = snapshot.sessionKey(item.id)
                merged[key] = reconcileRemoteSessionStatus(merged[key], item)
            }
            mutableState.value = snapshot.copy(sessionStatuses = merged)
        }
    }
    private fun resetPresentation() {
        scrollRequests.clear()
        regenerationTransitions.abortCurrent()
        branchSwitches.abortCurrent()
    }
    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        trace(if (value) "visible" else "hidden")
        if (value) refresh() else {
            resetPresentation()
            invalidateReads()
            catalogs.cancel()
            mutableState.value = state.value.copy(modelsLoading = false)
        }
    }
    private fun invalidateReads(preserveRuntime: Boolean = false) {
        hydration.resetStreaming()
        epoch++
        polling?.cancel()
        paging?.cancel()
        statusPolling?.cancel()
        deviceDirectory.observeDesktop(null)
        // Suspend control readiness, not the last native presentation. Reconnecting is not completion.
        mutableState.value = state.value.copy(loading = false, loadingMore = false,
            runtime = state.value.runtime.takeIf { preserveRuntime }, hydrationEnabled = preserveRuntime && state.value.hydrationEnabled)
    }

    /**
     * Re-reads the device's model catalog, e.g. when the model menu opens, so a model published
     * while the page stayed open appears without reconnecting. The current list stays shown meanwhile.
     */
    fun refreshModels() {
        val id = state.value.deviceId ?: return
        if (!state.value.capabilities.models) return
        val client = clientFor(state.value) ?: return
        if (!visible || state.value.devices.firstOrNull { it.id == id }?.status != RemoteDeviceStatus.CONNECTED) return
        catalogs.load(id, client, notifyFailure = true)
    }

    fun refresh() = refresh(preserveRuntime = false, refreshInfo = false)

    /**
     * A user-triggered refresh (pull-to-refresh, retry) re-reads /v1/info once, so every adapter
     * entry shows its current state instead of whatever the page last observed.
     */
    fun refreshNow() = refresh(preserveRuntime = false, refreshInfo = true)
    fun retryConnection() {
        val snapshot = state.value
        if (!visible || snapshot.restoring || snapshot.addingDevice || snapshot.loading) return
        if (snapshot.isDraft) {
            val id = snapshot.deviceId ?: return
            mutableState.value = snapshot.copy(loading = true)
            deviceDirectory.checkDevice(id)
        } else refreshNow()
    }
    private fun refresh(preserveRuntime: Boolean, refreshInfo: Boolean) {
        if (!visible || state.value.restoring || state.value.addingDevice) return
        if (state.value.isDraft) {
            val draft = state.value
            val id = draft.deviceId ?: return
            deviceDirectory.observeDesktop(id)
            if ((!draft.selectedAdapter.legacy || draft.models.isEmpty()) &&
                draft.devices.any { it.id == id && it.status == RemoteDeviceStatus.CONNECTED }) {
                clientFor(draft)?.let { catalogs.load(id, it) }
            }
            return
        }
        invalidateReads(preserveRuntime)
        val id = state.value.deviceId
        if (id == null) {
            clients.keys.forEach(deviceDirectory::checkDevice)
            return
        }
        val client = clientFor(state.value) ?: return
        if (state.value.devices.firstOrNull { it.id == id }?.status != RemoteDeviceStatus.CONNECTED) {
            mutableState.value = state.value.copy(loading = true)
            deviceDirectory.checkDevice(id)
            return
        }
        deviceDirectory.observeDesktop(id)
        if (refreshInfo) deviceDirectory.refreshAdapters(id)
        val generation = epoch
        val session = state.value.session
        if (session == null && state.value.terminalSources.size > 1) {
            mutableState.value = state.value.copy(loading = !preserveRuntime)
            startSessionStatusReads()
            return
        }
        val capabilities = state.value.capabilities
        if (!capabilities.history) {
            mutableState.value = state.value.copy(loading = false, sessions = emptyList(), failure = null)
            return
        }
        if (!preserveRuntime || state.value.models.isEmpty()) catalogs.load(id, client)
        mutableState.value = state.value.copy(loading = !preserveRuntime)
        polling = viewModelScope.launch {
            var consecutiveFailures = 0
            var notifiedFailure: RemoteFailure? = null
            var liveSubscription = capabilities.live
            do {
                if (state.value.devices.firstOrNull { it.id == id }?.status == RemoteDeviceStatus.ERROR) {
                    updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTING, failure = null) }
                }
                try {
                    if (session == null) {
                        val page = client.refreshSessionCatalog(state.value.sessions)
                        if (generation != epoch) return@launch
                        mutableState.value = state.value.copy(
                            sessions = page.sessions, sessionCursor = page.nextCursor,
                            sessionStatuses = state.value.mergeListedSessionStatuses(id, page),
                            loading = false, failure = null,
                        )
                        sessionCaches.put(id, state.value.selectedAdapter, page.sessions, page.nextCursor)
                    } else {
                        if (!liveSubscription) {
                            val page = client.conversation(session.id)
                            val grant = page.access?.capabilities?.intersect(state.value.selectedAdapter.capabilities)
                            val controlsAvailable = grant?.let {
                                it.live || it.idleSend || it.activeSend == "native-steer" || it.stop || it.settings.isNotEmpty()
                            } == true
                            // A fresh session grant can permit idle controls without a live subscription.
                            applyPage(client, session.id, generation, page, controlReady = controlsAvailable)
                            if (generation != epoch) return@launch
                            liveSubscription = state.value.capabilities.live
                            if (!liveSubscription && !state.value.awaitingDesktopAccess(session.id)) break
                        }
                        if (liveSubscription) client.events(session.id).collect { page ->
                            if (generation == epoch) {
                                applyPage(client, session.id, generation, page)
                                consecutiveFailures = 0
                                notifiedFailure = null
                            }
                        }
                    }
                    if (generation != epoch) return@launch
                    updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null) }
                    if (session == null) startSessionStatusReads()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    if (generation == epoch) {
                        val readFailure = requireNotNull(trace("read_failed", error, notify = false))
                        mutableState.value = state.value.copy(runtime = null)
                        if (remoteErrorCode(error) in setOf("desktop_unavailable", "adapter_unavailable"))
                            deviceDirectory.sourceUnavailable(id, state.value.selectedAdapter.id)
                        // A failed native read is not proof that the device is offline.
                        var reachable = false
                        if (session != null && readFailure in setOf(RemoteFailure.NETWORK, RemoteFailure.SERVICE)) {
                            try {
                                // Read the same original owner when subscription fails; never admit another host.
                                applyPage(client, session.id, generation, client.conversation(session.id), controlReady = false)
                                if (generation != epoch) return@launch
                                reachable = true
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (snapshotError: Exception) {
                                if (generation != epoch) return@launch
                                trace("read_snapshot_failed", snapshotError, notify = false)
                            }
                        }
                        val failure = if (readFailure == RemoteFailure.NETWORK && !reachable) {
                            updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTING, failure = null) }
                            try {
                                val connection = clients[id] ?: return@launch
                                val desktop = checkSlots.withPermit { connection.connect() }
                                if (generation != epoch) return@launch
                                deviceDirectory.admitted(id, connection, desktop)
                                if (generation != epoch) return@launch
                                deviceDirectory.observeDesktop(id)
                                reachable = true
                                RemoteFailure.SERVICE
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (healthError: Exception) {
                                if (generation != epoch) return@launch
                                val healthFailure = requireNotNull(trace("read_health_failed", healthError, notify = false))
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
                        consecutiveFailures++
                        // One interrupted GET may recover on the existing three-second loop.
                        // Health failure and non-network errors remain immediately visible.
                        val recovering = session != null && readFailure == RemoteFailure.NETWORK &&
                            reachable && consecutiveFailures == 1
                        mutableState.value = state.value.copy(loading = false, failure = if (recovering) state.value.failure else failure)
                        if (!recovering && notifiedFailure != failure) {
                            noticeChannel.trySend(RemoteNotice("read_failed", failure, selectionEpoch,
                                remoteErrorDetail(error).takeIf { failure == readFailure },
                                remoteErrorCode(error).takeIf { failure == readFailure }))
                            notifiedFailure = failure
                        }
                    }
                }
                if (session == null) break
                delay(3000)
            } while (isActive && visible && generation == epoch)
        }
    }
    private suspend fun applyPage(
        client: FiloClient, sessionId: String, generation: Long, page: RemoteConversationPage,
        controlReady: Boolean = true, confirmedSettings: Boolean = false,
    ) {
        if (generation != epoch || state.value.session?.id != sessionId) return
        if (state.value.withPageAccess(page.access).owner == null) return
        val settingsVersion = settingsMutation.snapshotVersion()
        val owner = state.value.owner ?: return
        val window = liveHistoryWindow(state.value.nodes, cachePage(payloadOwner(owner), page, live = true),
            state.value.withPageAccess(page.access).controls.messageActions, branchSwitches.loadingTarget(owner)) { cursor ->
            val raw = client.conversation(sessionId, cursor)
            if (generation != epoch) throw CancellationException()
            cachePage(payloadOwner(owner), raw, live = false)
        }
        if (generation != epoch) return
        historyMutation.withLock {
            if (generation != epoch) return
            val nodes = window.applyTo(state.value.nodes, opening = state.value.nodes.isEmpty() && !state.value.hydrationEnabled)
            val runtime = page.runtime?.takeUnless { it.compacting && (!controlReady || !state.value.withPageAccess(page.access).verifiedSessionAccess) }
            val groups = state.value.projectRemoteSnapshot(nodes, runtime)
            for (chunk in window.pages.asReversed()) hydration.accept(payloadOwner(owner), chunk, groups, live = false)
            if (generation != epoch) return
            // History hydration can suspend. Publish the grant and its runtime together,
            // so the composer cannot steer with a binding from a different snapshot.
            val admitted = state.value.withPageAccess(page.access)
            val settingsKey = admitted.settingsKey ?: owner
            val acceptsSettings = confirmedSettings || settingsMutation.acceptsSnapshot(settingsVersion, settingsKey)
            val previousRuntime = settingsMutation.confirmedRuntime(settingsKey) ?: state.value.runtime
            // A native estimate belongs to the exact model and tool switches that produced it.
            val context = previousRuntime?.takeIf { it.composer != null } ?: page.runtime
            val nativeRuntime = if (acceptsSettings) page.runtime else page.runtime?.copy(
                model = previousRuntime?.model ?: state.value.lastKnownModel,
                effort = previousRuntime?.effort, serviceTier = previousRuntime?.serviceTier,
                serviceTierKnown = previousRuntime?.serviceTierKnown == true, composer = previousRuntime?.composer,
                contextTokens = context?.contextTokens, contextWindow = context?.contextWindow,
                contextBreakdown = context?.contextBreakdown,
                permission = previousRuntime?.permission, pendingPermission = previousRuntime?.pendingPermission,
            )
            if (acceptsSettings && !confirmedSettings) settingsMutation.observeRuntime(admitted, nativeRuntime)
            submission.publishPage(admitted.copy(
                nodes = nodes, messageGroups = groups, hydrationEnabled = visible,
                historyCursor = if (window.replace) window.pages.last().nextCursor else state.value.historyCursor,
                queued = page.queued, loading = false, failure = null,
                session = admitted.session?.let { it.copy(title = nativeRuntime?.title ?: it.title, agents = page.agents ?: it.agents) },
                sessions = state.value.sessions.map { current ->
                    if (current.id == sessionId && nativeRuntime?.title != null) current.copy(title = nativeRuntime.title) else current
                },
                runtime = nativeRuntime.takeIf { controlReady },
                lastKnownModel = nativeRuntime?.model ?: state.value.lastKnownModel,
            ), page.inputReceipts)
            scrollRequests.followRemoteCompact(admitted, state.value)
            if (branchSwitches.request.value?.conversationId != owner) {
                scrollRequests.followRemoteQuestionReply(admitted, state.value, hydration)
            }
        }
        state.value.deviceId?.let { id -> updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null) } }
        deviceDirectory.observeDesktop(state.value.deviceId.takeIf { visible })
        controls.settle(page.runtime)
        page.runtime?.takeIf { it.status in setOf("idle", "active", "running", "ready") || it.completedTurnId != null }?.let { runtime ->
            val key = state.value.sessionKey(sessionId)
            val incomingStatus = RemoteSessionStatus(sessionId, if (runtime.isRunning) "active" else runtime.status.takeIf { it in setOf("idle", "active", "running", "ready") },
                runtime.activeTurnId, runtime.completedTurnId, requestId = runtime.question?.id, approval = runtime.question?.approval != null)
            mutableState.value = state.value.copy(sessionStatuses = state.value.sessionStatuses +
                (key to reconcileRemoteSessionStatus(state.value.sessionStatuses[key], incomingStatus)))
        }
        page.runtime?.completedTurnId?.let { turn ->
            val address = state.value.deviceId ?: return@let
            val key = state.value.session?.let { state.value.canonicalOwner(it) } ?: return@let
            val storedSession = if (state.value.selectedAdapter.legacy) sessionId else "@canonical/" +
                remoteIdentity(state.value.session!!.access?.nativeScopeId.orEmpty(),
                    state.value.session!!.access?.canonicalSessionRef.orEmpty())
            if (visible && state.value.viewedTurns[key] != turn) {
                mutableState.value = state.value.copy(viewedTurns = state.value.viewedTurns + (key to turn))
                viewModelScope.launch {
                    try { connections.markViewed(address, storedSession, turn) }
                    catch (error: Exception) {
                        if (error is CancellationException) throw error
                        trace("mark_viewed_failed", error)
                        mutableState.value = state.value.copy(storageError = true)
                    }
                }
            }
        }
    }
    suspend fun observeAgentStatuses(owner: String, ids: List<String>) =
        watchRemoteAgentStatuses(mutableState, owner, ids, ::clientFor)
    fun observeSessions(deviceId: String, ids: List<String>) {
        if (state.value.deviceId != deviceId || state.value.session != null || state.value.terminalSources.size > 1) return
        val allowed = state.value.sessions.map { it.id }.toSet()
        val next = ids.distinct().filter { it in allowed }.take(12)
        if (next == visibleSessions && statusPolling?.isActive == true) return
        visibleSessions = next
        startSessionStatusReads()
    }
    private fun startSessionStatusReads() {
        statusPolling?.cancel()
        val snapshot = state.value
        if (!visible || snapshot.session != null || snapshot.addingDevice) return
        val address = snapshot.deviceId ?: return
        if (snapshot.devices.firstOrNull { it.id == address }?.status != RemoteDeviceStatus.CONNECTED) return
        if (snapshot.terminalSources.size > 1) {
            val base = clients[address] ?: return
            val selected = selectionEpoch
            statusPolling = viewModelScope.launch {
                watchTerminalSections(base, mutableState,
                    { isActive && visible && selected == selectionEpoch && clients[address] === base },
                    { trace("session_status_failed", it, notify = false) })
            }
            return
        }
        if (!snapshot.canRead) return
        val client = clientFor(snapshot) ?: return
        deviceDirectory.observeDesktop(address)
        val ids = visibleSessions.filter { id -> snapshot.sessions.any { it.id == id } }
        if (ids.isEmpty()) return
        val selected = selectionEpoch
        statusPolling = viewModelScope.launch {
            watchVisibleSessionPages(address, ids, client, mutableState,
                { isActive && visible && selected == selectionEpoch && sameConnection(address, client) },
                { trace("session_status_failed", it) })
        }
    }
    fun newSession() {
        val snapshot = state.value
        if (!snapshot.canCreate || snapshot.deviceId !in clients || snapshot.isDraft || snapshot.controlling) return
        resetPresentation()
        selectionEpoch++
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null, stoppingTurnEnded = false)
        invalidateReads()
        val id = UUID.randomUUID().toString()
        // A local composer identity survives promotion to the first native session.
        mutableState.value = state.value.copy(
            session = RemoteSession(id, "", "", 0), draftSessionId = id, draftSettings = RemoteSettings(),
            nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null,
            lastKnownModel = null, composerFocusOwner = snapshot.sessionKey(id),
        )
        refresh()
    }
    fun completeComposerFocus(owner: String) {
        if (state.value.composerFocusOwner == owner) mutableState.value = state.value.copy(composerFocusOwner = null)
    }
    fun setModel(model: String) = settingsMutation.afterSettings { chooseModel(model) }
    private fun chooseModel(model: String) {
        val snapshot = state.value
        val session = snapshot.session ?: return
        val available = snapshot.models.firstOrNull { it.id == model } ?: return
        if (!snapshot.canChooseModel || model == snapshot.selectedModel) return
        val settings = snapshot.selectModelSettings(available)
        if (snapshot.isDraft) {
            mutableState.value = snapshot.copy(draftSettings = settings)
        } else {
            val selected = selectionEpoch
            controls.run { client ->
                if (available.reasoningEfforts == null && available.serviceTiers == null) {
                    client.setModel(session.id, model)
                    if (selected == selectionEpoch) refresh()
                } else settingsMutation.changeModel(client, session.id, settings, snapshot)
            }
        }
    }
    fun updateComposer(owner: String, change: RemoteSettings) = settingsMutation.updateComposer(owner, change)
    suspend fun composerPreview(owner: String, model: String) = settingsMutation.composerPreview(owner, model)
    suspend fun composerTools(owner: String, model: String) = settingsMutation.composerTools(owner, model)
    fun setThinkingEnabled(enabled: Boolean) = settingsMutation.setThinkingEnabled(enabled)
    fun setThinkingLevel(effort: String) = settingsMutation.setThinkingLevel(effort)
    fun setServiceTierEnabled(enabled: Boolean) = settingsMutation.setServiceTierEnabled(enabled)
    fun setServiceTier(tier: String?) = settingsMutation.setServiceTier(tier)
    fun answer(owner: String, reply: RemoteQuestionReply) = controls.answer(owner, reply)
    fun desktopControl(mode: String?) = if (mode == null) controls.compact(::refresh) else settingsMutation.setPermission(mode)
    fun messageAction(owner: String, row: String, grant: RemoteMessageActions, action: String,
        text: String? = null, done: (Boolean) -> Unit = {}) =
        controls.messageAction(owner, row, grant, action, text, ::refresh, ::selectSession, done)
    fun stop() {
        val snapshot = state.value
        val session = snapshot.session ?: return
        if (!snapshot.canStop || snapshot.runtime?.isRunning != true || settingsMutation.hasConflict(snapshot)) return
        val turn = snapshot.runtime.activeTurnId ?: return
        controls.run(stoppingTurnId = turn) { client -> client.stop(session.id, turn) }
    }
    fun renameCurrent(owner: String, name: String) = controls.renameCurrent(owner, name) {
        sessionCaches.put(it.deviceId, it.selectedAdapter, it.sessions, it.sessionCursor)
    }
    fun renameTerminal(row: RemoteSession, name: String) {
        if (row.terminalRoute == null || state.value.session != null || state.value.controlling) return
        mutableState.value = state.value.forCatalogRow(row) ?: return
        renameSession(row.id, name)
    }
    fun renameSession(id: String, name: String) {
        val snapshot = state.value
        val selected = snapshot.sessions.firstOrNull { it.id == id } ?: return
        if (name.isBlank() || name.length > 4096 || !snapshot.capabilitiesFor(selected).rename) return
        manageSession(id) { it.rename(id, name) }
    }
    fun archiveSession(id: String, restore: Boolean = false) {
        val snapshot = state.value
        val selected = snapshot.sessions.firstOrNull { it.id == id } ?: return
        if (!snapshot.capabilitiesFor(selected).archive || (selected.status == "archived") != restore) return
        if (restore && !snapshot.capabilitiesFor(selected).controlsFor(snapshot.selectedAdapter.id).restore) return
        manageSession(id) { it.changeArchive(selected, restore) }
    }
    private fun manageSession(id: String, operation: suspend (FiloClient) -> RemoteSession?) {
        val snapshot = state.value
        if (snapshot.session != null || snapshot.controlling || snapshot.sessions.none { it.id == id }) return
        val selected = selectionEpoch
        invalidateReads()
        val target = snapshot.copy(session = snapshot.sessions.first { it.id == id })
        controls.run(snapshot = target, clientOverride = clientFor(target)) { client ->
            try {
                val live = client.managementClient(snapshot, id)
                if (selected != selectionEpoch || !sameConnection(snapshot.deviceId, client)) return@run
                val updated = operation(live)
                if (selected != selectionEpoch || !sameConnection(snapshot.deviceId, client)) return@run
                val managed = snapshot.sessions.first { it.id == id }
                mutableState.value = state.value.afterManagement(managed, updated)
                sessionCaches.put(snapshot.deviceId, snapshot.selectedAdapter, state.value.sessions, state.value.sessionCursor)
                if (managed.status == "archived") refresh()
            } finally { if (selected == selectionEpoch) startSessionStatusReads() }
        }
    }
    suspend fun fillOpeningHistory(owner: String) {
        if (state.value.owner != owner || state.value.historyCursor == null || state.value.error) return
        loadMore()
        paging?.join()
    }
    fun loadMore() {
        if (paging?.isActive == true || state.value.loading) return
        val snapshot = state.value
        if (!snapshot.selectedAdapter.legacy && snapshot.session != null && !snapshot.verifiedSessionAccess) return
        val client = clientFor(snapshot) ?: return
        val cursor = (if (snapshot.session != null) snapshot.historyCursor else snapshot.sessionCursor) ?: return
        val generation = epoch
        mutableState.value = state.value.copy(loadingMore = true)
        paging = viewModelScope.launch {
            try {
                if (snapshot.session != null) {
                    prependPage(client, snapshot.session.id, generation, cursor)
                } else {
                    val page = client.sessions(cursor)
                    require(page.nextCursor != cursor) { "Filo session cursor did not advance" }
                    if (generation == epoch) {
                        val sessions = (state.value.sessions + page.sessions).distinctBy { it.id }
                        mutableState.value = state.value.copy(
                            sessions = sessions,
                            sessionStatuses = state.value.mergeListedSessionStatuses(requireNotNull(snapshot.deviceId), page),
                            sessionCursor = page.nextCursor, failure = null,
                        )
                        sessionCaches.put(snapshot.deviceId, snapshot.selectedAdapter, sessions, page.nextCursor)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (generation == epoch) mutableState.value = state.value.copy(failure = trace("page_failed", error))
            } finally {
                if (generation == epoch) mutableState.value = state.value.copy(loadingMore = false)
            }
        }
    }
    private suspend fun cachePage(owner: String, page: RemoteConversationPage, live: Boolean): RemoteConversationPage {
        require(page.nodes.map { it.id } == page.messages.map { it.id }) { "Filo page metadata is missing" }
        hydration.accept(owner, page, emptyList(), live)
        return page.topologyOnly(codex = state.value.selectedAdapter.family == "codex")
    }
    private suspend fun prependPage(client: FiloClient, session: String, generation: Long, cursor: String) {
        val owner = state.value.owner ?: return
        val payload = payloadOwner(owner)
        val page = loadHistoryBatch(cursor, batch = !state.value.selectedAdapter.legacy) { key ->
            val raw = client.conversation(session, key)
            if (generation != epoch) throw CancellationException()
            cachePage(payload, raw, live = false)
        }
        historyMutation.withLock {
            if (generation != epoch || state.value.historyCursor != cursor) return
            val nodes = admitRemoteNodes(state.value.nodes, page.nodes, older = true)
            val groups = state.value.projectRemoteSnapshot(nodes, state.value.runtime)
            hydration.accept(payload, page, groups, live = false)
            if (generation != epoch) return
            submission.publishPage(state.value.copy(nodes = nodes, messageGroups = groups,
                historyCursor = page.nextCursor, failure = null), page.inputReceipts)
        }
    }
    fun searchHistory(query: String): kotlinx.coroutines.flow.Flow<List<com.newoether.agora.ui.chat.ConversationSearchMatch>> {
        val snapshot = state.value
        val owner = snapshot.owner ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val client = clientFor(snapshot) ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val session = snapshot.session ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val generation = epoch
        val payload = snapshot.payloadOwner ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return remoteHistorySearch(state, owner, query,
            loadMessages = { ids -> hydration.loadMessages(payload, ids) },
            loadEarlier = { cursor ->
                if (generation != epoch) throw CancellationException()
                prependPage(client, session.id, generation, cursor)
            },
            failed = { trace("page_failed", it) },
            isCached = { group -> hydration.cachedMessage(payload, group) != null },
        )
    }
    fun editDraft(owner: String, text: String) {
        if (state.value.devices.none { owner.startsWith(it.id + "/") }) return
        mutableState.value = state.value.copy(drafts = state.value.drafts + (owner to text))
    }
    fun send() = settingsMutation.afterSettings { submission.send() }
}
