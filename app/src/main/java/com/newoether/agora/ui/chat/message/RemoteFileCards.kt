package com.newoether.agora.ui.chat.message

import android.content.Intent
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

internal val LocalRemoteFileLoader =
    staticCompositionLocalOf<(suspend (RemoteFileReference, File) -> File)?> { null }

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
            MarkdownVideoCard(media.key, Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(16f / 9f),
                attachment = media)
        } else {
            MarkdownAudioCard(media.key, ref.name, Modifier.padding(vertical = 4.dp).widthIn(max = 320.dp)
                .fillMaxWidth(), attachment = media)
        }
        return
    }
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<File?>(null) }
    var visFailed by remember(ref) { mutableStateOf(false) }
    if (html && ref.inlineLink != null && !visFailed) {
        var document by remember(ref) { mutableStateOf<HtmlPreviewDocument?>(null) }
        LaunchedEffect(ref) {
            try {
                val file = load(ref, directory)
                document = withContext(Dispatchers.IO) {
                    try { HtmlPreviewDocument(file.readText(), visualization = true) }
                    finally { file.delete() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { visFailed = true }
        }
        val vis = document
        if (vis == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else HtmlPreviewBrowser(vis.html, Modifier.fillMaxWidth(), visualization = vis)
        return
    }
    ElevatedCard(
        enabled = !loading,
        onClick = {
            loading = true
            failed = false
            scope.launch {
                try {
                    val file = local?.takeIf(File::exists) ?: load(ref, directory)
                    local = file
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
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(when {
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
    }
}
