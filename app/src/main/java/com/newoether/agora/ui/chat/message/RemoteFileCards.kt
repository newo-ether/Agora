package com.newoether.agora.ui.chat.message

import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.text.style.TextOverflow
import com.newoether.agora.remote.RemoteProgress
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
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
import androidx.core.content.FileProvider
import com.newoether.agora.R
import com.newoether.agora.model.RemoteFileReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

internal typealias RemoteFileLoader = suspend (RemoteFileReference, File, RemoteProgress?) -> File?
internal val LocalRemoteFileLoader = staticCompositionLocalOf<RemoteFileLoader?> { null }

@Composable
internal fun downloadLabel(progress: MarkdownVideoDownload.Downloading): String {
    val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, progress.loaded)
    return if (progress.total > 0) "$size · ${progress.loaded * 100 / progress.total}%" else size
}

internal val LocalRemoteInlineFiles = compositionLocalOf<Map<String, RemoteFileReference>> { emptyMap() }

@Composable
internal fun RemoteFileCards(files: List<RemoteFileReference>) {
    for (ref in files) key(ref.messageId, ref.revision, ref.index) {
        RemoteFileCard(ref)
    }
}

@Composable
private fun RemoteFileCard(ref: RemoteFileReference) {
    val load = LocalRemoteFileLoader.current ?: return
    val context = LocalContext.current
    val notify = com.newoether.agora.ui.common.LocalSnackbarMessage.current
    val html = ref.mime == "text/html"
    val playback = LocalRemotePlayback.current
    val directory = remember(context) { File(context.cacheDir, "shared/remote") }
    if (ref.mime.startsWith("video/") || ref.mime.startsWith("audio/")) {
        val media = remember(playback, ref) {
            remoteMediaFile(playback, ref, directory, load)
        }
        if (ref.mime.startsWith("video/")) {
            LaunchedEffect(media) { media.restore() }
            MarkdownVideoCard(media.key, Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(16f / 9f),
                attachment = media)
        } else {
            MarkdownAudioCard(media.key, ref.name, Modifier.padding(vertical = 4.dp).widthIn(max = 320.dp)
                .fillMaxWidth(), attachment = media)
        }
        return
    }
    val inlineLink = ref.inlineLink
    if (html && inlineLink != null) {
        val media = remember(playback, ref) { remoteMediaFile(playback, ref, directory, load) }
        MarkdownHtmlPreviewCard(inlineLink, "Visualize", Modifier.fillMaxWidth(), visualization = media)
        return
    }
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(MarkdownVideoDownload.Downloading(0, -1)) }
    val duration = if (LocalAgoraMotionPolicy.current.reduceMotion) 0 else 180
    val colors = MaterialTheme.colorScheme
    val color by animateColorAsState(
        if (loading) colors.secondaryContainer else colors.surfaceContainerLow, tween(duration), label = "fileColor")
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = color, contentColor = colors.onSurface),
        onClick = {
            if (loading) return@ElevatedCard
            progress = MarkdownVideoDownload.Downloading(0, -1)
            loading = true
            failed = false
            scope.launch {
                try {
                    val file = checkNotNull(load(ref, directory) { read, total ->
                        progress = MarkdownVideoDownload.Downloading(read, total)
                    })
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ref.mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: CancellationException) { throw e }
                catch (_: android.content.ActivityNotFoundException) {
                    notify(context.getString(R.string.markdown_link_no_handler))
                }
                catch (_: Exception) { failed = true }
                finally { loading = false }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(duration))) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when {
                    html -> Icons.Rounded.Code
                    else -> Icons.Rounded.AttachFile
                }, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(ref.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedVisibility(visible = loading, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) {
                    Text(downloadLabel(progress), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
                }
                AnimatedVisibility(visible = failed, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) {
                    Surface(Modifier.padding(start = 8.dp), shape = CircleShape, color = colors.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.retry), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            AnimatedVisibility(visible = loading, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) {
                if (progress.total > 0) LinearProgressIndicator(
                    progress = { (progress.loaded.toFloat() / progress.total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                ) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}
