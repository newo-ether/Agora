package com.newoether.agora.ui.chat.bottombar

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.newoether.agora.R
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.speech.VoiceSpectrumAnalyzer
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu
import com.newoether.agora.ui.theme.chatCompactWidth
import com.newoether.agora.viewmodel.ConversationComposerController
import com.newoether.agora.viewmodel.ConversationComposerSubmissionController
import com.newoether.agora.viewmodel.VoiceChatController
import com.newoether.agora.viewmodel.VoiceChatPhase
import com.newoether.agora.viewmodel.VoiceChatUiState
import com.newoether.agora.viewmodel.VoiceTurnDetail
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

internal val VOICE_CHAT_CAPSULE_WIDTH = 116.dp
internal val VOICE_CHAT_CAPSULE_WIDTH_COMPACT = 108.dp
internal val VOICE_CHAT_CAPSULE_HEIGHT = 52.dp
internal val VOICE_CHAT_CAPSULE_HEIGHT_COMPACT = 48.dp
internal val VOICE_CHAT_BUTTON_SIZE = 48.dp
internal val VOICE_CHAT_BUTTON_SIZE_COMPACT = 44.dp
internal val VOICE_CHAT_BUTTON_GAP = 8.dp
internal val VOICE_CHAT_CAPSULE_GAP = 10.dp

internal val voiceChatCapsuleWidth: Dp
    @Composable get() = if (chatCompactWidth) VOICE_CHAT_CAPSULE_WIDTH_COMPACT else VOICE_CHAT_CAPSULE_WIDTH

internal val voiceChatCapsuleHeight: Dp
    @Composable get() = if (chatCompactWidth) VOICE_CHAT_CAPSULE_HEIGHT_COMPACT else VOICE_CHAT_CAPSULE_HEIGHT

internal val voiceChatButtonSize: Dp
    @Composable get() = if (chatCompactWidth) VOICE_CHAT_BUTTON_SIZE_COMPACT else VOICE_CHAT_BUTTON_SIZE

/**
 * Shared attachment picker triggers and camera capture state so both the standard composer `+`
 * button and the Voice Chat left-most `+` button invoke the exact same import pipeline without
 * disposing launchers when the bottom bar morphs into the voice capsule.
 */
internal class ComposerAttachmentIngress(
    val importUris: (ownerId: String, uris: List<Uri>, forcedType: String?, emitSuccessHaptic: Boolean) -> Unit,
    val onCamera: (ownerId: String) -> Unit,
    val onPhotos: (ownerId: String) -> Unit,
    val onVideos: (ownerId: String) -> Unit,
    val onFiles: (ownerId: String) -> Unit,
    val internalCameraPath: String?,
    val internalCameraOwnerId: String?,
    val clearInternalCamera: () -> Unit,
)

