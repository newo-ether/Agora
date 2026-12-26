package com.newoether.agora.ui.chat.message

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.newoether.agora.R
import com.newoether.agora.sync.AnswerTransfers
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.newoether.agora.ui.chat.MEDIA_STATE_CROSSFADE_MILLIS
import com.newoether.agora.ui.chat.VideoActionsSheet
import com.newoether.agora.ui.chat.VideoPlayer
import com.newoether.agora.ui.chat.rememberVideoPoster
import com.newoether.agora.ui.common.DialogSnackbarHost
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where an inline Markdown video is played from. */
internal sealed interface MarkdownVideoSource {
    data class Remote(val url: String) : MarkdownVideoSource
    data class Local(val file: LocalFileTarget) : MarkdownVideoSource
    /** A file on a Conch device; it is copied into the app cache before playback. */
    data class Conch(val server: String, val path: String) : MarkdownVideoSource
}

/**
 * Resolves a video destination. Readable local roots play in place, other Local Sandbox rootfs
 * paths and Conch devices copy into the app cache before playback, and HTTP(S) videos stream
 * directly. Every other destination keeps its ordinary text link.
 */
internal fun markdownVideoSource(link: String): MarkdownVideoSource? {
    val raw = markdownVideoLink(link) ?: return null
    return when (val target = resolveMarkdownDestination(raw)) {
        is MarkdownDestination.Web -> MarkdownVideoSource.Remote(target.url)
        is MarkdownDestination.File -> MarkdownVideoSource.Local(target.target)
        is MarkdownDestination.Device -> MarkdownVideoSource.Conch(target.link.server, target.link.path)
        null -> null
    }
}

