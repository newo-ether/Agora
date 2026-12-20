package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.ui.motion.IdentityLabelCrossfade
import com.newoether.agora.ui.settings.peerChatStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberDrawerPeer(visible: Boolean): com.newoether.agora.sync.PeerSyncService? {
    val application = LocalContext.current.applicationContext as? AgoraApplication
    return produceState<com.newoether.agora.sync.PeerSyncService?>(null, visible, application) {
        value = if (visible && application != null) {
            withContext(Dispatchers.IO) { application.requireContainer().peerSync }
        } else null
    }.value
}

@Composable
internal fun DrawerTrailingStatus(status: String?, indicator: DrawerConversationIndicator, tint: Color) {
    val shared = !status.isNullOrBlank()
    if (!shared) {
        DrawerStatus(indicator, tint)
        return
    }
    DrawerStatus(indicator, tint, besideSync = true)
    // Only the delivery glyph crossfades. A sync update must not restart the generation spinner.
    val gap = if (indicator == DrawerConversationIndicator.NONE) 8.dp else 6.dp
    IdentityLabelCrossfade(status, Modifier.padding(start = gap).size(16.dp)) { state ->
        val (glyph, color) = when (state) {
            "Synced" -> Icons.Rounded.CheckCircle to tint.copy(alpha = .65f)
            "Paused" -> Icons.Rounded.Pause to MaterialTheme.colorScheme.onSurfaceVariant
            "Syncing", "Transferring attachments", "Connecting" -> Icons.Rounded.Sync to tint
            "Update both devices to sync",
            "Peer not sharing", "Peer rejected",
            "Sync blocked", "Missing attachment", "History limit", "Unsupported history", "Storage unavailable" ->
                Icons.Rounded.Error to MaterialTheme.colorScheme.error
            else -> Icons.Rounded.Schedule to tint
        }
        Icon(glyph, stringResource(peerChatStatus(state)), Modifier.size(16.dp), tint = color)
    }
}
