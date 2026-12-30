package com.newoether.agora.ui.remote

import android.content.Context
import androidx.activity.compose.BackHandler
import com.newoether.agora.util.appLocaleFor
import com.newoether.agora.util.appLanguageResources
import java.util.Locale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import com.newoether.agora.remote.RemoteSession
import com.newoether.agora.remote.catalogSessions
import com.newoether.agora.remote.forCatalogRow
import com.newoether.agora.remote.notificationTarget
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.repeatOnLifecycle
import com.newoether.agora.remote.PresentedRemote
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import com.newoether.agora.R
import com.newoether.agora.SettingsOverlayHost
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.remote.FiloPairingCode
import com.newoether.agora.remote.remoteDeviceName
import com.newoether.agora.remote.catalogDisplayTitle
import com.newoether.agora.remote.displayDirectory
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.remote.RemoteDeviceStatus
import com.newoether.agora.mcp.McpConnectionStatus
import com.newoether.agora.ui.settings.*
import com.newoether.agora.ui.chat.ChatRenameDialog
import com.newoether.agora.ui.chat.ChatDeleteConfirmDialog
import com.newoether.agora.ui.chat.ChatDeleteDialogPhase
import com.newoether.agora.ui.chat.DrawerConversationIndicator
import com.newoether.agora.ui.chat.resolveDrawerConversationIndicator
import com.newoether.agora.ui.components.InfoDialog
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import com.newoether.agora.ui.motion.MotionAwareLinearProgressIndicator
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.common.NoOpAgoraHaptics
import com.newoether.agora.ui.common.rememberAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@Composable
internal fun RemoteOverlay(
    visible: Boolean,
    hapticsActive: Boolean,
    target: String? = null, consumeTarget: () -> Unit = {},
    settings: SettingsRepository,
    onDismiss: () -> Unit,
    onExitFinished: () -> Unit,
    onMessage: (String, String?, (() -> Unit)?) -> Unit,
    onMediaClick: (List<String>, Int) -> Unit,
    onSnackbarOffsetChanged: (androidx.compose.ui.unit.Dp?) -> Unit = {},
) {
    val messageContext by rememberUpdatedState(LocalContext.current)
    val context = LocalContext.current.applicationContext
    val remote: RemoteViewModel = viewModel {
        val imageDirectory = File(context.cacheDir, "remote-images")
        RemoteViewModel((context as com.newoether.agora.AgoraApplication).requireContainer().remoteConnections,
            com.newoether.agora.tool.ToolImageStore(context, imageDirectory, prepareForModel = false),
            com.newoether.agora.remote.RemoteImageCache(imageDirectory),
            notifications = com.newoether.agora.remote.RemoteTurnNotifications(context) {
                settings.notifications.options.value.remote
            },
            formatRetry = { retry ->
                if (retry.maximum == com.newoether.agora.api.GenerationRetries.UNLIMITED)
                    context.getString(R.string.gen_retry_unbounded_attempt, retry.attempt)
                else context.getString(R.string.generation_retry_attempt, retry.attempt, retry.maximum)
            },
            attachmentStore = com.newoether.agora.remote.RemoteAttachmentStore(context),
            modelCatalogStore = com.newoether.agora.remote.RemoteModelCatalogStore(
                File(context.noBackupFilesDir, "remote-model-catalogs.json")))
    }
    LaunchedEffect(target, visible) {
        if (target == null || !visible) return@LaunchedEffect
        if (!remote.notificationNavigator.open(target)) {
            onMessage(context.getString(R.string.alerts_remote_problem), null, null)
        }
        consumeTarget()
    }
    val messageHandler by rememberUpdatedState(onMessage)
    LaunchedEffect(remote, visible) {
        if (!visible) return@LaunchedEffect
        remote.notices.collect { notice ->
            if (remote.isNoticeCurrent(notice)) messageHandler(
                remoteNoticeMessage(messageContext, notice, remote.state.value.selectedAdapter.id),
                if (notice.canRetryRead) messageContext.getString(R.string.retry) else null,
                if (notice.canRetryRead) ({ remote.retryNotice(notice) }) else null,
            )
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(remote, visible, hapticsActive, lifecycle) {
        if (!visible || !hapticsActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val owner = Any()
            try {
                remote.state.map { snapshot ->
                    snapshot.session?.takeIf { snapshot.runtime != null }?.let { snapshot.notificationTarget(it.id) }
                }.distinctUntilChanged().collect { PresentedRemote.show(owner, it) }
            } finally {
                PresentedRemote.hide(owner)
            }
        }
    }
    DisposableEffect(remote, visible, lifecycle) {
        fun update() = remote.setVisible(visible && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        val observer = LifecycleEventObserver { _, _ -> update() }
        lifecycle.addObserver(observer)
        update()
        onDispose { lifecycle.removeObserver(observer); remote.setVisible(false) }
    }
    SettingsOverlayHost(visible, onDismiss, onExitFinished = onExitFinished) {
        CompositionLocalProvider(
            LocalAgoraHaptics provides rememberRemoteHaptics(settings, hapticsActive && visible),
            com.newoether.agora.ui.common.LocalSnackbarMessage provides { onMessage(it, null, null) },
        ) {
            RemoteScreen(remote, settings, visible, onDismiss, onMediaClick, onSnackbarOffsetChanged)
        }
    }
}

@Composable
internal fun rememberRemoteHaptics(settings: SettingsRepository, presented: Boolean): AgoraHaptics {
    val preference by settings.appearance.hapticsEnabled.state.collectAsState()
    val enabled = preference && presented
    val haptics = rememberAgoraHaptics(enabled)
    // Changing the provided instance also disposes any active answer texture immediately.
    return if (enabled) haptics else NoOpAgoraHaptics
}

@Composable
internal fun RemoteScreen(vm: RemoteViewModel, settings: SettingsRepository, active: Boolean, onBack: () -> Unit,
    onMediaClick: (List<String>, Int) -> Unit,
    onSnackbarOffsetChanged: (androidx.compose.ui.unit.Dp?) -> Unit = {}) {
    val state by vm.state.collectAsState()
    val focus = LocalFocusManager.current
    var forward by remember { mutableStateOf(true) }
    val back = {
        forward = false
        focus.clearFocus()
        when {
            state.session != null -> vm.selectSession(state.session?.returnTo)
            state.deviceId != null -> vm.selectDevice(null)
            state.addingDevice -> vm.selectDevice(null)
            else -> onBack()
        }
    }
    BackHandler(active, back)
    val target = Triple(state.deviceId, state.session?.let { "conversation" },
        if (state.addingDevice) state.editedDeviceId.orEmpty() else null)
    val scrollRetention = remember(vm) { SettingsScrollRetention() }
    CompositionLocalProvider(LocalSettingsScrollRetention provides scrollRetention) {
    Box(Modifier.fillMaxSize()) {
    GuardedAnimatedContent(targetState = target, forward = forward) { page ->
        var retained by remember(page) { mutableStateOf(state) }
        val current = page == target
        SideEffect { if (current) retained = state }
        val displayed = if (current) state else retained
        when {
            page.third != null -> RemoteAddDevice(displayed, vm, active && current, back) { forward = false; focus.clearFocus() }
            page.second != null -> RemoteConversation(displayed, vm, settings, active && current, back, onMediaClick, onSnackbarOffsetChanged)
            page.first != null -> {
                var showUsage by remember(displayed.deviceId, displayed.confirmationPath) { mutableStateOf(false) }
                if (showUsage && current && active) RemoteUsageSheet(vm, remoteSourceName(displayed.selectedAdapter)) { showUsage = false }
                lateinit var listState: androidx.compose.foundation.lazy.LazyListState
                key(displayed.deviceId, displayed.confirmationPath) {
                    CompositionLocalProvider(
                        LocalSettingsScrollPath provides listOf("remote-catalog", displayed.deviceId, displayed.confirmationPath),
                        LocalSettingsScrollRetentionActive provides (current && active),
                    ) { listState = rememberSettingsLazyListState() }
                }
                val visibleRows = remember(displayed.deviceId, displayed.confirmationPath) { mutableStateMapOf<String, Boolean>() }
                val context = LocalContext.current
                val currentLabel = stringResource(R.string.new_chat)
                val labels = remember(context, currentLabel) { context.newChatLabels() + currentLabel }
                val roots = remember(displayed.sessions, displayed.otherTerminals, displayed.selectedAdapter, displayed.devices, labels) {
                    displayed.catalogSessions(labels)
                }
                // Remember the previous catalog size so a cold tab can sketch the same number of skeleton rows.
                var lastSessionRowCount by remember(displayed.deviceId) { mutableStateOf(0) }
                SideEffect { if (roots.isNotEmpty()) lastSessionRowCount = roots.size }
                LaunchedEffect(current, active, displayed.deviceId, displayed.confirmationPath, roots) {
                    if (!current || !active) return@LaunchedEffect
                    snapshotFlow { roots.map { it.id }.filter { visibleRows[it] == true } }
                        .collect { vm.observeSessions(page.first!!, it, displayed.confirmationPath) }
                }
                LaunchedEffect(
                    current, active, listState, roots.isEmpty(), displayed.sessionCursor,
                    displayed.loading, displayed.loadingMore, displayed.error,
                ) {
                    if (!current || !active || displayed.sessionCursor == null ||
                        displayed.loading || displayed.loadingMore || displayed.error) return@LaunchedEffect
                    snapshotFlow {
                        roots.isEmpty() ||
                            listState.layoutInfo.visibleItemsInfo.any { it.key == "sessions" } && !listState.canScrollForward
                    }.collect { atBottom -> if (atBottom) vm.loadMore() }
                }
                // The pull indicator belongs to a user pull only; background polling keeps the bottom bar.
                var pulled by remember(displayed.deviceId) { mutableStateOf(false) }
                LaunchedEffect(pulled, displayed.loading) { if (pulled && !displayed.loading) pulled = false }
                CollapsingSettingsLazyScaffold(
                    listState = listState,
                    contentBottomPadding = 104.dp,
                    refreshing = pulled && displayed.loading,
                    // Always present so admission changes never rebuild the list (and its open menus).
                    onRefresh = { if (current && active && !displayed.controlling) { pulled = true; vm.refreshNow() } },
                    title = displayed.devices.firstOrNull { it.id == displayed.deviceId }?.name
                        ?.ifBlank { null } ?: stringResource(R.string.remote_device), onBack = back,
                    actions = {
                        if (displayed.capabilities.usage) IconButton(onClick = { showUsage = true }, enabled = current && active) {
                            Icon(Icons.Rounded.DataUsage, stringResource(R.string.remote_usage))
                        }
                    },
                    floatingActionButton = {
                        if (displayed.canCreate) Box(
                            Modifier.fillMaxWidth().padding(end = 24.dp, bottom = 8.dp), contentAlignment = Alignment.BottomEnd,
                        ) {
                            FloatingActionButton(
                                modifier = Modifier.size(64.dp), shape = CircleShape,
                                onClick = {
                                    if (current && active && !displayed.controlling) {
                                        forward = true
                                        vm.newSession()
                                    }
                                },
                            ) { Icon(Icons.Rounded.Add, stringResource(R.string.new_chat), Modifier.size(32.dp)) }
                        }
                    },
                ) {
                    item(key = "agents") {
                        val sources = displayed.devices.firstOrNull { it.id == displayed.deviceId }?.let {
                            if (it.multiAdapter) it.adapters else listOf(displayed.selectedAdapter)
                        }.orEmpty()
                        if (displayed.selectedAdapter.legacy) RemoteAgentChipRow(displayed.selectedAdapter.status)
                        else RemoteAgentChipRow(sources, displayed.selectedAdapter.id, vm::selectAdapter,
                            enabled = current && active)
                    }
                    item(key = "sessions") {
                        val frame = RemoteSessionListFrame(displayed.deviceId, displayed.confirmationPath, roots,
                            displayed.loading || (roots.isEmpty() && displayed.sessionCursor != null && !displayed.error))
                        // Source switches and loading/empty/list changes cross-fade; edits within one list do not.
                        AnimatedContent(frame, label = "remoteSessionList",
                            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) using null },
                            contentKey = { it.source to it.phase }) { shown ->
                        val ownsViewport = shown.source == frame.source && shown.phase == frame.phase
                        val receivesInput = current && active && ownsViewport
                        SettingsGroup(
                            title = stringResource(R.string.remote_sessions),
                            items = buildList {
                                if (shown.sessions.isEmpty() && shown.loading) {
                                    // Skeleton rows with real-row geometry; data swaps in without a height jump.
                                    repeat(remoteSessionSkeletonCount(lastSessionRowCount)) { index ->
                                        add { RemoteSessionSkeletonRow(index) }
                                    }
                                } else if (shown.sessions.isEmpty()) add {
                                    SettingsItem(
                                        modifier = Modifier.heightIn(min = 64.dp),
                                        headlineContent = {
                                            Text(stringResource(R.string.remote_empty),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        },
                                        supportingContent = {
                                            Text(stringResource(R.string.remote_empty_hint),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                                        },
                                        leadingContent = {
                                            Icon(Icons.Rounded.Devices, null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                                        },
                                    )
                                }
                                for (session in shown.sessions) {
                                    val listing = displayed.forCatalogRow(session) ?: continue
                                    add {
                                        key(shown.source, session.terminalRoute, session.id, session.access?.binding) {
                                            var action by remember { mutableStateOf<String?>(null) }
                                            val actionsEnabled = receivesInput && !displayed.controlling
                                            fun acceptsInput() = receivesInput && shown.contains(vm.state.value, session, labels)
                                            val capabilities = listing.capabilitiesFor(session)
                                            val archived = session.status == "archived"
                                            val title = remember(session.id, session.title, currentLabel, labels) {
                                                session.catalogDisplayTitle(currentLabel, labels)
                                            }
                                            val directory = session.displayDirectory().takeIf { it.isNotBlank() }
                                            var showMenu by remember(archived, capabilities.rename, capabilities.archive) {
                                                mutableStateOf(false)
                                            }
                                            LaunchedEffect(archived, capabilities.rename, capabilities.archive) {
                                                if ((action == "rename" && !capabilities.rename) ||
                                                    (action == "archive" && (archived || !capabilities.archive))) action = null
                                            }
                                            DisposableEffect(session.id, ownsViewport, displayed.deviceId, displayed.confirmationPath) {
                                                onDispose { if (ownsViewport) visibleRows.remove(session.id) }
                                            }
                                            SettingsItem(
                                                modifier = Modifier.testTag("remote-session-row").onGloballyPositioned { coordinates ->
                                                    if (!ownsViewport) return@onGloballyPositioned
                                                    val bounds = coordinates.boundsInWindow()
                                                    val shown = bounds.width > 0 && bounds.height > 0
                                                    if (shown) visibleRows[session.id] = true else visibleRows.remove(session.id)
                                                }.clickable(enabled = receivesInput) {
                                                    if (acceptsInput()) {
                                                        forward = true; focus.clearFocus(); vm.selectSession(session)
                                                    }
                                                },
                                                headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                                supportingContent = if (directory == null) null else {
                                                    { Text(directory, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                                },
                                                leadingContent = { Icon(Icons.Rounded.ChatBubbleOutline, null) },
                                                trailingContent = {
                                                    // Fixed-height action area: rows keep one height with or without a menu button.
                                                    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        if (listing.sessionStatuses[listing.sessionKey(session.id)]?.requestId != null)
                                                            Text("?", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                                                        else RemoteSessionIndicator(resolveDrawerConversationIndicator(
                                                            isGenerating = listing.sessionStatuses[listing.sessionKey(session.id)]?.status == "active",
                                                            isSelected = false,
                                                            hasUnreadGeneration = listing.hasUnreadGeneration(session.id),
                                                        ))
                                                        Box {
                                                            IconButton(onClick = { if (acceptsInput()) showMenu = true }, enabled = receivesInput) {
                                                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.more))
                                                            }
                                                            AgoraDropdownMenu(
                                                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                                tonalElevation = 16.dp,
                                                                expanded = receivesInput && showMenu, onDismissRequest = { showMenu = false },
                                                            ) {
                                                                AgoraDropdownMenuItem(
                                                                    text = { Text(stringResource(R.string.info)) },
                                                                    leadingIcon = { Icon(Icons.Rounded.Info, null) },
                                                                    onClick = { showMenu = false; action = "info" },
                                                                )
                                                                if (capabilities.rename) AgoraDropdownMenuItem(
                                                                    text = { Text(stringResource(R.string.rename)) },
                                                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                                                    enabled = actionsEnabled,
                                                                    onClick = { showMenu = false; action = "rename" },
                                                                )
                                                                if (capabilities.archive && archived && capabilities.controlsFor(displayed.selectedAdapter.id).restore) {
                                                                    AgoraDropdownMenuItem(
                                                                        text = { Text(stringResource(R.string.remote_unarchive)) },
                                                                        leadingIcon = { Icon(Icons.Rounded.Unarchive, null) },
                                                                        enabled = actionsEnabled,
                                                                        onClick = {
                                                                            showMenu = false
                                                                            if (acceptsInput()) vm.archiveSession(session.id, restore = true)
                                                                        },
                                                                    )
                                                                }
                                                                if (capabilities.archive && !archived) AgoraDropdownMenuItem(
                                                                    text = { Text(stringResource(R.string.remote_archive), color = MaterialTheme.colorScheme.error) },
                                                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                                    enabled = actionsEnabled,
                                                                    onClick = { showMenu = false; action = "archive" },
                                                                )
                                                            }
                                                        }
                                                    }
                                                },
                                            )
                                            if (receivesInput && action == "info") RemoteSessionInfoDialog(session, title) { action = null }
                                            if (receivesInput && action == "rename") ChatRenameDialog(
                                                initialName = session.title,
                                                initialDisplayName = title,
                                                onSave = {
                                                    if (acceptsInput()) {
                                                        if (session.terminalRoute != null) vm.renameTerminal(session, it)
                                                        else vm.renameSession(session.id, it)
                                                    }
                                                    action = null
                                                },
                                                onDismiss = { action = null },
                                            )
                                            if (receivesInput && action == "archive") ChatDeleteConfirmDialog(
                                                phase = ChatDeleteDialogPhase.CONFIRM,
                                                title = stringResource(R.string.remote_archive_title),
                                                message = stringResource(R.string.remote_archive_message, remoteSourceName(displayed.selectedAdapter)),
                                                confirmLabel = stringResource(R.string.remote_archive),
                                                onConfirm = {
                                                    if (acceptsInput()) vm.archiveSession(session.id)
                                                    action = null
                                                },
                                                onDismiss = { action = null },
                                            )
                                        }
                                    }
                                }
                            },
                        )
                        }
                    }
                }
            }
            else -> RemoteDevices(displayed, vm, back) { forward = true }
        }
    }
    val progressVisible = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    SideEffect {
        progressVisible.targetState = state.deviceId != null && state.session == null && !state.addingDevice &&
            ((state.loading && state.sessions.isNotEmpty()) || state.loadingMore || state.controlling)
    }
    AnimatedVisibility(
        visibleState = progressVisible,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        enter = fadeIn(tween(300)),
        exit = fadeOut(tween(300)),
    ) {
        MotionAwareLinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
    }
    }
    }
}

@Composable
private fun RemoteSessionInfoDialog(session: RemoteSession, title: String, dismiss: () -> Unit) {
    InfoDialog(
        title = stringResource(R.string.info),
        lines = buildList {
            add(title)
            session.displayDirectory().takeIf { it.isNotBlank() }?.let { add(it) }
        },
        onDismiss = dismiss,
        selectable = true,
    )
}

/** A remote owner may use a different language. Read only installed app translations. */
internal fun Context.newChatLabels(): Set<String> {
    val codes = assets.locales.mapNotNullTo(linkedSetOf()) { tag ->
        val locale = Locale.forLanguageTag(tag.replace('_', '-'))
        when {
            locale.language == "zh" && (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) -> "zh-Hant"
            appLocaleFor(locale.toLanguageTag()) != null -> locale.toLanguageTag()
            appLocaleFor(locale.language) != null -> locale.language
            else -> null
        }
    }
    return codes.mapTo(hashSetOf()) { appLanguageResources(it).getString(R.string.new_chat) }
}

/** One rendered session list; the fading-out frame keeps its own source's rows. */
private data class RemoteSessionListFrame(
    val deviceId: String?,
    val source: String?,
    val sessions: List<RemoteSession>,
    val loading: Boolean,
) {
    val phase: Int get() = when { sessions.isNotEmpty() -> 2; loading -> 1; else -> 0 }

    /** Callbacks may already be queued when state changes, before the next composition. */
    fun contains(state: RemoteState, row: RemoteSession, labels: Set<String>): Boolean {
        if (state.deviceId != deviceId || state.confirmationPath != source || state.session != null) return false
        return state.catalogSessions(labels).any {
            it.id == row.id && it.terminalRoute == row.terminalRoute && it.access == row.access && it.title == row.title
        }
    }
}

/**
 * Skeleton rows for a cold catalog load. Six approximate one screenful; when the previous render
 * is known, match it so the list the data replaces barely changes height.
 */
internal fun remoteSessionSkeletonCount(lastRowCount: Int): Int =
    if (lastRowCount <= 0) 6 else lastRowCount.coerceAtMost(8)

private val skeletonTitleFractions = listOf(0.66f, 0.5f, 0.74f, 0.58f)
private val skeletonDirectoryFractions = listOf(0.42f, 0.3f, 0.5f, 0.36f)

/**
 * One placeholder session row. Each text slot reserves the exact line box of the real row with an
 * invisible nbsp Text under the inherited slot style, and the 48 dp action area matches the
 * stabilized trailing row, so real data swaps in without moving the layout.
 */
@Composable
private fun RemoteSessionSkeletonRow(index: Int) {
    SettingsItem(
        modifier = Modifier.testTag("remote-session-skeleton"),
        headlineContent = {
            Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                Text("\u00A0")
                ShimmerCapsule(skeletonTitleFractions[index % 4], 16.dp)
            }
        },
        supportingContent = {
            Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                Text("\u00A0")
                ShimmerCapsule(skeletonDirectoryFractions[index % 4], 12.dp)
            }
        },
        leadingContent = { Icon(Icons.Rounded.ChatBubbleOutline, null) },
        trailingContent = { Box(Modifier.width(18.dp).heightIn(min = 48.dp)) },
    )
}

/** Exact original drawer indicator sizes, priority, color and fade timing. */
@Composable
private fun RemoteSessionIndicator(indicator: DrawerConversationIndicator) {
    val unreadDescription = stringResource(R.string.conversation_unread_generation)
    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = indicator == DrawerConversationIndicator.GENERATING,
            enter = fadeIn(tween(200)), exit = fadeOut(tween(200)),
        ) {
            MotionAwareCircularProgressIndicator(
                modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary,
            )
        }
        AnimatedVisibility(
            visible = indicator == DrawerConversationIndicator.UNREAD,
            enter = fadeIn(tween(200)), exit = fadeOut(tween(200)),
        ) {
            Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                .semantics { contentDescription = unreadDescription })
        }
    }
}

