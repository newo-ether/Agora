package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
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
    val label = when (status) {
        "Waiting for desktop", "Waiting for phone", "Some chats pending" -> R.string.peer_pending_chat
        "Transferring attachments", "Connecting" -> R.string.peer_syncing
        "Generation active" -> R.string.peer_pending_chat
        "Missing attachment", "History limit", "Unsupported history" -> R.string.peer_blocked
        else -> peerStatus(status)
    }
    // Reserve the same title space, but align each fading indicator/label pair as a unit.
    IdentityLabelCrossfade(label, Modifier.width(120.dp)) { textId ->
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerStatus(indicator, tint, besideLabel = true)
            Text(
                text = stringResource(textId),
                modifier = Modifier.widthIn(max = 88.dp),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = tint,
            )
        }
    }
}
