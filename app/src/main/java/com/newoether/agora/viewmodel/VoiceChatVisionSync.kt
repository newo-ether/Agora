package com.newoether.agora.viewmodel

import com.newoether.agora.speech.LiveVisionController
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.speech.VoiceScreenCaptureService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Mirrors [LiveVisionController] state into [uiState] for the whole voice session: camera facing,
 * screen preview and the screen-capture service's own liveness. Screen share that the system or the
 * user ended outside the app is folded back into [LiveVisionMode.OFF].
 */
internal fun startVoiceVisionSync(
    scope: CoroutineScope,
    liveVision: LiveVisionController,
    uiState: MutableStateFlow<VoiceChatUiState>,
): Job = scope.launch {
    combine(
        liveVision.source,
        VoiceScreenCaptureService.requested,
        VoiceScreenCaptureService.previewBitmap,
    ) { _, _, _ -> liveVision.currentSource() }.collect { source ->
        uiState.update {
            it.copy(
                liveVisionMode = source.mode,
                cameraFacingFront = source.front,
                cameraId = source.id.takeIf { source.mode == LiveVisionMode.CAMERA },
                screenPreview = if (source.mode == LiveVisionMode.SCREEN &&
                    VoiceScreenCaptureService.requested.value == source.id
                ) VoiceScreenCaptureService.previewBitmap.value else null,
            )
        }
    }
}
