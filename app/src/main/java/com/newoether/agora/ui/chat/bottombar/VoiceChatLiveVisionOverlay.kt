package com.newoether.agora.ui.chat.bottombar

import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.newoether.agora.R
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.viewmodel.ConversationComposerController
import com.newoether.agora.viewmodel.ConversationComposerSnapshot
import com.newoether.agora.viewmodel.ConversationComposerSubmissionController
import com.newoether.agora.viewmodel.LocalVoiceChat
import com.newoether.agora.viewmodel.VoiceChatController
import com.newoether.agora.viewmodel.VoiceChatUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Self-contained composer surface + Voice Chat morphing host + persistent attachment dialog host.
 * Keeps Voice Chat state collection, launchers, live-vision backdrop, and attachment dialogs
 * outside [ChatComposerSurface]'s crossfaded content so camera/PDF/video dialogs survive the
 * composer-to-capsule morph seamlessly.
 */
@Composable
internal fun ChatComposerWithVoiceChatHost(
    modifier: Modifier = Modifier,
    contentMaxWidth: Dp = 840.dp,
    isExpanded: Boolean,
    onCollapseExpanded: () -> Unit,
    outerSpacerHeightPx: Float,
    onBarHeightChanged: (Float) -> Unit,
    composer: ChatComposerState,
    composerOwnerId: String,
    composerController: ConversationComposerController,
    submissionController: ConversationComposerSubmissionController,
    composerSnapshot: ConversationComposerSnapshot,
    pdfViewerSelection: Set<Int>,
    onTogglePdfSelection: ((Int) -> Unit)?,
    onPdfPreviewSelect: (List<String>, Int) -> Unit,
    onInitPdfSelection: ((Set<Int>) -> Unit)?,
    fullScreenViewerUrls: List<String>?,
    onAllMediaClick: (List<String>, Int) -> Unit,
    onFileContentClick: (String, String) -> Unit,
    onPdfPagesClick: (List<String>, Int) -> Unit,
    extraBackdrop: @Composable () -> Unit = {},
    voicePhaseLabelEnabled: Boolean = false,
    composerContent: @Composable (ComposerAttachmentIngress, ComposerVoiceChatEntry) -> Unit,
) {
    val voiceChat = LocalVoiceChat.current
    val voiceChatAvailable by remember(voiceChat) {
        voiceChat?.isAvailable ?: MutableStateFlow(false)
    }.collectAsState()
    val voiceChatState by remember(voiceChat) {
        voiceChat?.uiState ?: MutableStateFlow(VoiceChatUiState())
    }.collectAsState()
    val attachmentIngress = rememberComposerAttachmentIngress(
        composer = composer,
        composerController = composerController,
        submissionController = submissionController,
    )
    val voiceChatLaunchers = rememberVoiceChatLaunchers(
        voiceChat = voiceChat,
        ownerId = composerOwnerId,
    )
    LaunchedEffect(voiceChatState.isSessionOpen) {
        if (voiceChatState.isSessionOpen && isExpanded) onCollapseExpanded()
    }

    ChatComposerSurface(
        modifier = modifier,
        contentMaxWidth = contentMaxWidth,
        isExpanded = isExpanded,
        outerSpacerHeightPx = outerSpacerHeightPx,
        onBarHeightChanged = onBarHeightChanged,
        voiceChatActive = voiceChatState.isActive,
        voiceChatLeading = {
            val submissionFrozen = submissionController.snapshot(composerOwnerId).isFrozen
            VoiceChatLeadingControls(
                enabled = !submissionFrozen,
                onCamera = { attachmentIngress.onCamera(composerOwnerId) },
                onPhotos = { attachmentIngress.onPhotos(composerOwnerId) },
                onVideos = { attachmentIngress.onVideos(composerOwnerId) },
                onFiles = { attachmentIngress.onFiles(composerOwnerId) },
                liveVisionMode = voiceChatState.liveVisionMode,
                onStartLiveCamera = voiceChatLaunchers.startLiveCamera,
                onStartScreenShare = voiceChatLaunchers.startScreenShare,
                onStopLiveVision = { voiceChat?.stopLiveVision() },
            )
        },
        voiceChatTrailing = {
            VoiceChatTrailingControls(
                isMuted = voiceChatState.isMuted,
                onToggleMute = { voiceChat?.toggleMute() },
                onHangup = { voiceChat?.stop() },
            )
        },
        voiceChatCapsule = { VoiceSpectrumCapsule(state = voiceChatState) },
        voiceChatDebugLabel = if (voicePhaseLabelEnabled && voiceChatState.isSessionOpen) {
            buildString {
                append(voiceChatState.phase.name)
                voiceChatState.turnDetail?.let { append(" / ${it.name.lowercase()}") }
                if (voiceChatState.isMuted) append(" / muted")
            }
        } else null,
        backdrop = {
            VoiceChatComposerBackdrop(
                voiceChat = voiceChat,
                state = voiceChatState,
                composerOwnerId = composerOwnerId,
                composerController = composerController,
                attachments = composerSnapshot.attachments,
                editable = !submissionController.snapshot(composerOwnerId).isFrozen,
                onAllMediaClick = onAllMediaClick,
                onFileContentClick = onFileContentClick,
                onPdfPagesClick = onPdfPagesClick,
            )
            extraBackdrop()
        },
    ) {
        composerContent(
            attachmentIngress,
            ComposerVoiceChatEntry(
                isAvailable = voiceChatAvailable,
                isConnecting = voiceChatState.isConnecting,
                isExpanded = isExpanded,
                onStart = voiceChatLaunchers.startVoiceChat,
            ),
        )
    }

    ChatAttachmentOverlayHost(
        internalCameraPath = attachmentIngress.internalCameraPath,
        internalCameraOwnerId = attachmentIngress.internalCameraOwnerId,
        onInternalCameraCleared = attachmentIngress.clearInternalCamera,
        composerOwnerId = composerOwnerId,
        composerController = composerController,
        submissionController = submissionController,
        composerSnapshot = composerSnapshot,
        composer = composer,
        pdfViewerSelection = pdfViewerSelection,
        onTogglePdfSelection = onTogglePdfSelection,
        onPdfPreviewSelect = onPdfPreviewSelect,
        onInitPdfSelection = onInitPdfSelection,
        fullScreenViewerUrls = fullScreenViewerUrls,
    )
}

