package com.newoether.agora.remote

/** Old installations persisted the address as the temporary title. */
internal fun remoteDeviceName(name: String): String = name.trim().takeUnless {
    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
}.orEmpty()

internal enum class RemoteDeviceStatus { IDLE, CONNECTING, CONNECTED, ERROR }
internal data class RemoteDevice(
    val id: String, val name: String, val address: String,
    val status: RemoteDeviceStatus = RemoteDeviceStatus.IDLE, val failure: RemoteFailure? = null,
    val desktopStatus: RemoteDeviceStatus = RemoteDeviceStatus.IDLE,
    val adapters: List<RemoteAdapter> = emptyList(),
    val multiAdapter: Boolean = false,
)
internal data class RemoteNotice(val stage: String, val failure: RemoteFailure, val selection: Long, val detail: String? = null, val code: String? = null) {
    val canRetryRead: Boolean get() = stage in setOf("restore_failed", "check_failed", "read_failed", "page_failed", "payload_failed", "models_failed")
}
internal enum class RemoteDelivery { SUBMITTING, ACCEPTED, QUEUED, DELIVERED, REJECTED, UNKNOWN }
internal data class RemoteAttempt(
    val clientId: String, val text: String, val delivery: RemoteDelivery, val turnId: String? = null,
    val accessKey: String? = null, val receiptKind: String = "",
    val scrollSelection: Long? = null, val observedMessageId: String? = null,
    val idleUserTail: String? = null,
    val attachmentIds: Set<String> = emptySet(),
    val draftEdited: Boolean = false,
) {
    val releasesComposer: Boolean get() = delivery == RemoteDelivery.QUEUED || delivery == RemoteDelivery.DELIVERED
}
internal data class RemoteRunningTurn(val accessOwner: String, val id: String)

internal data class RemoteResume(val accessOwner: String, val turn: RemoteRunningTurn?, val send: Boolean)

