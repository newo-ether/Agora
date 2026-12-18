package com.newoether.agora.ui.chat.bottombar

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.newoether.agora.util.horizontalEdgeFade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.newoether.agora.R
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.model.previewImagePath
import com.newoether.agora.ui.chat.FileThumbnail
import com.newoether.agora.ui.chat.MEDIA_LOADING_INDICATOR_STROKE_WIDTH
import com.newoether.agora.ui.chat.MediaLoadPresentation
import com.newoether.agora.ui.chat.VideoPosterThumbnail
import com.newoether.agora.ui.chat.rememberMediaLoadingVisible
import com.newoether.agora.ui.chat.toMediaLoadPresentation
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.settings.embedLabel
import com.newoether.agora.viewmodel.canReconfigure

private const val ATTACHMENT_STATUS_CROSSFADE_MS = 200
private val previewEdge = 64.dp

// The composer may retain this painter during send. Decode only the preview, even if the
// canonical attachment was prepared at a high resolution for the model or full-screen viewer.
internal fun previewRequest(context: android.content.Context, source: String, pixels: Int): ImageRequest =
    ImageRequest.Builder(context).data(source).size(pixels, pixels).build()

internal enum class AttachmentPreviewPresentation {
    INITIAL,
    UNAVAILABLE,
    IMPORT_LOADING,
    IMPORT_FAILED,
    READY_FILE,
    READY_PDF,
    READY_VIDEO_PLACEHOLDER,
    MEDIA_LOADING,
    MEDIA_SUCCESS,
    MEDIA_ERROR,
}

internal fun attachmentPreviewPresentation(
    unavailable: Boolean,
    importState: AttachmentImportState,
    type: String,
    hasVideoFrame: Boolean,
    mediaLoadState: MediaLoadPresentation,
): AttachmentPreviewPresentation = when {
    unavailable -> AttachmentPreviewPresentation.UNAVAILABLE
    importState == AttachmentImportState.PROCESSING ->
        AttachmentPreviewPresentation.IMPORT_LOADING
    importState == AttachmentImportState.FAILED ->
        AttachmentPreviewPresentation.IMPORT_FAILED
    type == "file" -> AttachmentPreviewPresentation.READY_FILE
    type == "pdf" -> AttachmentPreviewPresentation.READY_PDF
    type == "video" && !hasVideoFrame ->
        AttachmentPreviewPresentation.READY_VIDEO_PLACEHOLDER
    mediaLoadState == MediaLoadPresentation.LOADED ->
        AttachmentPreviewPresentation.MEDIA_SUCCESS
    mediaLoadState == MediaLoadPresentation.FAILED ->
        AttachmentPreviewPresentation.MEDIA_ERROR
    else -> AttachmentPreviewPresentation.MEDIA_LOADING
}