/**
 * Floating backdrop displayed above the Voice Chat capsule: one row with no backing surface that
 * holds the optional live camera/screen preview card followed by any queued composer attachments
 * added via the `+` button. The row is centered, scrolls when it overflows, and fades the edge
 * that still has hidden cards.
 */
@Composable
internal fun VoiceChatComposerBackdrop(
    voiceChat: VoiceChatController?,
    state: VoiceChatUiState,
    composerOwnerId: String,
    composerController: ConversationComposerController,
    attachments: List<SelectedAttachment>,
    editable: Boolean,
    onAllMediaClick: (List<String>, Int) -> Unit,
    onFileContentClick: (String, String) -> Unit,
    onPdfPagesClick: (List<String>, Int) -> Unit,
) {
    if (!state.isActive) return
    val scope = rememberCoroutineScope()
    val hasVision = state.liveVisionMode != LiveVisionMode.OFF
    if (!hasVision && attachments.isEmpty()) return
    AttachmentPreviewRow(
            delivery = rememberDeliveryOwner(composerOwnerId, composerController),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.Bottom,
            edgeFade = true,
            leading = if (hasVision) {
                {
                    VoiceChatLiveVisionOverlay(
                        state = state,
                        onToggleCameraFacing = { voiceChat?.toggleCameraFacing() },
                        onStopVision = { voiceChat?.stopLiveVision() },
                        onCameraFrame = { image ->
                            if (voiceChat != null) voiceChat.onCameraAnalysisFrame(state.cameraId, image) else image.close()
                        },
                    )
                }
            } else {
                null
            },
            attachments = attachments,
            editable = editable,
            onRemove = { id ->
                scope.launch {
                    composerController.load(composerOwnerId)
                    try {
                        composerController.remove(composerOwnerId, id)
                    } finally {
                        withContext(NonCancellable) { composerController.release(composerOwnerId) }
                    }
                }
            },
            onRetry = { id ->
                scope.launch {
                    composerController.load(composerOwnerId)
                    try {
                        composerController.retry(composerOwnerId, id)
                    } finally {
                        withContext(NonCancellable) { composerController.release(composerOwnerId) }
                    }
                }
            },
            onAllMediaClick = onAllMediaClick,
            onFileContentClick = onFileContentClick,
            onPdfPagesClick = onPdfPagesClick,
    )
}

