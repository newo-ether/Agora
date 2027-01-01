package com.newoether.agora.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import java.util.UUID

/** Remote owns saved connections and presentation; native Codex owns durable execution. */
internal class RemoteViewModel(
    connections: RemoteConnectionStore,
    imageStore: com.newoether.agora.tool.ToolImageStore? = null,
    imageCache: RemoteImageCache? = null,
    projectionDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    attachmentStore: RemoteAttachmentStore? = null,
    modelCatalogStore: RemoteModelCatalogStore? = null,
    formatRetry: (RemoteRetry) -> String? = { null },
    createClient: (String, String) -> FiloClient = { address, token -> FiloClient(address, token) },
) : ViewModel() {
    private val mutableState = MutableStateFlow(RemoteState())
    private val attachmentDrafts = RemoteAttachmentDrafts(attachmentStore, viewModelScope, mutableState) { owner, error ->
        if (state.value.owner == owner) diagnostics.trace("attachment_failed", error)
    }
    fun addAttachments(owner: String, uris: List<android.net.Uri>): kotlinx.coroutines.Job? = attachmentDrafts.add(owner, uris)
    fun removeAttachment(owner: String, id: String) = attachmentDrafts.remove(owner, id)
    fun retryAttachment(owner: String, id: String) = attachmentDrafts.retry(owner, id)
    val state = mutableState.asStateFlow()
    private val lifetime = RemoteReadLifetime(viewModelScope)
    private val routes = RemoteClientScope(state) { id -> clients[id] }
    private val diagnostics = RemoteNoticeSink({ lifetime.selection }, { state.value.devices.size })
    val notices = diagnostics.notices
    val files = RemoteFileAccess(viewModelScope, state, routes::clientFor)
    private val hydration = RemoteMessageHydration(state, { owner, cursor ->
        val snapshot = state.value
        if (snapshot.payloadOwner != owner) throw CancellationException()
        val client = routes.clientFor(snapshot) ?: throw CancellationException()
        client.conversation(snapshot.session?.id ?: throw CancellationException(), cursor)
    }, { diagnostics.trace("payload_failed", it) }, { owner, request ->
        val snapshot = state.value
        if (snapshot.payloadOwner != owner) throw CancellationException()
        val client = routes.clientFor(snapshot) ?: throw CancellationException()
        val id = snapshot.session?.id ?: throw CancellationException()
        val store = imageStore ?: throw java.io.IOException("Image storage is unavailable")
        val cache = imageCache ?: throw java.io.IOException("Image cache is unavailable")
        val identity = request.displayLink?.let { "link:$it" } ?: "revision:${request.revision}"
        cache.loadShared(viewModelScope, remoteIdentity(files.attachmentScope(client), owner, request.id, identity,
            request.imageIndex.toString())) {
            client.image(id, request, store::persistStream)
        }
    }, projectionDispatcher = projectionDispatcher, formatRetry = formatRetry)
    private val historyMutation = kotlinx.coroutines.sync.Mutex()
    private fun payloadOwner(owner: String): String = state.value.takeIf { it.owner == owner }?.payloadOwner
        ?: throw CancellationException()
    fun cachedMessage(payloadOwner: String, id: String) = state.value.messageGroups.firstOrNull { it.stub.id == id }
        ?.let { hydration.cachedMessage(payloadOwner, it) }
    fun observeMessage(payloadOwner: String, id: String) = hydration.observeMessage(payloadOwner, id)
    suspend fun loadToolDetail(owner: String, segment: com.newoether.agora.model.MessageSegment) =
        loadRemoteToolDetail(state, owner, segment, { lifetime.selection }, routes::clientFor, routes::sameSource)
    suspend fun loadToolImage(payloadOwner: String, id: String, revision: String) =
        hydration.loadToolImage(payloadOwner, id, revision)
    suspend fun searchMessages(payloadOwner: String, ids: List<String>) = try {
        hydration.loadMessages(payloadOwner, ids)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { diagnostics.trace("payload_failed", error); emptyList() }
    private val scrollRequests = ScrollRequestCoordinator()
    val animatedScrollRequest = scrollRequests.request
    fun completeAnimatedScroll(id: Long) = scrollRequests.complete(id)
    private val checkSlots = Semaphore(2)
    private val sessionCaches = SessionCatalogCaches()
    private val catalogs = RemoteModelLoader(viewModelScope, mutableState, modelCatalogStore, routes::sameSource) { error, notify ->
        diagnostics.trace("models_failed", error, notify)
    }
    private val deviceDirectory = RemoteDeviceDirectory(
        connections = connections,
        scope = viewModelScope,
        mutableState = mutableState,
        checkSlots = checkSlots,
        createClient = createClient,
        selectionEpoch = { lifetime.selection },
        selectDevice = ::selectDevice,
        refresh = ::refresh,
        updateDevice = ::updateDevice,
        sourcesChanged = ::sourcesChanged,
        report = { stage, error -> diagnostics.trace(stage, error) },
        onDeviceRegistered = files::registerDevice,
        onDeviceRemoved = ::forgetDevice,
        discardAttachments = attachmentDrafts::reclaim,
    )
    private val catalogObserver = RemoteCatalogObserver(
        viewModelScope, mutableState, { lifetime.visible }, { lifetime.selection }, { clients[it] },
        routes::clientFor, deviceDirectory::observeDesktop,
    ) { error, notify -> diagnostics.trace("session_status_failed", error, notify) }
    private fun forgetDevice(id: String) {
        sessionCaches.forgetDevice(id)
        mutableState.value = state.value.copy(presentation = RemotePresentation(state.value.presentation.model))
        catalogs.forgetDevice(id)
        hydration.forgetDevice(id)
        controls.forgetDevice(id)
        files.forgetDevice(id)
        routes.forgetDevice(id)
    }
    private val clients: Map<String, FiloClient> get() = deviceDirectory.clients
    private val settingsMutation = RemoteSettingsMutation(
        scope = viewModelScope, mutableState = mutableState,
        clientForState = routes::clientFor, connectionForDevice = { clients[it] }, sameSource = routes::sameSource,
        selectionEpoch = { lifetime.selection }, readEpoch = { lifetime.generation },
        acceptPage = { client, id, generation, page -> applyPage(client, id, generation, page, confirmedSettings = true) },
        readsSettled = { refresh(preserveRuntime = true, refreshInfo = false) }, report = { diagnostics.trace("control_failed", it) },
    )
    private val controls = RemoteControl(viewModelScope, mutableState, routes::clientFor, routes::sameSource,
        settingsMutation::hasConflict, { lifetime.selection }, { diagnostics.trace("control_failed", it) })
    val regenerationTransitions get() = controls.replacements
    val branchSwitches get() = controls.branches
    private val submission = RemoteSubmission(
        viewModelScope, mutableState, routes::clientFor, routes::sameSource, { lifetime.selection }, { lifetime.visible }, ::refresh,
        attachmentStore, scrollRequests, { stage, error, notify -> diagnostics.trace(stage, error, notify) },
        diagnostics::send, settingsMutation::hasConflict,
    )

    private val history = RemoteHistoryPager(viewModelScope, mutableState, routes::clientFor, { lifetime.generation },
        historyMutation, hydration, submission, sessionCaches) { diagnostics.trace("page_failed", it) }
    private val reads = RemoteReadLoop(mutableState, sessionCaches, catalogObserver, deviceDirectory,
        checkSlots, ::updateDevice, { stage, error -> requireNotNull(diagnostics.trace(stage, error, notify = false)) },
        { lifetime.selection }, diagnostics::send)

    val notificationNavigator = RemoteNotificationNavigator(
        state, clients::get, { lifetime.selection }, deviceDirectory::admitted,
        ::selectDevice, ::selectAdapter, ::selectSession,
    )
    init { diagnostics.trace("owner_created"); restoreConnections() }
    fun isNoticeCurrent(notice: RemoteNotice): Boolean = notice.selection == lifetime.selection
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
        diagnostics.trace("owner_cleared")
        attachmentDrafts.reclaim(state.value.attachments.values.flatten())
        diagnostics.close()
        super.onCleared()
    }
    fun restoreConnections() = deviceDirectory.restoreConnections()
    suspend fun usage(): RemoteUsage? {
        val snapshot = state.value
        if (!snapshot.capabilities.usage) return null
        val client = routes.clientFor(snapshot) ?: return null
        val selected = lifetime.selection
        val generation = lifetime.generation
        val request = kotlinx.coroutines.currentCoroutineContext()
        fun current() = request.isActive && selected == lifetime.selection && generation == lifetime.generation &&
            state.value.capabilities.usage && state.value.accessOwner == snapshot.accessOwner && routes.sameSource(snapshot, client)
        return try { client.usage().takeIf { current() } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { if (current()) diagnostics.trace("usage_failed", error); null }
    }
    fun editorConnection(): RemoteConnection? = deviceDirectory.editorConnection()
    fun editDevice(id: String?) {
        if (state.value.saving || state.value.restoring || (id != null && id !in clients)) return
        lifetime.changeSelection()
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null)
        invalidateReads()
        mutableState.value = state.value.copy(deviceId = null, session = null, addingDevice = true,
            editedDeviceId = id, storageError = false, failure = null, presentation = state.value.presentation.copy(model = null))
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
        lifetime.changeSelection()
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null)
        invalidateReads()
        catalogs.cancel()
        mutableState.value = state.value.copy(deviceId = id, addingDevice = false, editedDeviceId = null,
            sessions = emptyList(), sessionCursor = null, otherTerminals = null,
            session = null, nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null,
            runtime = null, presentation = state.value.presentation.copy(model = null), models = emptyList(), modelsLoading = false, cachedModelsOnly = false, composerFocusOwner = null,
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
        val rosterChanged = (current.isCliCatalog || old?.isCliCatalog == true) && !current.sameTerminalCatalog(old)
        if (scopeChanged || wasMulti != multi || terminalChange ||
            snapshot.session == null && rosterChanged && snapshot.terminalSources.size < 2) {
            if (multi && id !in snapshot.adapterSelections) mutableState.value = snapshot.copy(
                adapterSelections = snapshot.adapterSelections + (id to current.id))
            selectDevice(id)
            return
        }
        val siblingChanged = snapshot.terminalSources.any { adapter ->
            adapter.id != current.id && !adapter.sameTerminalCatalog(previous.firstOrNull { it.id == adapter.id })
        }
        if (rosterChanged || siblingChanged) {
            // Leave an open session alone. A merged tab keeps its unaffected half while the
            // retired reader is replaced, including when the new request has to wait.
            mutableState.value = snapshot.copy(
                sessions = if (rosterChanged) emptyList() else snapshot.sessions,
                sessionCursor = snapshot.sessionCursor.takeUnless { rosterChanged },
                otherTerminals = snapshot.otherTerminals.takeUnless { siblingChanged },
            )
            if (snapshot.session == null && !snapshot.controlling) catalogObserver.start()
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
        lifetime.changeSelection()
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null)
        invalidateReads()
        catalogs.cancel()
        mutableState.value = state.value.copy(modelsLoading = false)
        mutableState.value = state.value.copy(session = session, nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null, runtime = null, presentation = state.value.presentation.copy(model = null), composerFocusOwner = null,
            draftSessionId = null, draftSettings = RemoteSettings())
        refresh()
    }
    private fun resetPresentation() {
        submission.resetPresentation()
        scrollRequests.clear()
        regenerationTransitions.abortCurrent()
        branchSwitches.abortCurrent()
    }
    fun setVisible(value: Boolean, pageOpen: Boolean = value) {
        if (!lifetime.changeVisibility(value, pageOpen)) return
        diagnostics.trace(if (value) "visible" else "hidden")
        if (value) {
            refresh(preserveRuntime = state.value.resuming != null, refreshInfo = false)
        } else {
            resetPresentation()
            invalidateReads(retainTurn = pageOpen)
            catalogs.cancel()
            mutableState.value = state.value.copy(modelsLoading = false)
        }
    }
    private fun invalidateReads(preserveRuntime: Boolean = false, retainTurn: Boolean = false) {
        hydration.resetStreaming()
        lifetime.invalidate()
        history.cancel()
        catalogObserver.cancel()
        deviceDirectory.observeDesktop(null)
        // Preserve the composer presentation while a fresh page revalidates Send.
        val snapshot = state.value
        mutableState.value = snapshot.copy(loading = false, loadingMore = false,
            resuming = when {
                retainTurn -> snapshot.pauseControls()
                preserveRuntime -> snapshot.resuming
                else -> null
            },
            runtime = snapshot.runtime.takeIf { preserveRuntime },
            hydrationRevision = snapshot.hydrationRevision + if (snapshot.hydrationEnabled) 1 else 0,
            hydrationEnabled = preserveRuntime && snapshot.hydrationEnabled)
    }

    /**
     * Re-reads the device's model catalog, e.g. when the model menu opens, so a model published
     * while the page stayed open appears without reconnecting. The current list stays shown meanwhile.
     */
    fun refreshModels() {
        val id = state.value.deviceId ?: return
        if (!state.value.capabilities.models) return
        val client = routes.clientFor(state.value) ?: return
        if (!lifetime.visible || state.value.devices.firstOrNull { it.id == id }?.status != RemoteDeviceStatus.CONNECTED) return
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
        if (!lifetime.visible || snapshot.restoring || snapshot.addingDevice || snapshot.loading) return
        if (snapshot.isDraft) {
            val id = snapshot.deviceId ?: return
            mutableState.value = snapshot.copy(loading = true)
            deviceDirectory.checkDevice(id)
        } else refreshNow()
    }
    private fun refresh(preserveRuntime: Boolean, refreshInfo: Boolean) {
        if (!lifetime.visible || state.value.restoring || state.value.addingDevice) return
        if (state.value.isDraft) {
            val draft = state.value
            val id = draft.deviceId ?: return
            deviceDirectory.observeDesktop(id)
            if ((!draft.selectedAdapter.legacy || draft.models.isEmpty()) &&
                draft.devices.any { it.id == id && it.status == RemoteDeviceStatus.CONNECTED }) {
                routes.clientFor(draft)?.let { catalogs.load(id, it) }
            }
            return
        }
        invalidateReads(preserveRuntime)
        val id = state.value.deviceId
        if (id == null) {
            clients.keys.forEach(deviceDirectory::checkDevice)
            return
        }
        if (state.value.devices.firstOrNull { it.id == id }?.status != RemoteDeviceStatus.CONNECTED) {
            mutableState.value = state.value.copy(loading = true)
            deviceDirectory.checkDevice(id)
            return
        }
        val generation = lifetime.generation
        if (refreshInfo) mutableState.value = state.value.copy(loading = true)
        lifetime.poll {
            if (refreshInfo) deviceDirectory.refreshAdapters(id)
            if (isActive && generation == lifetime.generation) readSelection(id, generation, preserveRuntime)
        }
    }

    private suspend fun readSelection(id: String, generation: Long, preserveRuntime: Boolean) {
        deviceDirectory.observeDesktop(id)
        val session = state.value.session
        if (session == null && state.value.terminalSources.size > 1) {
            mutableState.value = state.value.copy(loading = !preserveRuntime)
            catalogObserver.start()
            return
        }
        // A removed source no longer owns a route. A configured offline terminal
        // may still offer its model catalog independently of the session roster.
        val snapshot = state.value
        val capabilities = snapshot.capabilities
        val selectedSource = snapshot.selectedAdapter
        val client = if (capabilities.history) routes.clientFor(snapshot) else null
        if (client != null && (!preserveRuntime || snapshot.models.isEmpty())) catalogs.load(id, client)
        if (client == null || session == null && selectedSource.isCliCatalog && !selectedSource.canListTerminals) {
            mutableState.value = state.value.copy(loading = false, sessions = emptyList(), sessionCursor = null, failure = null)
            return
        }
        mutableState.value = state.value.copy(loading = !preserveRuntime)
        reads.collect(id, session, client, capabilities.live, { generation == lifetime.generation }, { lifetime.visible }) { page, ready ->
            applyPage(client, requireNotNull(session).id, generation, page, controlReady = ready)
        }
    }
    private suspend fun applyPage(
        client: FiloClient, sessionId: String, generation: Long, page: RemoteConversationPage,
        controlReady: Boolean = true, confirmedSettings: Boolean = false,
    ) {
        if (generation != lifetime.generation || state.value.session?.id != sessionId) return
        val opening = state.value.withPageAccess(page.access)
        if (opening.owner == null) return
        val settingsVersion = settingsMutation.snapshotVersion()
        val owner = state.value.owner ?: return
        val window = liveHistoryWindow(state.value.nodes, history.cachePage(payloadOwner(owner), page, live = true),
            opening.controls.messageActions, branchSwitches.loadingTarget(owner)) { cursor ->
            val raw = client.conversation(sessionId, cursor)
            if (generation != lifetime.generation) throw CancellationException()
            history.cachePage(payloadOwner(owner), raw, live = false)
        }
        if (generation != lifetime.generation) return
        historyMutation.withLock {
            if (generation != lifetime.generation) return
            val nodes = window.applyTo(state.value.nodes, opening = state.value.nodes.isEmpty() && !state.value.hydrationEnabled)
            val runtime = page.runtime?.takeUnless { it.compacting && (!controlReady || !state.value.withPageAccess(page.access).verifiedSessionAccess) }
            val groups = state.value.projectRemoteSnapshot(nodes, runtime)
            for (chunk in window.pages.asReversed()) hydration.accept(payloadOwner(owner), chunk, groups, live = false)
            if (generation != lifetime.generation) return
            // History hydration can suspend. Publish the grant and its runtime together,
            // so the composer cannot steer with a binding from a different snapshot.
            val admitted = state.value.withPageAccess(page.access)
            val settingsKey = admitted.settingsKey ?: owner
            val acceptsSettings = confirmedSettings || settingsMutation.acceptsSnapshot(settingsVersion, settingsKey)
            val previousRuntime = settingsMutation.confirmedRuntime(settingsKey) ?: state.value.runtime
            val nativeRuntime = admitted.pageRuntime(page.runtime, previousRuntime, acceptsSettings)
            if (acceptsSettings && !confirmedSettings) settingsMutation.observeRuntime(admitted, nativeRuntime)
            val next = admitted.withHistoryPage(page, nativeRuntime, controlReady).copy(
                nodes = nodes, messageGroups = groups, hydrationEnabled = lifetime.visible,
                historyCursor = if (window.replace) window.pages.last().nextCursor else admitted.historyCursor,
            )
            submission.publishPage(next, page.inputReceipts)
            scrollRequests.followRemoteCompact(admitted, state.value)
            if (branchSwitches.request.value?.conversationId != owner) {
                scrollRequests.followRemoteQuestionReply(admitted, state.value, hydration)
            }
        }
        state.value.deviceId?.let { id -> updateDevice(id) { it.copy(status = RemoteDeviceStatus.CONNECTED, failure = null) } }
        deviceDirectory.observeDesktop(state.value.deviceId.takeIf { lifetime.visible })
        controls.settle(page.runtime)
        mutableState.value = state.value.withObservedTurn(sessionId, page.runtime)
        if (lifetime.visible) page.runtime?.completedTurnId?.let(deviceDirectory::markViewed)
    }
    suspend fun observeAgentStatuses(owner: String, ids: List<String>) =
        watchRemoteAgentStatuses(mutableState, owner, ids, routes::clientFor)
    fun observeSessions(deviceId: String, ids: List<String>, source: String? = null) =
        catalogObserver.observe(deviceId, source, ids)

    fun newSession() {
        val snapshot = state.value
        if (!snapshot.canCreate || snapshot.deviceId !in clients || snapshot.isDraft || snapshot.controlling) return
        resetPresentation()
        lifetime.changeSelection()
        mutableState.value = state.value.copy(controlling = false, stoppingOwner = null, stoppingTurnId = null)
        invalidateReads()
        val id = UUID.randomUUID().toString()
        // A local composer identity survives promotion to the first native session.
        mutableState.value = state.value.copy(
            session = RemoteSession(id, "", "", 0), draftSessionId = id, draftSettings = RemoteSettings(),
            nodes = emptyList(), messageGroups = emptyList(), historyCursor = null, queued = emptyList(), failure = null,
            presentation = state.value.presentation.copy(model = null), composerFocusOwner = snapshot.sessionKey(id),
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
            val selected = lifetime.selection
            controls.run { client ->
                if (available.reasoningEfforts == null && available.serviceTiers == null) {
                    client.setModel(session.id, model)
                    if (selected == lifetime.selection) refresh()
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
    fun removeQueued(owner: String, queueId: String) = controls.removeQueued(owner, queueId) {
        refresh(preserveRuntime = true, refreshInfo = false)
    }
    fun stop(displayed: RemoteRunningTurn? = state.value.runningTurn) {
        val snapshot = state.value
        val session = snapshot.session ?: return
        if (!lifetime.visible || !snapshot.canStop || displayed != snapshot.runningTurn || settingsMutation.hasConflict(snapshot)) return
        val turn = displayed?.id ?: return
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
        val selected = lifetime.selection
        invalidateReads()
        val target = snapshot.copy(session = snapshot.sessions.first { it.id == id })
        controls.run(snapshot = target, clientOverride = routes.clientFor(target)) { client ->
            try {
                val live = client.managementClient(snapshot, id)
                if (selected != lifetime.selection || !routes.sameConnection(snapshot.deviceId, client)) return@run
                val updated = operation(live)
                if (selected != lifetime.selection || !routes.sameConnection(snapshot.deviceId, client)) return@run
                val managed = snapshot.sessions.first { it.id == id }
                mutableState.value = state.value.afterManagement(managed, updated)
                sessionCaches.put(snapshot.deviceId, snapshot.selectedAdapter, state.value.sessions, state.value.sessionCursor)
                if (managed.status == "archived") refresh()
            } finally { if (selected == lifetime.selection) catalogObserver.start() }
        }
    }
    suspend fun fillOpeningHistory(owner: String) = history.fillOpeningHistory(owner)
    fun loadMore() = history.loadMore()
    fun searchHistory(query: String) = history.searchHistory(query)
    fun editDraft(owner: String, text: String) {
        val snapshot = state.value
        if (snapshot.devices.none { owner.startsWith(it.id + "/") } || snapshot.drafts[owner].orEmpty() == text) return
        // Typing after submission creates a new draft, even if it later contains identical text.
        val attempt = snapshot.attempts[owner]
        val attempts = if (attempt == null || attempt.releasesComposer || attempt.draftEdited) snapshot.attempts
            else snapshot.attempts + (owner to attempt.copy(draftEdited = true))
        mutableState.value = snapshot.copy(drafts = snapshot.drafts + (owner to text), attempts = attempts)
    }
    fun send(owner: String? = state.value.owner, onAccepted: (() -> Unit)? = null) {
        val selection = lifetime.selection
        settingsMutation.afterSettings {
            if (owner == state.value.owner && selection == lifetime.selection) submission.send(onAccepted)
        }
    }
}
