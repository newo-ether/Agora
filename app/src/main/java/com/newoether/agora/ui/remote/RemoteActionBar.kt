package com.newoether.agora.ui.remote

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.R
import com.newoether.agora.model.copyTextWithCitations
import com.newoether.agora.remote.RemoteMessageActions
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.remote.RemoteSource
import com.newoether.agora.remote.actionDescription
import com.newoether.agora.remote.messageActionAccess
import com.newoether.agora.remote.messageActionsIdle
import com.newoether.agora.ui.chat.ChatForkConfirmDialog
import com.newoether.agora.ui.chat.ExternalMessageActions
import com.newoether.agora.ui.chat.MessagePermissions
import com.newoether.agora.ui.chat.launchConversationShare
import com.newoether.agora.ui.common.LocalAgoraHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private data class PendingFork(val row: String, val grant: RemoteMessageActions)

@Composable
internal fun rememberRemoteMessageActions(state: RemoteState, vm: RemoteViewModel): ExternalMessageActions? {
    val owner = state.accessOwner ?: return null
    val agoraDesktop = state.selectedAdapter.verifiedSource == RemoteSource.AGORA
    if (!state.verifiedSessionAccess || state.isDraft || !agoraDesktop && !state.controls.messageActions) return null
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val scope = rememberCoroutineScope()
    val descriptions = remember(state.messageGroups, agoraDesktop) {
        state.messageGroups.mapNotNull { group ->
            group.actionDescription()?.takeIf { agoraDesktop || it.revision.isNotBlank() }?.let { group.stub.id to it }
        }.toMap()
    }
    val access = state.messageActionAccess
    val grants = remember(descriptions, access) {
        if (access) descriptions.filterValues { it.revision.isNotBlank() } else emptyMap()
    }
    val busy = state.controlling || state.controlPending || !state.messageActionsIdle
    var fork by remember(owner) { mutableStateOf<PendingFork?>(null) }
    var submitting by remember(owner) { mutableStateOf(false) }
    fork?.let { target ->
        LaunchedEffect(grants[target.row], submitting) {
            if (!submitting && grants[target.row] != target.grant) fork = null
        }
        ChatForkConfirmDialog(fromMessage = true, pending = submitting, onDismiss = { fork = null }, onConfirm = {
            if (!submitting) {
                submitting = vm.messageAction(owner, target.row, target.grant, "fork") {
                    if (it) haptics.confirm()
                    submitting = false
                    fork = null
                }
                if (!submitting) fork = null
            }
        })
    }
    return remember(vm, owner, descriptions, grants, busy, agoraDesktop, context, haptics) {
        ExternalMessageActions(
            permissions = { id ->
                val grant = grants[id]
                val position = descriptions[id]
                MessagePermissions(
                    revision = grant?.revision,
                    edit = grant?.edit == true,
                    regenerate = grant?.regenerate == true,
                    fork = grant?.fork == true,
                    delete = grant?.delete == true,
                    branchIndex = position?.branchIndex ?: 0,
                    branchCount = position?.branchCount ?: 1,
                    pending = busy || grant == null && (position?.branchCount ?: 1) > 1,
                    agoraDesktop = agoraDesktop,
                )
            },
            edit = { id, text ->
                suspendCancellableCoroutine { continuation ->
                    val grant = grants[id]
                    if (grant == null || !vm.messageAction(owner, id, grant, "edit", text) {
                            if (it) haptics.confirm()
                            continuation.resume(it)
                        }) continuation.resume(false)
                }
            },
            switch = { id, direction ->
                val action = if (direction < 0) "previous" else "next"
                grants[id]?.let { if (vm.messageAction(owner, id, it, action)) haptics.selection() }
            },
            regenerate = { id ->
                grants[id]?.let { vm.messageAction(owner, id, it, "regenerate") }?.also {
                    if (it) haptics.confirm()
                } ?: false
            },
            fork = { id -> grants[id]?.let { fork = PendingFork(id, it) } },
            share = { row ->
                scope.launch { shareRemoteText(context) { row.copyTextWithCitations() } }
            },
            delete = { id, done -> grants[id]?.let { vm.messageAction(owner, id, it, "delete", done = done) } ?: false },
        )
    }
}

internal suspend fun shareRemoteText(context: android.content.Context, content: suspend () -> String) {
    try {
        launchConversationShare(context, content(), context.getString(R.string.conversation_share))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        val error = context.getString(R.string.conversation_share_failed, e.javaClass.simpleName)
        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
    }
}