internal data class RemoteState(
    val devices: List<RemoteDevice> = emptyList(), val deviceId: String? = null,
    val adapterSelections: Map<String, String> = emptyMap(),
    val sessions: List<RemoteSession> = emptyList(), val sessionCursor: String? = null,
    val session: RemoteSession? = null, val nodes: List<RemoteMessageNode> = emptyList(),
    val messageGroups: List<RemoteMessageGroup> = emptyList(),
    val hydrationEnabled: Boolean = false, val hydrationRevision: Long = 0,
    val historyCursor: String? = null,
    val queued: List<RemoteQueuedMessage> = emptyList(),
    val drafts: Map<String, String> = emptyMap(), val attempts: Map<String, RemoteAttempt> = emptyMap(),
    val attachments: Map<String, List<com.newoether.agora.model.SelectedAttachment>> = emptyMap(),
    val saving: Boolean = false, val loading: Boolean = false, val loadingMore: Boolean = false, val failure: RemoteFailure? = null,
    val restoring: Boolean = true, val storageError: Boolean = false, val addingDevice: Boolean = false,
    val editedDeviceId: String? = null,
    val runtime: RemoteRuntime? = null, val presentation: RemotePresentation = RemotePresentation(),
    val resuming: RemoteResume? = null,
    val models: List<RemoteModel> = emptyList(),
    val cachedModelsOnly: Boolean = false,
    val controlling: Boolean = false, val composerFocusOwner: String? = null,
    val draftPermission: Pair<String, String>? = null,
    val draftSessionId: String? = null, val draftSettings: RemoteSettings = RemoteSettings(),
    val modelsLoading: Boolean = false,
    val sessionOwners: Map<String, String> = emptyMap(),
    val sessionStatuses: Map<String, RemoteSessionStatus> = emptyMap(),
    val viewedTurns: Map<String, String> = emptyMap(),
    val settingsRevision: Long = 0,
    val optimisticSettings: Map<String, RemoteSettings> = emptyMap(),
    val stoppingOwner: String? = null, val stoppingTurnId: String? = null,
    val stoppingAccessKey: String? = null,
    val pendingControls: Map<String, String?> = emptyMap(),
    val otherTerminals: TerminalSection? = null,
) {
    val error: Boolean get() = failure != null
    val selectedAdapter: RemoteAdapter get() {
        val device = devices.firstOrNull { it.id == deviceId }
        val adapters = device?.adapters.orEmpty()
        if (device?.multiAdapter != true) return RemoteAdapter.legacy(device?.desktopStatus ?: RemoteDeviceStatus.IDLE)
        return adapters.firstOrNull { it.id == adapterSelections[deviceId] }
            ?: adapterSelections[deviceId]?.let { RemoteAdapter(it, "", "", "unavailable") }
            ?: adapters.firstOrNull { it.source == RemoteSource.CODEX_DESKTOP }
            ?: adapters.firstOrNull() ?: RemoteAdapter("unconfigured", "", "", "unavailable")
    }
    fun capabilitiesFor(session: RemoteSession): RemoteCapabilities {
        val adapter = selectedAdapter
        if (adapter.legacy) return adapter.capabilities
        val access = session.access?.takeIf { it.matchesScope(adapter.nativeScopeId) }
        return access?.capabilities?.intersect(adapter.capabilities)
            ?: RemoteCapabilities(history = adapter.capabilities.history)
    }
    val capabilities: RemoteCapabilities get() = session?.takeUnless { isDraft }?.let(::capabilitiesFor)
        ?: selectedAdapter.capabilities
    val accessPath: RemoteAccessPath? get() = selectedAdapter.takeUnless { it.legacy }
        ?.let { RemoteAccessPath(it.id, session?.access?.binding, it.nativeScopeId) }
    fun sessionKey(id: String): String = if (selectedAdapter.legacy) "$deviceId/$id"
        else "$deviceId/@access/" + remoteIdentity(selectedAdapter.id, selectedAdapter.nativeScopeId, id)
    fun canonicalOwner(session: RemoteSession): String {
        val adapter = selectedAdapter
        val access = session.access?.takeIf { !adapter.legacy && it.matchesScope(adapter.nativeScopeId) }
        return if (access != null)
            "$deviceId/@canonical/" + remoteIdentity(access.nativeScopeId, access.canonicalSessionRef)
        else sessionKey(session.id)
    }
    val owner: String? get() = session?.let { draftOwner(it) }
    fun draftOwner(session: RemoteSession): String {
        val canonical = canonicalOwner(session)
        return sessionOwners[canonical] ?: canonical
    }
    val payloadOwner: String? get() = session?.let { if (selectedAdapter.legacy) owner else sessionKey(it.id) }
    val accessOwner: String? get() = session?.let {
        if (selectedAdapter.legacy) owner else sessionKey(it.id) + "/" + remoteIdentity(it.access?.binding.orEmpty())
    }
    val confirmationPath: String? get() = if (selectedAdapter.legacy) null else
        "$deviceId/@source/" + remoteIdentity(selectedAdapter.id, selectedAdapter.nativeScopeId)
    val attemptAccessKey: String? get() = confirmationPath
    val verifiedSessionAccess: Boolean get() = selectedAdapter.legacy || isDraft ||
        session?.access?.matchesScope(selectedAdapter.nativeScopeId) == true
    fun withPageAccess(access: RemoteSessionAccess?): RemoteState {
        if (access == null) return this
        val selected = requireNotNull(session)
        require(!selectedAdapter.legacy && access.matchesScope(selectedAdapter.nativeScopeId))
        selected.access?.let { old ->
            require(old.nativeScopeId == access.nativeScopeId &&
                old.canonicalSessionRef == access.canonicalSessionRef) { "Native session identity changed" }
        }
        return if (selected.access == access) this else copy(session = selected.copy(access = access))
    }
    fun hasUnreadGeneration(sessionId: String): Boolean {
        val status = sessionStatuses[sessionKey(sessionId)] ?: return false
        val completed = status.completedTurnId ?: return false
        val session = sessions.firstOrNull { it.id == sessionId } ?: RemoteSession(sessionId, "", "", 0)
        return status.hasUnreadTurn && viewedTurns[canonicalOwner(session)] != completed
    }
    val isStopping: Boolean get() = stoppingOwner != null && stoppingOwner == owner &&
        stoppingAccessKey == attemptAccessKey
    val isDraft: Boolean get() = session != null && session.id == draftSessionId
    val controlPending: Boolean get() = owner != null && pendingControls.containsKey(owner)
    // A next-turn choice is valid only on the authenticated session that granted the setting.
    val acceptsNextTurnSettings: Boolean get() = selectedAdapter.verifiedSource?.supportsNextTurnSettings == true &&
        verifiedSessionAccess
    private val nextTurnSettings: RemoteSettings? get() = runtime?.settingsChange?.takeIf {
        it.state == "pending" && acceptsNextTurnSettings
    }?.requested
    val selectedModel: String? get() = if (isDraft) {
        if (draftSettings.model != null) draftSettings.model.takeIf { id -> models.any { it.id == id } }
        else models.singleOrNull { it.isDefault }?.id ?: models.singleOrNull()?.id
    } else nextTurnSettings?.model?.takeIf { "model" in capabilities.settings } ?: runtime?.model ?: presentation.model
    val settingsModel: RemoteModel? get() = models.firstOrNull { it.id == selectedModel }
    private val hasNamedEffort: Boolean get() = !isDraft && selectedAdapter.verifiedSource?.usesClaudeMod == true &&
        "effort" in capabilities.settings
    val effortChoices: List<String> get() = when {
        settingsModel != null -> settingsModel?.reasoningEfforts.orEmpty()
        // Claude's session request API supports named efforts independently of model discovery.
        hasNamedEffort ->
            models.flatMap { it.reasoningEfforts.orEmpty() }.distinct().ifEmpty {
                listOf("low", "medium", "high", "xhigh", "max")
            }
        else -> emptyList()
    }
    val settingsKey: String? get() = accessOwner?.let {
        if (selectedAdapter.legacy) it else "${owner}/@settings/$it"
    }
    internal val settingsProjection: RemoteSettings? get() = if (isDraft) null else optimisticSettings[settingsKey]
    val permissionChoices: List<RemotePermission> get() = if (controls.permission)
        RemotePermission.choices(selectedAdapter.family, capabilities.permissionCatalog) else emptyList()
    fun permits(mode: String) = permissionChoices.any { it.wire == mode }
    val chosenDraftPermission: String? get() = draftPermission?.takeIf { isDraft && it.first == owner }?.second
    val selectedPermission: String? get() = if (isDraft)
        (chosenDraftPermission ?: capabilities.permissionCatalog?.default)?.takeIf(::permits)
        else settingsProjection?.permission ?: runtime?.pendingPermission ?: runtime?.permission
    val controls: RemoteControls get() = capabilities.controlsFor(selectedAdapter.id)
    val canQueueBehindSettings: Boolean get() = !selectedAdapter.legacy &&
        verifiedSessionAccess && settingsProjection != null
    val settingsPending: Boolean get() = settingsProjection != null ||
        optimisticSettings.keys.any { it != settingsKey && it.startsWith("${owner.orEmpty()}/@settings/") }
    val selectedEffort: String? get() = if (isDraft) draftSettings.effort ?: settingsModel?.defaultReasoningEffort
        else settingsProjection?.effort ?: nextTurnSettings?.effort?.takeIf { "effort" in capabilities.settings }
            ?: runtime?.effort?.takeIf { selectedModel == runtime.model || nextTurnSettings?.model == null }
    val selectedServiceTier: String? get() {
        val tier = when {
            isDraft -> if (draftSettings.updateServiceTier) draftSettings.serviceTier else settingsModel?.defaultServiceTier
            settingsProjection?.updateServiceTier == true -> settingsProjection?.serviceTier
            else -> runtime?.serviceTier
        }
        return tier.takeUnless { it == "default" && nativeComposer?.tier == null }
    }
    val serviceTierKnown: Boolean get() = isDraft || settingsProjection?.updateServiceTier == true ||
        runtime?.serviceTierKnown == true || runtime?.serviceTier != null
    // Agora advertises tiers per model. Other sources keep their source-wide row while loading.
    val hasTierMenu: Boolean get() = "serviceTier" in selectedAdapter.capabilities.settings &&
        (selectedAdapter.source != RemoteSource.AGORA || !settingsModel?.serviceTiers.isNullOrEmpty())
    private val canControlSettings: Boolean get() = session != null && capabilities.settings.isNotEmpty() &&
        (isDraft || runtime?.status in setOf("idle", "active", "running", "ready", "notLoaded") ||
            hasNamedEffort && verifiedSessionAccess &&
                capabilities.settings == listOf("effort") && runtime?.status == "unknown") &&
        !controlling && !controlPending && !isStopping && attempts[owner]?.delivery !in
            setOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED, RemoteDelivery.UNKNOWN)
    val canChooseModel: Boolean get() = capabilities.models && "model" in capabilities.settings &&
        canControlSettings && (!settingsPending || canQueueBehindSettings)
    // Codex multi-agent v2 rejects direct thread/settings/update for child threads.
    val canEditPermission: Boolean get() = permissionChoices.isNotEmpty() &&
        session?.parentId.isNullOrBlank() && session?.returnTo == null && verifiedSessionAccess && canControlSettings
    val canEditSettings: Boolean get() = canControlSettings && (settingsModel != null || effortChoices.isNotEmpty())
    val historyBounded: Boolean get() = !selectedAdapter.legacy && capabilities.historyMode == "bounded"
    val canRead: Boolean get() = selectedAdapter.capabilities.history
    // Creation belongs to the selected source. A cached list can render existing chats,
    // but only a live catalog with a writable model can open a new composer.
    val canCreate: Boolean get() {
        val adapter = selectedAdapter
        val grant = adapter.capabilities
        return grant.create && grant.models && "model" in grant.settings &&
            adapter.canHostDraft &&
            (adapter.legacy || adapter.status == RemoteDeviceStatus.CONNECTED && adapter.nativeScopeId.isNotBlank()) &&
            devices.any { it.id == deviceId && it.status == RemoteDeviceStatus.CONNECTED } &&
            !cachedModelsOnly && models.isNotEmpty()
    }
    val canAnswer: Boolean get() = verifiedSessionAccess && runtime?.isRunning == true &&
        capabilities.activeSend == "native-steer"
    val canReplyToPrompt: Boolean get() = controls.answer && verifiedSessionAccess && capabilities.live && runtime?.hasAnswerTarget() == true
    val canCompact: Boolean get() = controls.compact && verifiedSessionAccess && !isDraft && runtime?.isRunning != true && capabilities.idleSend && canSend
    val canSend: Boolean get() = when {
        isDraft -> canCreate && settingsModel != null && (chosenDraftPermission?.let(::permits) != false)
        resuming != null -> false
        // A compact turn can advertise native-steer right up to the next binding.
        // Keep the editable draft local until Desktop publishes the next usable grant.
        controls.compact && (runtime?.compacting == true || loading && runtime == null) -> false
        runtime?.isRunning == true -> canAnswer
        else -> capabilities.idleSend
    }
    fun pauseControls(): RemoteResume? {
        val target = accessOwner ?: return null
        if (!verifiedSessionAccess || isDraft || error) return null
        if (runtime == null) return resuming?.takeIf { it.accessOwner == target }
        if (runtime.isRunning && runningTurn == null) return null
        if (!runtime.isRunning && runtime.status !in setOf("idle", "ready", "notLoaded")) return null
        return RemoteResume(target, runningTurn, canSend).takeIf { canStop || canSend }
    }
    val canSubmit: Boolean get() = resuming?.let {
        it.send && it.accessOwner == accessOwner && verifiedSessionAccess && !error &&
            (if (it.turn != null) capabilities.activeSend == "native-steer" else capabilities.idleSend)
    } ?: canSend
    val runningTurn: RemoteRunningTurn? get() {
        val target = accessOwner ?: return null
        if (runtime == null) return resuming?.turn?.takeIf { it.accessOwner == target && verifiedSessionAccess }
        return runtime.activeTurnId?.takeIf { runtime.isRunning }?.let { RemoteRunningTurn(target, it) }
    }
    val canStop: Boolean get() = capabilities.stop && runningTurn != null
    fun settingsForModel(model: RemoteModel) = RemoteSettings(model.id,
        selectedEffort?.takeIf { it in model.reasoningEfforts.orEmpty() } ?: model.defaultReasoningEffort,
        selectedServiceTier?.takeIf { tier -> model.serviceTiers.orEmpty().any { it.id == tier } }, true)
}

