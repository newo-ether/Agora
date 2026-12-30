package com.newoether.agora

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import com.newoether.agora.ui.chat.FullScreenMediaPreviewDialog
import com.newoether.agora.ui.chat.MediaPreviewTarget
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.viewmodel.ChatViewModel

private fun fullScreenPreviewEnterTransition(allowSpatialTransitions: Boolean): EnterTransition = fadeIn(tween(durationMillis = 220)) + (if (allowSpatialTransitions) scaleIn(tween(durationMillis = 300, easing = FastOutSlowInEasing), initialScale = 0.96f) else EnterTransition.None)
private fun fullScreenPreviewExitTransition(allowSpatialTransitions: Boolean): ExitTransition = fadeOut(tween(durationMillis = 180)) + (if (allowSpatialTransitions) scaleOut(tween(durationMillis = 220, easing = FastOutLinearInEasing), targetScale = 0.96f) else ExitTransition.None)

/** One composer selection and one current window request for this navigation composition. */
internal class MainPreviewSession {
    var target by mutableStateOf<MediaPreviewTarget?>(null)
        private set
    var pdfViewerSelection by mutableStateOf(setOf<Int>())
    var pdfPreviewFromDialog by mutableStateOf(false)
        private set

    fun open(urls: List<String>, index: Int, fromPdfDialog: Boolean? = null) {
        target = MediaPreviewTarget(urls, index)
        if (fromPdfDialog != null) pdfPreviewFromDialog = fromPdfDialog
    }

    fun toggle(page: Int) {
        pdfViewerSelection = if (page in pdfViewerSelection) pdfViewerSelection - page else pdfViewerSelection + page
    }

    fun clear() {
        target = null
        pdfPreviewFromDialog = false
    }

    fun close(request: MediaPreviewTarget, clearContent: () -> Unit) {
        if (target?.requestId != request.requestId) return
        clearContent()
        clear()
    }

    fun navigate(request: MediaPreviewTarget, index: Int) {
        if (target?.requestId == request.requestId) target = request.copy(index = index)
    }
}

@Composable
internal fun MainPreviewWindows(
    viewModel: ChatViewModel,
    session: MainPreviewSession,
    topLevelPresentation: TopLevelPresentationState,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val hapticsEnabled by viewModel.settings.appearance.hapticsEnabled.state.collectAsState()
    val autoWrapCodeBlocks by viewModel.settings.appearance.autoWrapCodeBlocks.state.collectAsState()
    val pdfPages by viewModel.mediaPreview.pdfPages.collectAsState()
    // A dedicated dialog gives the media viewer its own window above source sheets.
    FullScreenMediaPreviewDialog(
        currentTarget = session.target,
        currentPdfPages = pdfPages,
        currentPdfSelectedPages = session.pdfViewerSelection,
        currentPdfSelectionEnabled = session.pdfPreviewFromDialog,
        currentPdfTogglePage = session::toggle,
        enter = fullScreenPreviewEnterTransition(motionPolicy.allowSpatialTransitions),
        exit = fullScreenPreviewExitTransition(motionPolicy.allowSpatialTransitions),
        onHidden = {
            topLevelPresentation.release(TopLevelPresentation.MEDIA_PREVIEW)
        },
        onClose = { request -> session.close(request) { viewModel.mediaPreview.clear() } },
        onNavigate = session::navigate,
        onMessage = { viewModel.emitSnackbar(it) },
        hapticsEnabled = hapticsEnabled,
    )
    // Text file viewer
    val fileContent by viewModel.mediaPreview.fileContent.collectAsState()
    val fileName by viewModel.mediaPreview.fileName.collectAsState()
    var savedContent by remember { mutableStateOf(fileContent) }
    var savedName by remember { mutableStateOf(fileName) }
    if (fileContent != null) { savedContent = fileContent; savedName = fileName }
    val textPreviewTransition = updateTransition(
        targetState = fileContent != null,
        label = "textPreview",
    )
    LaunchedEffect(textPreviewTransition) {
        snapshotFlow {
            textPreviewTransition.currentState to textPreviewTransition.isRunning
        }.collect { (currentState, isRunning) ->
            if (!currentState && !isRunning) {
                topLevelPresentation.release(TopLevelPresentation.TEXT_PREVIEW)
            }
        }
    }
    textPreviewTransition.AnimatedVisibility(
        visible = { it },
        enter = fullScreenPreviewEnterTransition(motionPolicy.allowSpatialTransitions),
        exit = fullScreenPreviewExitTransition(motionPolicy.allowSpatialTransitions)
    ) {
        if (savedContent != null && savedName != null) {
            com.newoether.agora.ui.chat.TextFileViewer(
                content = savedContent!!,
                fileName = savedName!!,
                onClose = { viewModel.mediaPreview.clear() },
                autoWrapCodeBlocks = autoWrapCodeBlocks,
            )
        }
    }
}