/**
 * Poster card for an inline Markdown video. The card shows one display-only frame decoded from the
 * resolved file; tapping it opens the answer's media viewer on this video, or the full-screen
 * player where no answer gallery is provided.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MarkdownVideoCard(
    link: String, modifier: Modifier = Modifier, owner: String? = null, attachment: RemoteMediaFile? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val notify = LocalSnackbarMessage.current
    // Remote sessions have no media owner, so a Conch video stays an inert card there.
    val media = LocalShellMarkdownMedia.current
    val haptics = LocalAgoraHaptics.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    val source = remember(link, attachment) { if (attachment == null) markdownVideoSource(link) else null }
    if (attachment == null && source == null && LocalRemoteFileLoader.current != null) {
        Text(link.substringAfterLast('/').substringAfterLast('\\') + " · " +
            resources.getString(R.string.markdown_link_file_unavailable),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val answers = if (owner == null) null else media?.peerAnswers
    val scope = rememberCoroutineScope()
    var received by remember(link, owner) { mutableStateOf<File?>(null) }
    var fetching by remember(link, owner) { mutableStateOf(false) }
    val managedDownload = (source is MarkdownVideoSource.Conch || source is MarkdownVideoSource.Remote) && media != null
    val download = if (managedDownload) media.videos.peek(link) else null
    val readyFile = attachment?.cached ?: received ?: (download as? MarkdownVideoDownload.Ready)?.file
    var playingUri by remember(link) { mutableStateOf<String?>(null) }
    var actionsVisible by remember(link) { mutableStateOf(false) }
    var cardActionsUri by remember(link) { mutableStateOf<String?>(null) }
    var pendingActions by remember(link) { mutableStateOf(false) }
    var downloadRequested by remember(link) { mutableStateOf(false) }
    val label = remember(link, source) {
        when (val value = source) {
            is MarkdownVideoSource.Remote -> value.url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            is MarkdownVideoSource.Local -> value.file.relativePath.substringAfterLast('/')
            is MarkdownVideoSource.Conch -> value.path.substringAfterLast('/').substringAfterLast('\\')
            null -> attachment?.name ?: link
        }.ifBlank { link }
    }
    val localPosterPath by produceState<String?>(initialValue = null, source, context) {
        value = if (source is MarkdownVideoSource.Local) {
            withContext(Dispatchers.IO) {
                (resolveLocalFileTarget(context, source.file) as? LocalFileResolution.Ready)
                    ?.file?.absolutePath
            }
        } else null
    }
    if (managedDownload) {
        LaunchedEffect(media, link, readyFile) {
            media.videos.ensurePoster(link, readyFile)
        }
    }
    val localPoster = when {
        attachment != null -> rememberVideoPoster(readyFile?.absolutePath)
        source is MarkdownVideoSource.Local -> rememberVideoPoster(localPosterPath)
        else -> null
    }
    val managedPoster = if (managedDownload) media.videos.peekPoster(link) else null
    val localBitmap = managedPoster ?: localPoster
    val peerPoster by produceState<android.graphics.Bitmap?>(null, owner, link, localBitmap) {
        if (answers == null || owner == null) return@produceState
        withContext(Dispatchers.IO) {
            if (localBitmap != null) {
                val file = File(context.cacheDir, "markdown-video/answer-posters/" +
                    AnswerTransfers.slot(2, 0, owner + link) + ".jpg")
                file.parentFile?.mkdirs()
                runCatching {
                    if (!file.isFile || file.length() == 0L) {
                        file.outputStream().use { localBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
                    }
                    answers.publish(owner, link, 2, 0, file)
                }
            } else {
                answers.pull(owner, link, 2, 0, fallback = true)?.let { file ->
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.path, bounds)
                    if (bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) {
                        bounds.inJustDecodeBounds = false
                        while (maxOf(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize.coerceAtLeast(1) > 1024)
                            bounds.inSampleSize = bounds.inSampleSize.coerceAtLeast(1) * 2
                        value = android.graphics.BitmapFactory.decodeFile(file.path, bounds)
                    }
                }
            }
        }
    }
    LaunchedEffect(answers, owner, readyFile, localPosterPath, localBitmap) {
        val sourceFile = readyFile ?: localPosterPath?.let(::File)
        if (answers != null && owner != null && sourceFile != null && localBitmap != null) {
            withContext(Dispatchers.IO) { answers.publish(owner, link, 3, 0, sourceFile) }
        }
    }
    val poster = localBitmap ?: peerPoster
    // The URI the answer's media viewer pages to; a downloadable video joins once its copy is cached.
    val viewerUri by produceState<String?>(initialValue = null, source, managedDownload, readyFile, context) {
        value = withContext(Dispatchers.IO) {
            if (managedDownload || readyFile != null) readyFile?.let { cachedVideoUri(context, it) }
            else resolveVideoUri(context, source)
        }
    }
    val galleryEntry = rememberMarkdownMediaEntry(viewerUri)
    fun unavailable() {
        notify(resources.getString(R.string.markdown_link_file_unavailable))
    }
    fun openVideo(uri: String?) {
        when {
            uri == null -> unavailable()
            galleryEntry != null -> galleryEntry.open(uri)
            else -> playingUri = uri
        }
    }
    fun openActions(uri: String?) {
        if (uri == null) unavailable() else {
            haptics.longPress()
            cardActionsUri = uri
        }
    }
    LaunchedEffect(download, downloadRequested, pendingActions) {
        when (download) {
            is MarkdownVideoDownload.Ready -> {
                downloadRequested = false
                if (pendingActions) {
                    pendingActions = false
                    openActions(cachedVideoUri(context, download.file))
                }
            }
            is MarkdownVideoDownload.Failed -> {
                if (downloadRequested || pendingActions) {
                    downloadRequested = false
                    pendingActions = false
                    notify(download.message)
                }
            }
            else -> Unit
        }
    }
    fun remoteVideoTap(startSheet: Boolean) {
        val start = media ?: return unavailable()
        when {
            readyFile != null -> if (startSheet) openActions(cachedVideoUri(context, readyFile))
                else openVideo(cachedVideoUri(context, readyFile))
            download is MarkdownVideoDownload.Downloading -> {
                if (startSheet) pendingActions = true
            }
            else -> {
                downloadRequested = true
                if (startSheet) pendingActions = true
                start.videos.start(link)
            }
        }
    }
    val requiresDownload = managedDownload || source is MarkdownVideoSource.Conch || attachment != null
    fun activate(actions: Boolean) {
        if (attachment != null) {
            if (fetching) return
            fetching = true
            scope.launch {
                try {
                    val uri = cachedVideoUri(context, attachment.fetch())
                    if (actions) openActions(uri) else if (readyFile != null) openVideo(uri)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { unavailable() }
                finally { fetching = false }
            }
            return
        }
        fun local() {
            if (received != null) {
                val uri = received?.let { cachedVideoUri(context, it) }
                if (actions) openActions(uri) else playingUri = uri
            } else if (requiresDownload) remoteVideoTap(actions)
            else if (actions) openActions(resolveVideoUri(context, source))
            else openVideo(resolveVideoUri(context, source))
        }
        if (answers == null || owner == null || readyFile != null || fetching) {
            if (!fetching) local()
            return
        }
        fetching = true
        scope.launch {
            try {
                val copy = answers.pull(owner, link, 3, 0, fallback = localPosterPath == null && source !is MarkdownVideoSource.Remote)
                if (copy == null) local() else {
                    received = copy
                    val uri = cachedVideoUri(context, copy)
                    if (actions) openActions(uri) else playingUri = uri
                }
            } finally { fetching = false }
        }
    }
    val transfer = attachment?.progress
    val badgeState = when {
        transfer != null -> MediaOverlayBadgeState.Downloading(transfer.loaded, transfer.total)
        fetching -> MediaOverlayBadgeState.Downloading(0L, 0L)
        !requiresDownload || readyFile != null -> MediaOverlayBadgeState.Play
        download is MarkdownVideoDownload.Downloading ->
            MediaOverlayBadgeState.Downloading(download.loaded, download.total)
        else -> MediaOverlayBadgeState.Download
    }
    val posterFadeMillis = if (motionPolicy.reduceMotion) 0 else MEDIA_STATE_CROSSFADE_MILLIS
    val labelColor by animateColorAsState(
        if (poster != null) Color.White.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
        tween(posterFadeMillis), label = "videoCaption")
    Box(
        modifier = modifier
            .then(galleryEntry?.modifier ?: Modifier)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .combinedClickable(
                onClick = { activate(false) },
                onLongClick = { activate(true) },
                hapticFeedbackEnabled = false,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = poster != null,
            enter = fadeIn(tween(posterFadeMillis)),
            modifier = Modifier.matchParentSize(),
            label = "markdownVideoPoster",
        ) {
            val bitmap = poster
            if (bitmap != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.28f)),
                    )
                }
            }
        }
        MarkdownMediaOverlayBadge(
            visible = true,
            state = badgeState,
        )
        Text(
            text = if (transfer != null) downloadLabel(transfer) else label,
            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val cardActions = cardActionsUri
    if (cardActions != null) {
        VideoActionsSheet(
            url = cardActions,
            onMessage = notify,
            onDismiss = { cardActionsUri = null },
        )
    }
    val uri = playingUri
    if (uri != null) {
        Dialog(
            onDismissRequest = { playingUri = null; actionsVisible = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            DialogSnackbarHost {
                val dialogNotify = LocalSnackbarMessage.current
                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    VideoPlayer(
                        uri = uri,
                        onClose = { playingUri = null; actionsVisible = false },
                        onLongPress = {
                            haptics.longPress()
                            actionsVisible = true
                        },
                    )
                    if (actionsVisible) {
                        VideoActionsSheet(
                            url = uri,
                            onMessage = dialogNotify,
                            onDismiss = { actionsVisible = false },
                        )
                    }
                }
            }
        }
    }
}

/** A cached remote copy is served through the same provider as a local file. */
internal fun cachedVideoUri(context: Context, file: File): String? = runCatching {
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()?.toString()

private fun resolveVideoUri(context: Context, source: MarkdownVideoSource?): String? = when (source) {
    null -> null
    is MarkdownVideoSource.Remote -> source.url
    is MarkdownVideoSource.Conch -> null
    is MarkdownVideoSource.Local -> when (val resolved = resolveLocalFileTarget(context, source.file)) {
        is LocalFileResolution.Ready -> cachedVideoUri(context, resolved.file)
        else -> null
    }
}
