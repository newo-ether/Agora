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
import java.util.UUID

/** Active live visual sharing channel during Voice Chat. */
enum class LiveVisionMode {
    OFF,
    CAMERA,
    SCREEN,
}

internal data class VisionSource(
    val mode: LiveVisionMode = LiveVisionMode.OFF,
    val front: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
)

/**
 * Coordinates live camera and screen frame capture for Voice Chat.
 *
 * When the user finishes speaking and Voice Chat is ready to submit their message to the LLM,
 * [captureLatestFrameJpeg] returns the freshest frame from whichever visual source is active.
 */
internal class LiveVisionController(context: Context) {
    private val appContext = context.applicationContext
    private val selected = MutableStateFlow(VisionSource())
    val source: StateFlow<VisionSource> = selected.asStateFlow()
    private val cameraFrames = ScreenFrameStore<ByteArray>()

    fun enableCamera(front: Boolean = false) {
        val previous = selected.value
        val camera = VisionSource(LiveVisionMode.CAMERA, front)
        cameraFrames.begin(camera)
        selected.value = camera
        if (previous.mode == LiveVisionMode.SCREEN) VoiceScreenCaptureService.stop(appContext, previous.id)
    }

    fun toggleCameraFacing() {
        val camera = selected.value
        if (camera.mode == LiveVisionMode.CAMERA) enableCamera(!camera.front)
    }

    fun startScreenShare(resultCode: Int, data: Intent) {
        val previous = selected.value
        cameraFrames.end(previous)
        val screen = VisionSource(LiveVisionMode.SCREEN)
        VoiceScreenCaptureService.start(appContext, screen.id, resultCode, data)
        selected.value = screen
    }

    fun stop() {
        val previous = selected.value
        when (previous.mode) {
            LiveVisionMode.SCREEN -> VoiceScreenCaptureService.stop(appContext, previous.id)
            LiveVisionMode.CAMERA -> cameraFrames.end(previous)
            LiveVisionMode.OFF -> return
        }
        selected.value = VisionSource()
    }

    /** A revoked screen grant can end before the service posts another frame. */
    fun currentSource(): VisionSource {
        val current = selected.value
        if (current.mode == LiveVisionMode.SCREEN && VoiceScreenCaptureService.requested.value != current.id) {
            selected.compareAndSet(current, VisionSource())
        }
        return selected.value
    }

    /** Each CameraX analyzer keeps the identity of the lens binding that created it. */
    fun updateCameraFrame(cameraId: String?, image: ImageProxy) {
        val camera = selected.value
        if (camera.mode != LiveVisionMode.CAMERA || camera.id != cameraId) {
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
            cameraFrames.publish(camera, jpeg, null)
        } catch (_: Throwable) {
            // Skip malformed frame; the next frame arrives within ~100 ms.
        } finally {
            image.close()
        }
    }

    /** Captures the latest live camera or screen frame as JPEG bytes, or null when vision is off. */
    fun captureLatestFrameJpeg(): ByteArray? {
        val current = selected.value
        return when (current.mode) {
            LiveVisionMode.OFF -> null
            LiveVisionMode.CAMERA -> cameraFrames.read { it }.takeIf { selected.value === current }
            LiveVisionMode.SCREEN -> VoiceScreenCaptureService.captureLatestJpeg(current.id)
        }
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
