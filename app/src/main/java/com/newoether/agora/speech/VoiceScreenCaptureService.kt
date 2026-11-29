package com.newoether.agora.speech

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground service (`mediaProjection`) that owns the live screen-sharing [MediaProjection],
 * [VirtualDisplay], and [ImageReader] while the user shares their screen in Voice Chat.
 *
 * Captures the most recent screen frame on demand when the user finishes speaking, and publishes a
 * throttled preview thumbnail for the compact live-vision card above the voice capsule.
 */
class VoiceScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var lastPreviewEmitMs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            DebugLog.d(TAG, "MediaProjection stopped by system")
            stopSelfCleanly()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        promoteForeground()
        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun promoteForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.voice_chat_screen_share_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.voice_chat_screen_share_notification_title))
            .setContentText(getString(R.string.voice_chat_screen_share_notification_body))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        teardownProjection()
        val mgr = getSystemService(MediaProjectionManager::class.java) ?: run {
            stopSelfCleanly()
            return
        }
        val mp = runCatching { mgr.getMediaProjection(resultCode, data) }.getOrNull() ?: run {
            stopSelfCleanly()
            return
        }
        val (w, h, densityDpi) = resolveCaptureMetrics()
        val thread = HandlerThread("agora-screen-capture").apply { start() }
        val hnd = Handler(thread.looper)
        handlerThread = thread
        handler = hnd

        mp.registerCallback(projectionCallback, hnd)
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val plane = image.planes.firstOrNull() ?: return@setOnImageAvailableListener
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * w
                val paddedWidth = w + rowPadding / pixelStride
                val raw = Bitmap.createBitmap(paddedWidth, h, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(plane.buffer)
                val cropped = if (paddedWidth != w) {
                    Bitmap.createBitmap(raw, 0, 0, w, h).also { raw.recycle() }
                } else {
                    raw
                }
                // Never recycle the previous frame here: captureLatestJpeg() may be compressing it
                // on another thread. Dropping the reference lets the GC reclaim it safely.
                latestFrame.set(cropped)
                val now = System.currentTimeMillis()
                if (now - lastPreviewEmitMs >= PREVIEW_THROTTLE_MS) {
                    lastPreviewEmitMs = now
                    val thumb = Bitmap.createScaledBitmap(
                        cropped,
                        (w / 3).coerceIn(120, 240),
                        (h / 3).coerceIn(120, 420),
                        true,
                    )
                    _previewBitmap.value = thumb
                }
            } catch (t: Throwable) {
                DebugLog.w(TAG, "Failed to read screen capture frame", t)
            } finally {
                image.close()
            }
        }, hnd)

        val vd = runCatching {
            mp.createVirtualDisplay(
                "AgoraVoiceScreenShare",
                w,
                h,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                hnd,
            )
        }.getOrNull()

        if (vd == null) {
            reader.close()
            mp.stop()
            stopSelfCleanly()
            return
        }
        projection = mp
        imageReader = reader
        virtualDisplay = vd
        _active.value = true
        _pending.value = false
    }

    @Suppress("DEPRECATION")
    private fun resolveCaptureMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val densityDpi = resources.displayMetrics.densityDpi
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        val safeW = rawW.coerceAtLeast(360)
        val safeH = rawH.coerceAtLeast(360)
        val scale = (MAX_CAPTURE_LONG_EDGE.toFloat() / maxOf(safeW, safeH)).coerceAtMost(1f)
        val targetW = ((safeW * scale).toInt() and 1.inv()).coerceAtLeast(240)
        val targetH = ((safeH * scale).toInt() and 1.inv()).coerceAtLeast(240)
        return Triple(targetW, targetH, densityDpi)
    }

    private fun teardownProjection() {
        _active.value = false
        runCatching { virtualDisplay?.release() }; virtualDisplay = null
        runCatching { imageReader?.close() }; imageReader = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }; projection = null
        handlerThread?.quitSafely()
        handlerThread = null
        handler = null
        latestFrame.set(null)
        _previewBitmap.value = null
    }

    private fun stopSelfCleanly() {
        teardownProjection()
        _pending.value = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        teardownProjection()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "VoiceScreenCapture"
        private const val CHANNEL_ID = "agora_voice_screen_share"
        private const val NOTIFICATION_ID = 49021
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val ACTION_STOP = "com.newoether.agora.action.STOP_SCREEN_SHARE"
        private const val MAX_CAPTURE_LONG_EDGE = 1280
        private const val PREVIEW_THROTTLE_MS = 450L

        private val latestFrame = AtomicReference<Bitmap?>(null)
        private val _active = MutableStateFlow(false)
        val active: StateFlow<Boolean> = _active.asStateFlow()

        // True from start() until the projection is either running or has failed. Without it,
        // observers see active=false right after the user grants consent and cancel the share.
        private val _pending = MutableStateFlow(false)
        val pending: StateFlow<Boolean> = _pending.asStateFlow()

        private val _previewBitmap = MutableStateFlow<Bitmap?>(null)
        val previewBitmap: StateFlow<Bitmap?> = _previewBitmap.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, VoiceScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            _pending.value = true
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { t ->
                _pending.value = false
                DebugLog.w(TAG, "Failed to start screen capture service", t)
            }
        }

        fun stop(context: Context) {
            if (!_active.value && !_pending.value) return
            val intent = Intent(context, VoiceScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        /** Compresses the latest captured screen frame into a JPEG byte array, or null if none yet. */
        fun captureLatestJpeg(quality: Int = 84): ByteArray? {
            val bmp = latestFrame.get() ?: return null
            if (bmp.isRecycled) return null
            return runCatching {
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    out.toByteArray()
                }
            }.getOrNull()
        }
    }
}