/**
 * Compact floating live-preview card displayed above the Voice Chat capsule whenever live camera
 * or screen sharing is enabled. Camera mode binds CameraX Preview + ImageAnalysis so the freshest
 * frame is always ready for instant attachment when the user finishes speaking.
 */
@Composable
internal fun VoiceChatLiveVisionOverlay(
    state: VoiceChatUiState,
    onToggleCameraFacing: () -> Unit,
    onStopVision: () -> Unit,
    onCameraFrame: (ImageProxy) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state.liveVisionMode) {
        LiveVisionMode.OFF -> Unit
        LiveVisionMode.CAMERA -> {
            LiveCameraPreviewCard(
                cameraId = state.cameraId,
                facingFront = state.cameraFacingFront,
                onToggleFacing = onToggleCameraFacing,
                onClose = onStopVision,
                onFrame = onCameraFrame,
                modifier = modifier,
            )
        }
        LiveVisionMode.SCREEN -> {
            LiveScreenPreviewCard(
                preview = state.screenPreview,
                onClose = onStopVision,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun LiveCameraPreviewCard(
    cameraId: String?,
    facingFront: Boolean,
    onToggleFacing: () -> Unit,
    onClose: () -> Unit,
    onFrame: (ImageProxy) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val analysisExecutor = remember {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "agora-voice-camera").apply { isDaemon = true }
        }
    }
    var cameraProvider by remember(context) { mutableStateOf<ProcessCameraProvider?>(null) }

    LaunchedEffect(context, cameraId) {
        if (cameraProvider == null) {
            cameraProvider = runCatching {
                withContext(Dispatchers.IO) {
                    ProcessCameraProvider.getInstance(context).get(10L, TimeUnit.SECONDS)
                }
            }.getOrNull()
        }
    }

    DisposableEffect(analysisExecutor) {
        onDispose { analysisExecutor.shutdown() }
    }
    val provider = cameraProvider
    if (provider != null) DisposableEffect(provider, cameraId, facingFront, lifecycleOwner, previewView) {
        val selector = if (facingFront) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also {
                it.setAnalyzer(analysisExecutor) { image ->
                    // Keep this analyzer bound to its original camera through a lens switch.
                    onFrame(image)
                }
            }
        runCatching { provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis) }
        onDispose {
            analysis.clearAnalyzer()
            runCatching { provider.unbind(preview, analysis) }
        }
    }

    val shape = RoundedCornerShape(20.dp)
    Box(modifier = modifier) {
    Surface(
        modifier = Modifier
            .width(120.dp)
            .height(160.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape),
        shape = shape,
        shadowElevation = 8.dp,
        color = Color.Black,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize().clip(shape),
            )
            IconButton(
                onClick = onToggleFacing,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(28.dp)
                    .background(Color.Black.copy(alpha = 0.52f), CircleShape),
            ) {
                Icon(
                    Icons.Rounded.Cameraswitch,
                    contentDescription = stringResource(R.string.voice_chat_switch_camera),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
    CardCornerCloseBadge(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd))
    }
}

/**
 * Close badge sitting on the card's top-end rounded corner, the same 18 dp black badge the
 * attachment thumbnails use. It lives outside the card Surface so the card's clip does not cut it.
 * The 3 dp offset puts its center on the 18 to 20 dp corner arc rather than the bounding-box corner.
 */
@Composable
private fun CardCornerCloseBadge(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .offset(x = 3.dp, y = (-3).dp)
            .size(18.dp)
            .background(Color.Black.copy(alpha = 0.8f), CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Close,
            contentDescription = stringResource(R.string.voice_chat_stop_vision),
            tint = Color.White,
            modifier = Modifier.size(10.dp),
        )
    }
}

@Composable
private fun LiveScreenPreviewCard(
    preview: Bitmap?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(modifier = modifier) {
    Surface(
        modifier = Modifier
            .width(152.dp)
            .height(104.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape),
        shape = shape,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (preview != null && !preview.isRecycled) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = stringResource(R.string.voice_chat_share_screen),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(shape),
                )
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.ScreenShare,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(R.string.voice_chat_sharing_screen),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    CardCornerCloseBadge(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd))
    }
}