/** Keep native activity current while a newer local settings change is awaiting confirmation. */
internal fun RemoteState.pageRuntime(
    observed: RemoteRuntime?, previous: RemoteRuntime?, acceptsSettings: Boolean,
): RemoteRuntime? {
    if (acceptsSettings || observed == null) return observed
    // A native estimate belongs to the exact model and tool switches that produced it.
    val context = previous?.takeIf { it.composer != null } ?: observed
    return observed.copy(
        model = previous?.model ?: presentation.model,
        effort = previous?.effort, serviceTier = previous?.serviceTier,
        serviceTierKnown = previous?.serviceTierKnown == true, composer = previous?.composer,
        contextTokens = context.contextTokens, contextWindow = context.contextWindow,
        contextBreakdown = context.contextBreakdown,
        permission = previous?.permission, pendingPermission = previous?.pendingPermission,
    )
}

internal fun RemoteState.withHistoryPage(
    page: RemoteConversationPage, nativeRuntime: RemoteRuntime?, controlReady: Boolean,
): RemoteState = copy(
    queued = page.queued, loading = false, failure = null,
    session = session?.let { it.copy(title = nativeRuntime?.title ?: it.title, agents = page.agents ?: it.agents) },
    sessions = sessions.map { current ->
        if (current.id == session?.id && nativeRuntime?.title != null) current.copy(title = nativeRuntime.title) else current
    },
    runtime = nativeRuntime.takeIf { controlReady }, resuming = null,
    presentation = presentation.observe(this, nativeRuntime, page.agents),
)