/** Projects the exact conversation-owned attachment snapshot and emits identity commands. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AttachmentPreviewRow(
    attachments: List<SelectedAttachment>,
    editable: Boolean,
    onRemove: (String) -> Unit,
    onRetry: (String) -> Unit,
    onAllMediaClick: ((urls: List<String>, index: Int) -> Unit)?,
    onFileContentClick: ((fileName: String, content: String) -> Unit)?,
    onPdfPagesClick: ((pages: List<String>, startIndex: Int) -> Unit)?,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    /** Extra card placed before the attachments in the same row (Voice Chat live camera/screen). */
    leading: (@Composable () -> Unit)? = null,
    /** Scrolls edge to edge and fades whichever side still has hidden items, like the drawer list. */
    edgeFade: Boolean = false,
    delivery: DeliveryOwner? = null,
) {
    val haptics = LocalAgoraHaptics.current
    val policy = delivery?.policy
    var editing by remember(delivery?.ownerId) { mutableStateOf<String?>(null) }
    if (delivery != null && policy != null) {
        val conflict = attachments.firstOrNull(policy::conflict)
        if (conflict != null) DeliveryWarning(conflict.storage.isLocalSandbox)
        val active = attachments.firstOrNull { it.localId == editing }
        if (active != null && editable) {
            DeliverySheet(delivery, active, policy, onRemove) { editing = null }
        }
    }
    val mediaAttachments = remember(attachments) {
        attachments.filter {
            !it.unavailable && it.importState == AttachmentImportState.READY &&
                (it.type == "image" || it.type == "video")
        }
    }
    // Every media attachment contributes exactly one playable destination. A sliced frame list is
    // not a video and cannot be played, and a Local Sandbox video keeps its staged host copy, so
    // the tap below always opens the file the viewer can actually read.
    val allMediaUrls = remember(mediaAttachments) {
        mediaAttachments.map { attachment ->
            if (attachment.type == "image") attachment.previewImagePath ?: attachment.uri
            else attachment.localPath ?: attachment.uri
        }
    }
    val mediaIndexById = remember(mediaAttachments) {
        mediaAttachments.withIndex().associate { (index, attachment) ->
            attachment.localId to index
        }
    }
    val rowState = rememberLazyListState()
    val context = LocalContext.current
    val previewPixels = with(LocalDensity.current) { previewEdge.roundToPx().coerceAtLeast(1) }
    val startFade by animateFloatAsState(
        if (edgeFade && rowState.canScrollBackward) 1f else 0f,
        tween(200),
        label = "attachmentRowStartFade",
    )
    val endFade by animateFloatAsState(
        if (edgeFade && rowState.canScrollForward) 1f else 0f,
        tween(200),
        label = "attachmentRowEndFade",
    )
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LazyRow(
        state = rowState,
        modifier = if (edgeFade) {
            Modifier
                .fillMaxWidth()
                .horizontalEdgeFade(
                    edgeFadeDp = 40f,
                    leftWeight = if (rtl) endFade else startFade,
                    rightWeight = if (rtl) startFade else endFade,
                )
        } else {
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp, start = 8.dp, end = 8.dp)
        },
        // Vertical padding in edge-fade mode leaves room for the floating cards' shadows.
        contentPadding = if (edgeFade) PaddingValues(8.dp) else PaddingValues(0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, horizontalAlignment),
        verticalAlignment = verticalAlignment,
    ) {
        if (leading != null) item(key = "leading") { leading() }
        items(attachments, key = SelectedAttachment::localId) { attachment ->
            val uriString = attachment.uri
            val isVideo = attachment.type == "video"
            val isPdf = attachment.type == "pdf"
            val isFile = attachment.type == "file"
            val isReady = attachment.importState == AttachmentImportState.READY
            val pdfPages = if (isPdf) attachment.preRenderedPaths.orEmpty().mapIndexed { index, path ->
                path.takeUnless { attachment.imageArtifacts.getOrNull(index)?.unavailable == true } ?: ""
            } else emptyList()
            val firstPdfPage = pdfPages.indexOfFirst(String::isNotBlank)
            val unavailable = if (isPdf && attachment.imageArtifacts.isNotEmpty()) firstPdfPage < 0
                else attachment.unavailable
            val mediaIndex = mediaIndexById[attachment.localId]
            val mediaModel = when {
                unavailable || !isReady -> null
                isVideo -> attachment.processedFrames?.firstOrNull()
                isFile || isPdf -> null
                else -> attachment.previewImagePath ?: uriString
            }
            val request = remember(context, mediaModel, previewPixels) {
                mediaModel?.let { previewRequest(context, it, previewPixels) }
            }
            val mediaPainter = rememberAsyncImagePainter(model = request)
            val mediaLoadState = mediaPainter.state.toMediaLoadPresentation()
            val targetPresentation = attachmentPreviewPresentation(
                unavailable = unavailable,
                importState = attachment.importState,
                type = attachment.type,
                hasVideoFrame = attachment.processedFrames?.isNotEmpty() == true,
                mediaLoadState = mediaLoadState,
            )
            val isLoading = targetPresentation == AttachmentPreviewPresentation.IMPORT_LOADING ||
                targetPresentation == AttachmentPreviewPresentation.MEDIA_LOADING
            val delayedLoadingVisible = rememberMediaLoadingVisible(
                loadingKey = attachment.localId,
                isLoading = isLoading && attachment.type == "image",
            )
            val loadingVisible = isLoading && (attachment.type != "image" || delayedLoadingVisible)
            var presentedState by remember(attachment.localId) {
                mutableStateOf(AttachmentPreviewPresentation.INITIAL to false)
            }
            LaunchedEffect(attachment.localId, targetPresentation, loadingVisible) {
                presentedState = targetPresentation to loadingVisible
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(previewEdge)
                    .padding(top = 5.dp),
            ) {
                Box {
                    val canEdit = editable && policy != null && attachment.canReconfigure() &&
                        (policy.links || attachment.storage.isLocalSandbox || isPdf || isVideo)
                    val edit: (() -> Unit)? = if (canEdit) {
                        { haptics.longPress(); editing = attachment.localId }
                    } else null
                    val text = attachment.preparedText
                    val tap: (() -> Unit)? = when {
                        unavailable -> null
                        targetPresentation == AttachmentPreviewPresentation.IMPORT_FAILED ||
                            targetPresentation == AttachmentPreviewPresentation.MEDIA_ERROR ->
                            if (editable) ({ haptics.selection(); onRetry(attachment.localId) }) else null
                        !isReady -> null
                        isFile && text != null && attachment.storage.canPreview && onFileContentClick != null ->
                            ({ onFileContentClick(attachment.fileName ?: uriString, text) })
                        isPdf && firstPdfPage >= 0 && attachment.storage.canPreview && onPdfPagesClick != null ->
                            ({ onPdfPagesClick(pdfPages, firstPdfPage) })
                        mediaIndex != null && onAllMediaClick != null -> ({ onAllMediaClick(allMediaUrls, mediaIndex) })
                        else -> null
                    }
                    val sendAs = stringResource(R.string.delivery_title)
                    val mode = stringResource(if (attachment.storage.isLocalSandbox) R.string.delivery_link
                        else embedLabel(attachment.type))
                    val clickableModifier = when {
                        edit != null -> Modifier.combinedClickable(
                            onClick = tap ?: edit, onClickLabel = if (tap == null) sendAs else null,
                            onLongClick = edit, onLongClickLabel = sendAs,
                            hapticFeedbackEnabled = false,
                        )
                        tap != null -> Modifier.clickable(onClick = tap)
                        else -> Modifier
                    }
                    Crossfade(
                        targetState = presentedState,
                        animationSpec = tween(ATTACHMENT_STATUS_CROSSFADE_MS),
                        label = "attachmentPresentation",
                        modifier = Modifier
                            .size(previewEdge)
                            .clip(RoundedCornerShape(8.dp))
                            .then(clickableModifier)
                            .semantics { if (policy != null) stateDescription = mode },
                    ) { (presentation, showLoading) ->
                        AttachmentPresentationContent(
                            presentation = presentation,
                            showLoading = showLoading,
                            attachment = attachment,
                            mediaPainter = mediaPainter,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 5.dp, y = (-5).dp)
                            .size(18.dp)
                            .background(Color.Black.copy(alpha = 0.8f), CircleShape)
                            .clip(CircleShape)
                            .clickable(enabled = editable) {
                                haptics.selection()
                                onRemove(attachment.localId)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.remove),
                            tint = Color.White,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
                Crossfade(
                    targetState = presentedState.first,
                    animationSpec = tween(ATTACHMENT_STATUS_CROSSFADE_MS),
                    label = "attachmentCaption",
                ) { presentation ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (
                            presentation == AttachmentPreviewPresentation.UNAVAILABLE ||
                            isFile ||
                            isPdf
                        ) {
                            attachment.fileName?.let { fileName ->
                                Text(
                                    text = fileName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        if (presentation == AttachmentPreviewPresentation.UNAVAILABLE) {
                            Text(
                                text = stringResource(R.string.attachment_unavailable),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentPresentationContent(
    presentation: AttachmentPreviewPresentation,
    showLoading: Boolean,
    attachment: SelectedAttachment,
    mediaPainter: AsyncImagePainter,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when (presentation) {
            AttachmentPreviewPresentation.INITIAL -> Unit
            AttachmentPreviewPresentation.UNAVAILABLE,
            AttachmentPreviewPresentation.READY_FILE,
            AttachmentPreviewPresentation.READY_PDF -> FileThumbnail(
                fileName = attachment.fileName ?: attachment.uri,
                isPdf = attachment.type == "pdf",
                modifier = Modifier.fillMaxSize(),
                fallbackLabel = attachment.type.uppercase().take(4).ifEmpty { "FILE" },
            )
            AttachmentPreviewPresentation.READY_VIDEO_PLACEHOLDER -> VideoPosterThumbnail(
                source = attachment.localPath ?: attachment.uri,
                contentDescription = stringResource(R.string.video),
                modifier = Modifier.fillMaxSize(),
                shape = shape,
            )
            AttachmentPreviewPresentation.IMPORT_LOADING -> {
                AttachmentTypePlaceholder(attachment)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .background(Color.Black.copy(alpha = 0.4f)),
                )
                if (showLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = MEDIA_LOADING_INDICATOR_STROKE_WIDTH,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            AttachmentPreviewPresentation.IMPORT_FAILED,
            AttachmentPreviewPresentation.MEDIA_ERROR -> {
                AttachmentTypePlaceholder(attachment)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .background(Color.Black.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (attachment.type == "image") Icons.Rounded.BrokenImage
                        else Icons.Rounded.ErrorOutline,
                        contentDescription = stringResource(R.string.retry),
                        tint = Color(0xFFB0B0B0),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            AttachmentPreviewPresentation.MEDIA_LOADING -> {
                // AsyncImagePainter must stay attached to an Image while its request is running.
                // Rendering only the spinner can leave size-sensitive requests permanently Loading.
                Image(
                    painter = mediaPainter,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                if (showLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = MEDIA_LOADING_INDICATOR_STROKE_WIDTH,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            AttachmentPreviewPresentation.MEDIA_SUCCESS -> {
                Image(
                    painter = mediaPainter,
                    contentDescription = if (attachment.type == "video") {
                        stringResource(R.string.video_thumbnail)
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                if (attachment.type == "video") {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.play),
                        tint = Color.White,
                        modifier = Modifier
                            .size(24.dp)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                            .padding(4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentTypePlaceholder(attachment: SelectedAttachment) {
    if (attachment.type == "video") {
        Icon(
            Icons.Rounded.Videocam,
            stringResource(R.string.video),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
    } else {
        FileThumbnail(
            fileName = attachment.fileName ?: attachment.uri,
            isPdf = attachment.type == "pdf",
            modifier = Modifier.fillMaxSize(),
            fallbackLabel = attachment.type.uppercase().take(4).ifEmpty { "FILE" },
        )
    }
}
