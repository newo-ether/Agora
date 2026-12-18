package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.AgoraApplication
import com.newoether.agora.R
import com.newoether.agora.ui.motion.IdentityLabelCrossfade
import com.newoether.agora.ui.settings.peerStatus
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
    if (status.isNullOrBlank()) {
        DrawerStatus(indicator, tint)
        return
    }
    // Keep the title and status bounds unchanged while indicators or labels crossfade.
    Box(Modifier.width(26.dp)) { DrawerStatus(indicator, tint) }
    val label = when (status) {
        "Waiting for desktop", "Waiting for phone", "Some chats pending" -> R.string.peer_pending_chat
        "Transferring attachments", "Connecting" -> R.string.peer_syncing
        "Generation active" -> R.string.peer_pending_chat
        "Missing attachment", "History limit", "Unsupported history" -> R.string.peer_blocked
        else -> peerStatus(status)
    }
    IdentityLabelCrossfade(label, Modifier.padding(start = 6.dp).width(88.dp)) {
        Text(
            text = stringResource(it),
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = tint,
        )
    }
}
