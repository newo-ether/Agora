package com.newoether.agora.ui.remote

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.R
import com.newoether.agora.model.copyTextWithCitations
import com.newoether.agora.remote.RemoteMessageActions
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.remote.actionGrant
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
    if (!state.verifiedSessionAccess || !state.controls.messageActions || state.isDraft) return null
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val scope = rememberCoroutineScope()
    val grants = remember(state.messageGroups) {
        state.messageGroups.mapNotNull { group -> group.actionGrant()?.let { group.stub.id to it } }.toMap()
    }
    val busy = state.controlling || state.controlPending || state.runtime?.isRunning == true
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
    return remember(vm, owner, grants, busy, context, haptics) {
        ExternalMessageActions(
            permissions = { id ->
                grants[id]?.let {
                    MessagePermissions(it.revision, it.edit, it.regenerate, it.fork, it.delete,
                        it.branchIndex, it.branchCount, busy)
                } ?: MessagePermissions(pending = busy)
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
