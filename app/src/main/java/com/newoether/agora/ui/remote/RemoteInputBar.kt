package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.inferModelAlias
import com.newoether.agora.remote.*
import com.newoether.agora.ui.chat.*
import com.newoether.agora.ui.chat.bottombar.*
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu

// Input and menu lifetimes are scoped separately to the draft and current grant.
internal class RemoteDraftInput(text: String) {
    val sendEdits = com.newoether.agora.viewmodel.SendEditBinding()
    val field = TextFieldState(text)
    val focus = FocusRequester()
}

internal class RemoteInputMenus {
    val active = mutableStateOf<String?>(null)
    var lastModelDismissTime = 0L
    var lastContextDismissTime = 0L
    var lastToolsDismissTime = 0L
}

@Composable
internal fun RemoteInputPermission(state: RemoteState, vm: RemoteViewModel, permissions: MutableState<Boolean>) {
    val haptics = LocalAgoraHaptics.current
    var showPermissions by permissions
    val permissionChoices = state.permissionChoices
    val selectedPermission = state.selectedPermission
    LaunchedEffect(state.canEditPermission) { if (!state.canEditPermission) showPermissions = false }
    if (showPermissions && state.canEditPermission) {
        val target = state.accessOwner
        RemotePermissionSheet(selectedPermission, remoteSourceName(state.selectedAdapter), permissionChoices, { showPermissions = false }) {
            if (vm.state.value.accessOwner == target && vm.state.value.canEditPermission) {
                haptics.selection()
                vm.desktopControl(it)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RemoteInputBar(
    state: RemoteState, vm: RemoteViewModel, active: Boolean, input: RemoteDraftInput,
    expanded: Boolean, setExpanded: (Boolean) -> Unit, expanding: Boolean,
    focusChanged: (Boolean) -> Unit, onMediaClick: (List<String>, Int) -> Unit,
    uncovered: Boolean, choices: @Composable RowScope.(Boolean) -> Unit,
) {
    val owner = state.owner ?: return
    val haptics = LocalAgoraHaptics.current
    val visibleHaptics by rememberUpdatedState(haptics.takeIf { uncovered })
    val field = input.field
    val focus = input.focus
    val attempt = state.attempts[owner]
    val attachments = state.attachments[owner].orEmpty()
    LaunchedEffect(owner, field) { snapshotFlow { field.text.toString() }.collect { vm.editDraft(owner, it) } }
    var clearedAttempt by remember(owner) {
        mutableStateOf(attempt?.takeIf { it.releasesComposer }?.clientId)
    }
    var shownBusyAttempt by remember(owner) { mutableStateOf(clearedAttempt) }
    val send = state.sendAvailability(active, attempt, shownBusyAttempt, field.text.isNotBlank() || attachments.isNotEmpty())
    val submitting = send.submitting
    LaunchedEffect(owner, attempt) {
        if (attempt?.releasesComposer == true && clearedAttempt != attempt.clientId) {
            // Queue ownership ends Busy immediately. A later history row must not restart it.
            if (attempt.delivery == RemoteDelivery.QUEUED) shownBusyAttempt = attempt.clientId
            clearedAttempt = attempt.clientId
            if (!attempt.draftEdited && state.drafts[owner].isNullOrEmpty() && field.text.toString() == attempt.text) {
                field.edit { replace(0, length, "") }
            }
            setExpanded(false)
            visibleHaptics?.confirm()
        }
    }
    val voiceCanSend = send.voiceCanSend
    val voice = rememberComposerVoice(owner, active && !submitting, field, attachments, voiceCanSend) {
        vm.editDraft(owner, field.text.toString())
        if (vm.state.value.owner == owner) vm.send(owner, input.sendEdits.capture(owner))
    }
    RemoteImagePaste(
        owner, vm, active && state.capabilities.uploads && !submitting &&
            attempt?.delivery != RemoteDelivery.UNKNOWN,
    ) { pasteModifier ->
        ChatComposerLayout(field, focus, focusChanged, expanded, expanding,
            onExpand = { setExpanded(true) }, onCollapse = { setExpanded(false) },
            inputModifier = pasteModifier,
            statusContent = {
                key(owner) {
                    val access = state.accessOwner?.takeIf(state::allowsQueueRemoval)
                    val removableIds = remember(state.queued) { state.queued.removableQueueIds() }
                    ComposerStatusColumn(state.queued, { it.id }) { queued ->
                        val removable = access != null && queued.id in removableIds
                        QueuedMessageRow(
                            text = queued.text,
                            attachmentCount = queued.attachmentCount,
                            onRemove = if (removable) ({ vm.removeQueued(access, queued.id) }) else null,
                            removeEnabled = active && !state.isStopping && !state.controlling &&
                                !state.controlPending && !state.settingsPending,
                        )
                    }
                }
            },
            attachmentContent = {
                if (attachments.isNotEmpty()) AttachmentPreviewRow(
                    attachments = attachments, editable = active && !submitting,
                    onRemove = { vm.removeAttachment(owner, it) }, onRetry = { vm.retryAttachment(owner, it) },
                    onAllMediaClick = onMediaClick, onFileContentClick = null, onPdfPagesClick = null,
                )
            },
            controls = {
                ComposerVoiceControls(voice = voice, controls = {
                    ComposerControlGroup(voice = voice) { choices(submitting) }
                }) {
                    if (voice?.active == true) {
                        ComposerSendButton(
                            isActionable = voice.phase == ComposerVoicePhase.RECORDING && voiceCanSend,
                            isBusy = voice.sendPending || submitting,
                        ) { voice.finishAndSend() }
                    } else {
                        ComposerSendButton(
                            isActionable = send.actionable, isBusy = submitting || state.isStopping,
                            showStop = send.showStop, onBusyShown = { shownBusyAttempt = attempt?.clientId },
                        ) {
                            if (send.showStop) {
                                haptics.interrupt()
                                vm.stop(state.runningTurn)
                            } else {
                                vm.editDraft(owner, field.text.toString())
                                vm.send(owner, input.sendEdits.capture(owner))
                            }
                        }
                    }
                }
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RowScope.RemoteInputChoices(
    state: RemoteState, vm: RemoteViewModel, active: Boolean, submitting: Boolean,
    menus: RemoteInputMenus, panels: RemoteComposerPanels, editor: RemoteComposerEditor?,
    usage: RemoteRuntime?, showPermissions: () -> Unit,
) {
    val owner = state.owner ?: return
    val activeMenuState = menus.active
    var activeMenu by activeMenuState
    val stopping = state.isStopping
    val haptics = LocalAgoraHaptics.current
    val permissionChoices = state.permissionChoices
    val selectedPermission = state.selectedPermission
    // Keep native model text visible even when switching is unavailable.
    RemoteAttachmentPicker(owner, active, state.capabilities.uploads && !submitting, vm)
    val retryModels = state.isDraft && state.models.isEmpty()
    val modelChoice = active && state.canChooseModel &&
        (state.isDraft || state.selectedModel != null && state.models.isNotEmpty()) &&
        !state.modelsLoading && !state.loading &&
        !submitting && !stopping && !state.controlling
    val resolvingModel = state.loading || state.modelsLoading ||
        (!state.isDraft && state.canRead && !state.hydrationEnabled && !state.error && state.runtime == null)
    ComposerModelSelector(
        displayText = (state.models.takeIf { state.capabilities.models }
            ?.firstOrNull { it.id == state.selectedModel }?.displayName(state.selectedAdapter.family)
            ?: state.selectedModel?.let(::inferModelAlias)) ?: stringResource(
                when {
                    resolvingModel -> R.string.loading_label
                    retryModels -> R.string.retry
                    state.isDraft -> R.string.select_model
                    else -> R.string.remote_model_unavailable
                }),
        isModelValid = state.selectedModel != null || modelChoice,
        expanded = activeMenu == "model" && modelChoice,
        enabled = modelChoice,
        onClick = {
            val now = System.currentTimeMillis()
            if (retryModels) vm.refreshModels()
            else if (activeMenu == "model") activeMenu = null
            else if (now - menus.lastModelDismissTime > 200) {
                activeMenu = "model"
                if (state.capabilities.models) vm.refreshModels()
            }
        },
        onDismissRequest = {
            if (activeMenu == "model") {
                activeMenu = null
                menus.lastModelDismissTime = System.currentTimeMillis()
            }
        },
        menuContent = {
            val sortedModels = remember(state.models, state.capabilities.models, state.selectedAdapter.family) {
                if (state.capabilities.models) state.models.menuOrder(state.selectedAdapter.family) else emptyList()
            }
            if (!state.capabilities.models) AgoraDropdownMenuItem(
                text = { Text(stringResource(R.string.remote_model_unavailable)) },
                leadingIcon = { Icon(Icons.Rounded.Block, null) },
                enabled = false,
                onClick = {},
            ) else if (sortedModels.isEmpty()) AgoraDropdownMenuItem(
                text = { Text(stringResource(if (state.modelsLoading) R.string.loading_label else R.string.retry)) },
                leadingIcon = { Icon(if (state.modelsLoading) Icons.Rounded.HourglassEmpty else Icons.Rounded.Refresh, null) },
                enabled = !state.modelsLoading,
                onClick = vm::refreshModels,
            )
            sortedModels.forEach { model ->
                ComposerModelMenuItem(
                    displayText = model.displayName(state.selectedAdapter.family),
                    selected = model.id == state.selectedModel,
                    enabled = modelChoice,
                    onClick = {
                        haptics.selection()
                        vm.setModel(model.id)
                        activeMenu = null
                        menus.lastModelDismissTime = 0L
                    },
                )
            }
        },
    )
    RemoteContextIndicator(state.accessOwner, usage,
        expanded = activeMenu == "context",
        onClick = {
            val now = System.currentTimeMillis()
            if (activeMenu == "context") activeMenu = null
            else if (now - menus.lastContextDismissTime > 200) activeMenu = "context"
        },
        onDismissRequest = {
            if (activeMenu == "context") {
                activeMenu = null
                menus.lastContextDismissTime = System.currentTimeMillis()
            }
        },
    )
    ExposedDropdownMenuBox(
        expanded = activeMenu == "tools",
        onExpandedChange = { }
    ) {
        IconButton(
            onClick = {
                val now = System.currentTimeMillis()
                if (activeMenu == "tools") {
                    activeMenu = null
                } else if (now - menus.lastToolsDismissTime > 200) {
                    activeMenu = "tools"
                }
            },
            enabled = active,
            modifier = Modifier.size(32.dp).menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = active)
        ) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.tools), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        AgoraExposedDropdownMenu(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            expanded = activeMenu == "tools",
            onDismissRequest = {
                if (activeMenu == "tools") {
                    activeMenu = null
                    menus.lastToolsDismissTime = System.currentTimeMillis()
                }
            },
            matchAnchorWidth = false,
        ) {
            if (editor != null) {
                RemoteComposerMenu(editor, active, activeMenuState, panels)
            } else {
                RemoteChoiceMenu(state, vm, active, activeMenuState, panels)
            }
            if (permissionChoices.isNotEmpty()) {
                AgoraDropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Shield, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(stringResource(R.string.remote_permission))
                                permissionChoices.firstOrNull { it.wire == selectedPermission }?.let {
                                    Text(
                                        permissionLabel(it, state.runtime?.pendingPermission != null),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active && state.canEditPermission)
                                            MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
                                    )
                                }
                            }
                        }
                    },
                    enabled = active && state.canEditPermission,
                    onClick = { activeMenu = null; showPermissions() },
                )
            }
        }
    }
}
