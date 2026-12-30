package com.newoether.agora.ui.remote

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.R
import com.newoether.agora.model.copyTextWithCitations
import com.newoether.agora.remote.RemoteMessageActions
import com.newoether.agora.remote.RemoteMessageActionBinding
import com.newoether.agora.ui.chat.ChatForkConfirmDialog
import com.newoether.agora.ui.chat.ExternalMessageActions
import com.newoether.agora.ui.chat.launchConversationShare
import com.newoether.agora.ui.common.LocalAgoraHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private data class PendingFork(val row: String, val grant: RemoteMessageActions)

@Composable
internal fun rememberRemoteMessageActions(binding: RemoteMessageActionBinding): ExternalMessageActions? {
    val owner = binding.owner ?: return null
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val scope = rememberCoroutineScope()
    var fork by remember(owner) { mutableStateOf<PendingFork?>(null) }
    var submitting by remember(owner) { mutableStateOf(false) }
    fork?.let { target ->
        val grant = binding.forkGrant(target.row)
        LaunchedEffect(grant, submitting) {
            if (!submitting && grant != target.grant) fork = null
        }
        ChatForkConfirmDialog(fromMessage = true, pending = submitting, onDismiss = { fork = null }, onConfirm = {
            if (!submitting) {
                submitting = binding.fork(target.row, target.grant) {
                    if (it) haptics.confirm()
                    submitting = false
                    fork = null
                }
                if (!submitting) fork = null
            }
        })
    }
    return remember(binding, context, haptics) {
        ExternalMessageActions(
            permissions = binding::permissions,
            edit = { id, text ->
                suspendCancellableCoroutine { continuation ->
                    val accepted = binding.edit(id, text) {
                        if (it) haptics.confirm()
                        continuation.resume(it)
                    }
                    if (!accepted) continuation.resume(false)
                }
            },
            switch = { id, direction ->
                if (binding.switch(id, direction)) haptics.selection()
            },
            regenerate = { id ->
                binding.regenerate(id).also { if (it) haptics.confirm() }
            },
            fork = { id -> binding.forkGrant(id)?.let { fork = PendingFork(id, it) } },
            share = { row ->
                scope.launch { shareRemoteText(context) { row.copyTextWithCitations() } }
            },
            delete = binding::delete,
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