@Composable
private fun RemoteDevices(state: RemoteState, vm: RemoteViewModel, onBack: () -> Unit,
    onForward: () -> Unit) {
    var deleteId by remember { mutableStateOf<String?>(null) }
    val enabled = !state.restoring && !state.saving
    CollapsingSettingsScaffold(title = stringResource(R.string.remote_title), onBack = onBack) {
        SettingsGroup(
            title = stringResource(R.string.remote_devices),
            items = buildList {
                if (state.devices.isEmpty() && !state.restoring && !state.storageError) add {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.remote_no_devices),
                            color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        supportingContent = { Text(stringResource(R.string.remote_no_devices_desc)) },
                        leadingContent = {
                            Icon(Icons.Rounded.Devices, null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        },
                    )
                }
                state.devices.forEach { device -> add { key(device.id) {
                    var menuOpen by remember { mutableStateOf(false) }
                    val status = when (device.status) {
                        RemoteDeviceStatus.IDLE -> McpConnectionStatus.IDLE
                        RemoteDeviceStatus.CONNECTING -> McpConnectionStatus.CONNECTING
                        RemoteDeviceStatus.CONNECTED -> McpConnectionStatus.CONNECTED
                        RemoteDeviceStatus.ERROR -> McpConnectionStatus.ERROR
                    }
                    SettingsItem(
                        modifier = Modifier.clickable(enabled = enabled) {
                            onForward(); vm.selectDevice(device.id)
                        },
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(device.name.ifBlank { stringResource(R.string.remote_device) }, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                RemoteStatusDot(status)
                            }
                        },
                        supportingContent = {
                            Column {
                                Text(device.address, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        leadingContent = { Icon(Icons.Rounded.Devices, null) },
                        trailingContent = { Box {
                            IconButton(onClick = { menuOpen = true }, enabled = enabled) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.options))
                            }
                            AgoraDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 16.dp) {
                                AgoraDropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, enabled = enabled,
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                    onClick = { menuOpen = false; onForward(); vm.editDevice(device.id) })
                                AgoraDropdownMenuItem(text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                    enabled = enabled, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { menuOpen = false; deleteId = device.id })
                            }
                        } },
                    )
                } } }
                add {
                    SettingsAddItem(label = stringResource(R.string.remote_add_device),
                        enabled = enabled,
                        onClick = { onForward(); vm.editDevice(null) })
                }
            },
        )
    }
    state.devices.firstOrNull { it.id == deleteId }?.let { device ->
        AlertDialog(onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.remote_delete_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.remote_delete_message, device.name.ifBlank { stringResource(R.string.remote_device) })) },
            confirmButton = { TextButton(enabled = enabled, onClick = { vm.removeDevice(device.id); deleteId = null }) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun RemoteAddDevice(state: RemoteState, vm: RemoteViewModel, active: Boolean, onBack: () -> Unit, onForward: () -> Unit) {
    val initial = remember { vm.editorConnection() }
    var name by remember { mutableStateOf(remoteDeviceName(initial?.name.orEmpty())) }
    var customName by remember { mutableStateOf(name.isNotBlank()) }
    var address by remember { mutableStateOf(initial?.address.orEmpty()) }
    var token by remember { mutableStateOf(initial?.token.orEmpty()) }
    var guideVisible by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    val pageActive by rememberUpdatedState(active && LocalSettingsScrollRetentionActive.current)
    SideEffect { if (!pageActive) closed = true }
    fun ownsEntry() = pageActive && !closed
    GuardedAnimatedContent(targetState = guideVisible, forward = guideVisible,
        contentKey = { if (it) "filo-guide" else "editor" }) { guide ->
        if (guide) SettingsFiloGuidePage(onBack = { if (ownsEntry()) guideVisible = false })
        else {
            val paneActive by rememberUpdatedState(LocalSettingsScrollRetentionActive.current)
            var paneClosed by remember { mutableStateOf(false) }
            SideEffect { if (!paneActive) paneClosed = true }
            fun ownsEditor() = ownsEntry() && !guideVisible && paneActive && !paneClosed
    CollapsingSettingsScaffold(
        title = stringResource(if (state.editedDeviceId == null) R.string.remote_add_device else R.string.remote_edit_device),
        onBack = { if (ownsEditor()) { closed = true; onBack() } },
        actions = { IconButton(onClick = { if (ownsEditor()) { onForward(); vm.saveDevice(address, token, name) } },
            enabled = ownsEditor() && !state.restoring && !state.saving && address.isNotBlank() && token.isNotBlank()) {
            Icon(Icons.Rounded.Save, stringResource(R.string.save))
        } },
    ) {
        SettingsGroupColumn {
        if (state.editedDeviceId == null) {
            val notify = LocalSnackbarMessage.current
            val invalid = stringResource(R.string.remote_scan_invalid)
            fun editable() = ownsEditor() && !state.restoring && !state.saving
            SettingsInstallationHelp(conch = false, enabled = editable(),
                onClick = { if (editable()) guideVisible = true })
            SettingsGroup(title = stringResource(R.string.peer_pair), items = listOf({
                PairingScanItem(editable(), stringResource(R.string.remote_scan_hint), notify) { code ->
                    if (editable()) {
                        val connection = FiloPairingCode.parse(code)
                        if (connection == null) notify(invalid)
                        else {
                            if (!customName) name = connection.name
                            address = connection.address
                            token = connection.token
                        }
                    }
                }
            }))
        }
        SettingsGroup(title = stringResource(R.string.remote_connection), items = listOf({
            SettingsIconContent(Icons.Rounded.Devices) {
                McpLabeledField(label = stringResource(R.string.shell_device_name), value = name,
                    onValueChange = {
                        if (ownsEditor()) {
                            name = it
                            customName = it.isNotBlank()
                        }
                    }, placeholder = stringResource(R.string.remote_device))
            }
        }, {
            SettingsIconContent(Icons.Rounded.Link) {
                McpLabeledField(label = stringResource(R.string.remote_address), value = address,
                    onValueChange = { if (ownsEditor()) address = it }, keyboardType = KeyboardType.Uri,
                    supportingText = stringResource(R.string.remote_connection_hint),
                    placeholder = stringResource(R.string.remote_address_placeholder))
            }
        }, {
            SettingsIconContent(Icons.Rounded.Key) {
                McpLabeledField(label = stringResource(R.string.remote_token), value = token,
                    onValueChange = { if (ownsEditor()) token = it }, keyboardType = KeyboardType.Password, password = true,
                    placeholder = stringResource(R.string.remote_token_placeholder))
            }
        }))
        }
    }
        }
    }
}