@Composable
internal fun rememberComposerAttachmentIngress(
    composer: ChatComposerState,
    composerController: ConversationComposerController,
    submissionController: ConversationComposerSubmissionController,
): ComposerAttachmentIngress {
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val scope = rememberCoroutineScope()

    suspend fun withOwner(ownerId: String, action: suspend () -> Unit): Boolean {
        if (submissionController.snapshot(ownerId).isFrozen) return false
        composerController.load(ownerId)
        return try {
            if (submissionController.snapshot(ownerId).isFrozen) false else {
                action()
                true
            }
        } finally {
            withContext(NonCancellable) { composerController.release(ownerId) }
        }
    }

    fun importUris(ownerId: String, uris: List<Uri>, forcedType: String? = null, emitSuccessHaptic: Boolean = true) {
        if (uris.isEmpty() || submissionController.snapshot(ownerId).isFrozen) return
        scope.launch {
            val (attachments, rejected) = inspectAttachmentIngress(
                context,
                uris,
                forcedType,
                composer.acceptsLocalSandboxAttachments(),
            )
            if (submissionController.snapshot(ownerId).isFrozen) return@launch
            composer.reportUnsupportedFiles(rejected)
            if (attachments.isEmpty()) return@launch
            var imported = false
            if (withOwner(ownerId) {
                for (attachment in attachments) {
                    if (submissionController.snapshot(ownerId).isFrozen) break
                    imported = composerController.importAttachment(ownerId, attachment) || imported
                }
            } && imported && emitSuccessHaptic) haptics.selection()
        }
    }

    var pendingPhotoOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVideoPickerOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFileOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> pendingPhotoOwnerId?.let { importUris(it, uris, "image") }; pendingPhotoOwnerId = null }
    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> pendingVideoPickerOwnerId?.let { importUris(it, uris, "video") }; pendingVideoPickerOwnerId = null }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris -> pendingFileOwnerId?.let { importUris(it, uris) }; pendingFileOwnerId = null }

    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraPermissionPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraPermissionOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var internalCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var internalCameraOwnerId by rememberSaveable { mutableStateOf<String?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { captured ->
        val path = pendingCameraPath
        val ownerId = pendingCameraOwnerId
        pendingCameraPath = null
        pendingCameraOwnerId = null
        if (path != null && ownerId != null) {
            composer.completeCameraCapture(
                ownerId, composerController, submissionController, path, captured,
            )
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val path = pendingCameraPermissionPath
        val ownerId = pendingCameraPermissionOwnerId
        pendingCameraPermissionPath = null
        pendingCameraPermissionOwnerId = null
        if (granted && path != null && ownerId != null && !submissionController.snapshot(ownerId).isFrozen) {
            internalCameraPath = path
            internalCameraOwnerId = ownerId
        } else if (path != null && ownerId != null) {
            composer.completeCameraCapture(
                ownerId, composerController, submissionController, path, captured = false,
            )
            if (!granted) composer.reportCameraPreparationFailure()
        }
    }

    fun launchInternalCamera(ownerId: String, privatePath: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            internalCameraPath = privatePath
            internalCameraOwnerId = ownerId
        } else {
            pendingCameraPermissionPath = privatePath
            pendingCameraPermissionOwnerId = ownerId
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    return remember(
        composer, composerController, submissionController,
        internalCameraPath, internalCameraOwnerId,
    ) {
        ComposerAttachmentIngress(
            importUris = ::importUris,
            onCamera = { ownerId ->
                scope.launch {
                    val target = composer.createCameraCaptureTarget()
                    if (target == null) {
                        composer.reportCameraPreparationFailure()
                        return@launch
                    }
                    if (canLaunchSystemImageCapture(context)) {
                        pendingCameraPath = target.privatePath
                        pendingCameraOwnerId = ownerId
                        runCatching { cameraLauncher.launch(target.uri) }
                            .onFailure {
                                pendingCameraPath = null
                                pendingCameraOwnerId = null
                                launchInternalCamera(ownerId, target.privatePath)
                            }
                    } else {
                        launchInternalCamera(ownerId, target.privatePath)
                    }
                }
            },
            onPhotos = { ownerId ->
                pendingPhotoOwnerId = ownerId
                photoLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onVideos = { ownerId ->
                pendingVideoPickerOwnerId = ownerId
                videoLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                )
            },
            onFiles = { ownerId ->
                pendingFileOwnerId = ownerId
                fileLauncher.launch("*/*")
            },
            internalCameraPath = internalCameraPath,
            internalCameraOwnerId = internalCameraOwnerId,
            clearInternalCamera = {
                internalCameraPath = null
                internalCameraOwnerId = null
            },
        )
    }
}

/** Handles microphone, live-camera, and MediaProjection screen-share permission flows for Voice Chat. */
internal class VoiceChatActionLaunchers(
    val startVoiceChat: () -> Unit,
    val startLiveCamera: () -> Unit,
    val startScreenShare: () -> Unit,
)

@Composable
internal fun rememberVoiceChatLaunchers(
    voiceChat: VoiceChatController?,
    ownerId: String,
): VoiceChatActionLaunchers {
    val context = LocalContext.current
    val latestOwnerId by rememberUpdatedState(ownerId)
    val latestVoiceChat by rememberUpdatedState(voiceChat)
    var audioRequestOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraRequestCall by rememberSaveable { mutableStateOf<String?>(null) }
    var screenRequestCall by rememberSaveable { mutableStateOf<String?>(null) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val requestedBy = audioRequestOwner
        audioRequestOwner = null
        val controller = latestVoiceChat ?: return@rememberLauncherForActivityResult
        if (requestedBy != latestOwnerId || controller.uiState.value.isSessionOpen) {
            return@rememberLauncherForActivityResult
        }
        if (granted) {
            controller.start(latestOwnerId)
        } else {
            controller.reportPermissionDenied()
        }
    }

    val liveCameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val requestedBy = cameraRequestCall
        cameraRequestCall = null
        val controller = latestVoiceChat ?: return@rememberLauncherForActivityResult
        if (!controller.uiState.value.ownsVisionPermission(requestedBy)) return@rememberLauncherForActivityResult
        if (granted) {
            controller.enableLiveCamera(front = false)
        } else {
            controller.reportCameraPermissionDenied()
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val requestedBy = screenRequestCall
        screenRequestCall = null
        val controller = latestVoiceChat ?: return@rememberLauncherForActivityResult
        if (!controller.uiState.value.ownsVisionPermission(requestedBy)) return@rememberLauncherForActivityResult
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            controller.startScreenShare(result.resultCode, data)
        }
    }

    return remember(context, audioPermissionLauncher, liveCameraPermissionLauncher, screenCaptureLauncher) {
        VoiceChatActionLaunchers(
            startVoiceChat = {
                val controller = latestVoiceChat ?: return@VoiceChatActionLaunchers
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    controller.start(latestOwnerId)
                } else if (audioRequestOwner == null) {
                    audioRequestOwner = latestOwnerId
                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            startLiveCamera = {
                val controller = latestVoiceChat ?: return@VoiceChatActionLaunchers
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    controller.enableLiveCamera(front = false)
                } else if (cameraRequestCall == null) {
                    cameraRequestCall = controller.uiState.value.callId ?: return@VoiceChatActionLaunchers
                    liveCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            startScreenShare = {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                    ?: return@VoiceChatActionLaunchers
                if (screenRequestCall != null) return@VoiceChatActionLaunchers
                screenRequestCall = latestVoiceChat?.uiState?.value?.callId ?: return@VoiceChatActionLaunchers
                runCatching {
                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                }.onFailure { screenRequestCall = null }
            },
        )
    }
}

/**
 * Centered horizontal spectrum capsule displayed inside the morphed bottom bar surface while
 * Voice Chat is active. Renders 7 capsule-shaped vertical bars driven by the live FFT spectrum.
 */
@Composable
internal fun VoiceSpectrumCapsule(
    state: VoiceChatUiState,
    modifier: Modifier = Modifier,
) {
    val barCount = VoiceSpectrumAnalyzer.DEFAULT_BAR_COUNT
    val isThinking = state.phase == VoiceChatPhase.THINKING && !state.isMuted
    val transcribing = state.turnDetail == VoiceTurnDetail.TRANSCRIBING && !state.isMuted
    val motion = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val phase = if ((isThinking || transcribing) && motion) {
        val transition = rememberInfiniteTransition(label = "voiceStatus")
        val progress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (transcribing) 900 else 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "voiceStatusPhase",
        )
        progress
    } else 0.5f

    val barColor by animateColorAsState(
        targetValue = when {
            state.isMuted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
            transcribing -> MaterialTheme.colorScheme.secondary
            state.phase == VoiceChatPhase.AI_SPEAKING -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(durationMillis = 240),
        label = "voiceSpectrumColor",
    )

    val animatedBars = List(barCount) { idx ->
        val raw = state.spectrumBars.getOrElse(idx) { 0f }
        val target = when {
            state.isMuted -> 0f
            transcribing -> transcribingLevel(idx, barCount, phase)
            isThinking -> {
                val wave = 0.5f + 0.5f * sin(phase * (2 * PI).toFloat() - idx * 0.65f)
                0.14f + 0.36f * wave
            }
            else -> raw
        }
        if (transcribing || isThinking || !motion) return@List target.coerceIn(0f, 1f)
        val smoothed by animateFloatAsState(
            targetValue = target.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 75, easing = LinearEasing),
            label = "voiceBar_$idx",
        )
        smoothed
    }

    val statusDescription = when {
        state.isMuted -> stringResource(R.string.voice_chat_muted)
        transcribing -> stringResource(R.string.speech_test_transcribing)
        state.phase == VoiceChatPhase.AI_SPEAKING -> stringResource(R.string.voice_chat_ai_speaking)
        state.phase == VoiceChatPhase.THINKING -> stringResource(R.string.voice_chat_thinking)
        else -> stringResource(R.string.voice_chat_listening)
    }

    Box(
        modifier = modifier
            .height(voiceChatCapsuleHeight)
            .semantics { contentDescription = statusDescription },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .width(72.dp)
                .height(26.dp),
        ) {
            val count = animatedBars.size
            val barWidth = 4.dp.toPx()
            val gap = if (count > 1) (size.width - barWidth * count) / (count - 1) else 0f
            val minBarHeight = barWidth
            val maxBarHeight = size.height
            val centerY = size.height / 2f
            val radius = barWidth / 2f

            for (i in 0 until count) {
                val level = animatedBars[i]
                val h = minBarHeight + (maxBarHeight - minBarHeight) * level
                val x = i * (barWidth + gap)
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, centerY - h / 2f),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(radius, radius),
                )
            }
        }
    }
}

