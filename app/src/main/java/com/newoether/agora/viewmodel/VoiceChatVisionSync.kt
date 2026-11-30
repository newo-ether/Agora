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
        liveVision.mode,
        liveVision.cameraFacingFront,
        liveVision.screenPreview,
        VoiceScreenCaptureService.active,
        VoiceScreenCaptureService.pending,
    ) { mode, front, preview, screenActive, screenPending ->
        if (mode == LiveVisionMode.SCREEN && !screenActive && !screenPending) {
            liveVision.syncScreenShareStopped()
        }
        Triple(liveVision.mode.value, front, preview)
    }.collect { (mode, front, preview) ->
        uiState.update {
            it.copy(
                liveVisionMode = mode,
                cameraFacingFront = front,
                screenPreview = if (mode == LiveVisionMode.SCREEN) preview else null,
            )
        }
    }
}
