package com.newoether.agora.remote.tools

import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.remote.remoteSourceNameRes
import com.newoether.agora.viewmodel.ShellConfirmationController
import java.io.File

internal fun remoteProvider(
    context: Context,
    store: RemoteToolStore,
    directory: RemoteToolDirectory,
    settings: SettingsRepository,
    prompts: ShellConfirmationController,
) = RemoteToolProvider(
    store, directory, RemoteToolReceipts(File(context.noBackupFilesDir, "remote-tool-receipts")),
    confirm = { consent ->
        val header = listOf(consent.device, consent.source, consent.title).joinToString(" · ")
        val body = when (consent.action) {
            "read_messages" -> context.getString(R.string.remote_tools_read_prompt, consent.detail)
            "stop_turn" -> context.getString(R.string.remote_tools_stop_prompt, consent.detail)
            else -> context.getString(R.string.remote_tools_send_prompt) + "\n\n" + consent.detail
        }
        prompts.confirmRemote(context.getString(R.string.remote_title), "$header\n\n$body", consent.owner)
    },
    enabledForChat = { id -> "remote" !in settings.conversationSettings.value[id]?.disabledToolGroups.orEmpty() },
    sourceName = { id -> context.getString(remoteSourceNameRes(id)) + " ($id)" },
)
