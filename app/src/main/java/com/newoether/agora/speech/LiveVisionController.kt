package com.newoether.agora.speech

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/** Active live visual sharing channel during Voice Chat. */
enum class LiveVisionMode {
    OFF,
    CAMERA,
    SCREEN,
}

/**
 * Coordinates live camera and screen frame capture for Voice Chat.
 *
 * When the user finishes speaking and Voice Chat is ready to submit their message to the LLM,
 * [captureLatestFrameJpeg] returns the freshest frame from whichever visual source is active.
 */
internal class LiveVisionController(context: Context) {
    private val appContext = context.applicationContext
    private val _mode = MutableStateFlow(LiveVisionMode.OFF)
    val mode: StateFlow<LiveVisionMode> = _mode.asStateFlow()

    private val _cameraFacingFront = MutableStateFlow(false)
    val cameraFacingFront: StateFlow<Boolean> = _cameraFacingFront.asStateFlow()

    val screenPreview: StateFlow<Bitmap?> get() = VoiceScreenCaptureService.previewBitmap

    private val latestCameraJpeg = AtomicReference<ByteArray?>(null)

    fun enableCamera(front: Boolean = false) {
        if (_mode.value == LiveVisionMode.SCREEN) {
            VoiceScreenCaptureService.stop(appContext)
        }
        latestCameraJpeg.set(null)
        _cameraFacingFront.value = front
        _mode.value = LiveVisionMode.CAMERA
    }

    fun toggleCameraFacing() {
        if (_mode.value != LiveVisionMode.CAMERA) return
        latestCameraJpeg.set(null)
        _cameraFacingFront.value = !_cameraFacingFront.value
    }

    fun startScreenShare(resultCode: Int, data: Intent) {
        latestCameraJpeg.set(null)
        VoiceScreenCaptureService.start(appContext, resultCode, data)
        _mode.value = LiveVisionMode.SCREEN
    }

    fun syncScreenShareStopped() {
        if (_mode.value == LiveVisionMode.SCREEN &&
            !VoiceScreenCaptureService.active.value &&
            !VoiceScreenCaptureService.pending.value
        ) {
            _mode.value = LiveVisionMode.OFF
        }
    }

    fun stop() {
        if (_mode.value == LiveVisionMode.SCREEN) {
            VoiceScreenCaptureService.stop(appContext)
        }
        latestCameraJpeg.set(null)
        _mode.value = LiveVisionMode.OFF
    }

    /**
     * Called by CameraX's `ImageAnalysis` analyzer on a background executor to keep the latest
     * properly oriented camera frame ready for instant attachment on utterance completion.
     */
    fun updateCameraFrame(image: ImageProxy) {
        if (_mode.value != LiveVisionMode.CAMERA) {
            image.close()
            return
        }
        try {
            val bitmap = image.toBitmap()
            val rotation = image.imageInfo.rotationDegrees
            val oriented = if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    .also { if (it !== bitmap) bitmap.recycle() }
            } else {
                bitmap
            }
            val scaled = scaleDownIfNeeded(oriented, MAX_CAMERA_LONG_EDGE)
            val jpeg = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 84, out)
                out.toByteArray()
            }
            if (scaled !== oriented) scaled.recycle()
            oriented.recycle()
            latestCameraJpeg.set(jpeg)
        } catch (_: Throwable) {
            // Skip malformed frame; the next frame arrives within ~100 ms.
        } finally {
            image.close()
        }
    }

    /** Captures the latest live camera or screen frame as JPEG bytes, or null when vision is off. */
    fun captureLatestFrameJpeg(): ByteArray? = when (_mode.value) {
        LiveVisionMode.OFF -> null
        LiveVisionMode.CAMERA -> latestCameraJpeg.get()
        LiveVisionMode.SCREEN -> VoiceScreenCaptureService.captureLatestJpeg()
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longest
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    companion object {
        private const val MAX_CAMERA_LONG_EDGE = 1280
    }
}