/** Left side buttons sliding in beside the Voice Chat capsule: `+` attachments and live vision. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceChatLeadingControls(
    enabled: Boolean,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onVideos: () -> Unit,
    onFiles: () -> Unit,
    liveVisionMode: LiveVisionMode,
    onStartLiveCamera: () -> Unit,
    onStartScreenShare: () -> Unit,
    onStopLiveVision: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttonSize = voiceChatButtonSize
    val haptics = LocalAgoraHaptics.current
    var showVisionMenu by remember { mutableStateOf(false) }
    var lastVisionDismissTime by remember { mutableLongStateOf(0L) }
    val visionActive = liveVisionMode != LiveVisionMode.OFF

    val visionContainer by animateColorAsState(
        targetValue = if (visionActive) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(durationMillis = 240),
        label = "voiceVisionContainer",
    )
    val visionContent by animateColorAsState(
        targetValue = if (visionActive) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 240),
        label = "voiceVisionContent",
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(VOICE_CHAT_BUTTON_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left 1st button: exact same attachment `+` menu as standard mode.
        AttachmentAddMenu(
            enabled = enabled,
            onCamera = onCamera,
            onPhotos = onPhotos,
            onVideos = onVideos,
            onFiles = onFiles,
            circleSurfaceSize = buttonSize,
        )

        // Left 2nd button: live visual sharing (camera or screen).
        ExposedDropdownMenuBox(
            expanded = showVisionMenu,
            onExpandedChange = {},
        ) {
            Surface(
                onClick = {
                    val now = System.currentTimeMillis()
                    if (showVisionMenu) showVisionMenu = false
                    else if (now - lastVisionDismissTime > 200) showVisionMenu = true
                },
                modifier = Modifier
                    .size(buttonSize)
                    .menuAnchor(
                        type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                        enabled = true,
                    ),
                shape = CircleShape,
                color = visionContainer,
                contentColor = visionContent,
                tonalElevation = 2.dp,
                shadowElevation = 6.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when (liveVisionMode) {
                            LiveVisionMode.SCREEN -> Icons.Rounded.ScreenShare
                            else -> Icons.Rounded.Videocam
                        },
                        contentDescription = stringResource(R.string.voice_chat_live_vision),
                        modifier = Modifier.size(21.dp),
                    )
                }
            }

            AgoraExposedDropdownMenu(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                expanded = showVisionMenu,
                onDismissRequest = {
                    if (showVisionMenu) {
                        showVisionMenu = false
                        lastVisionDismissTime = System.currentTimeMillis()
                    }
                },
                matchAnchorWidth = false,
            ) {
                AgoraDropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Videocam, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.voice_chat_live_camera))
                        }
                    },
                    onClick = {
                        showVisionMenu = false
                        lastVisionDismissTime = 0L
                        haptics.selection()
                        onStartLiveCamera()
                    },
                )
                AgoraDropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ScreenShare, null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.voice_chat_share_screen))
                        }
                    },
                    onClick = {
                        showVisionMenu = false
                        lastVisionDismissTime = 0L
                        haptics.selection()
                        onStartScreenShare()
                    },
                )
                if (visionActive) {
                    AgoraDropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (liveVisionMode == LiveVisionMode.SCREEN) {
                                        Icons.Rounded.StopScreenShare
                                    } else {
                                        Icons.Rounded.VideocamOff
                                    },
                                    null,
                                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    stringResource(R.string.voice_chat_stop_vision),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        onClick = {
                            showVisionMenu = false
                            lastVisionDismissTime = 0L
                            haptics.selection()
                            onStopLiveVision()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Right side buttons sliding in beside the Voice Chat capsule:
 * - Mute circular toggle whose on/off state is expressed purely via background & icon colors.
 * - Close (`×`) button to exit Voice Chat.
 */
