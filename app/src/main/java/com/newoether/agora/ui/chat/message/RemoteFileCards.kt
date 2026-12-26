package com.newoether.agora.ui.chat.message

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Code
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.newoether.agora.R
import com.newoether.agora.model.RemoteFileReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

internal val LocalRemoteFileLoader =
    staticCompositionLocalOf<(suspend (RemoteFileReference, File) -> File)?> { null }

internal val LocalRemoteInlineFiles = compositionLocalOf<Map<String, RemoteFileReference>> { emptyMap() }

@Composable
internal fun RemoteFileCards(files: List<RemoteFileReference>) {
    val load = LocalRemoteFileLoader.current ?: return
    val context = LocalContext.current
    for (ref in files) key(ref.messageId, ref.revision, ref.index) {
        val html = ref.mime == "text/html"
        val media = ref.mime.startsWith("video/") || ref.mime.startsWith("audio/")
        val scope = rememberCoroutineScope()
        var loading by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var source by remember { mutableStateOf<String?>(null) }
        var local by remember { mutableStateOf<File?>(null) }
        ElevatedCard(
            enabled = !loading,
            onClick = {
                loading = true
                failed = false
                scope.launch {
                    try {
                        val file = local?.takeIf(File::exists) ?: load(ref, File(context.cacheDir, "shared/remote"))
                        local = file
                        if (html) {
                            source = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                try { file.readText() } finally { file.delete() }
                            }
                        } else if (!media) {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ref.mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed = true }
                    finally { loading = false }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when {
                    media -> Icons.Rounded.PlayArrow
                    html -> Icons.Rounded.Code
                    else -> Icons.Rounded.AttachFile
                }, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(ref.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (failed) {
                    Spacer(Modifier.width(8.dp))
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.retry), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            source?.let { HtmlPreviewBrowser(it, Modifier.fillMaxWidth().height(320.dp)) }
            if (media) local?.let { file ->
                val player = remember(file) {
                    ExoPlayer.Builder(context.applicationContext).build().apply {
                        setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
                        prepare()
                        playWhenReady = true
                    }
                }
                DisposableEffect(player) { onDispose { player.release(); file.delete() } }
                AndroidView(factory = { PlayerView(it).apply { this.player = player; controllerShowTimeoutMs = 0 } },
                    modifier = Modifier.fillMaxWidth().height(if (ref.mime.startsWith("video/")) 220.dp else 100.dp))
            }
        }
    }
}