@Composable
internal fun VoiceChatTrailingControls(
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttonSize = voiceChatButtonSize
    val haptics = LocalAgoraHaptics.current

    val muteBg by animateColorAsState(
        targetValue = if (isMuted) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(durationMillis = 220),
        label = "voiceMuteBg",
    )
    val muteIconColor by animateColorAsState(
        targetValue = if (isMuted) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 220),
        label = "voiceMuteIcon",
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(VOICE_CHAT_BUTTON_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Right 1st button: circular mute toggle (color-only on/off change).
        Surface(
            onClick = {
                haptics.toggle(!isMuted)
                onToggleMute()
            },
            modifier = Modifier.size(buttonSize),
            shape = CircleShape,
            color = muteBg,
            contentColor = muteIconColor,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.MicOff,
                    contentDescription = stringResource(
                        if (isMuted) R.string.voice_chat_unmute else R.string.voice_chat_mute,
                    ),
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        // Right 2nd button: hangup (`×`).
        Surface(
            onClick = {
                haptics.interrupt()
                onHangup()
            },
            modifier = Modifier.size(buttonSize),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.voice_chat_end),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** A narrow pulse travels across the capsule and exits before the next one enters. */
internal fun transcribingLevel(index: Int, count: Int, phase: Float): Float {
    val distance = kotlin.math.abs(index - (phase * (count + 3) - 2f))
    val peak = (1f - distance / 2f).coerceAtLeast(0f)
    return 0.16f + 0.76f * peak * peak
}
