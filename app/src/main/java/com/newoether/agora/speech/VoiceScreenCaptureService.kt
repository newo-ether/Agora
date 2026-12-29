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

/**
 * Foreground service (`mediaProjection`) that owns the live screen-sharing [MediaProjection],
 * [VirtualDisplay], and [ImageReader] while the user shares their screen in Voice Chat.
 *
 * Captures the most recent screen frame on demand when the user finishes speaking, and publishes a
 * throttled preview thumbnail for the compact live-vision card above the voice capsule.
 */
class VoiceScreenCaptureService : Service() {
    private var captureId: String? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The caller revokes frame ownership before posting Stop. An older Stop or grant
        // delivered after a replacement must never tear down the requested capture.
        val id = requested.value
        if (id == null) {
            // A foreground start still owes Android promotion when the user cancels before
            // delivery. Satisfy the start without ever opening the revoked projection.
            if (intent?.hasExtra(EXTRA_CAPTURE) == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { promoteForeground() }
                    .onFailure { DebugLog.w(TAG, "Unable to promote a cancelled capture start", it) }
            }
            stopSelfCleanly()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP || intent?.getStringExtra(EXTRA_CAPTURE) != id ||
            captureId == id
        ) return START_NOT_STICKY
        teardownProjection()
        captureId = id
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        try {
            promoteForeground()
            startProjection(id, resultCode, data)
        } catch (failure: Exception) {
            DebugLog.w(TAG, "Failed to initialize screen capture", failure)
            stopSelfCleanly()
        }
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

    private fun startProjection(id: String, resultCode: Int, data: Intent) {
        val mgr = getSystemService(MediaProjectionManager::class.java) ?: run {
            stopSelfCleanly()
            return
        }
        val mp = runCatching { mgr.getMediaProjection(resultCode, data) }.getOrNull() ?: run {
            stopSelfCleanly()
            return
        }
        projection = mp
        val (w, h, densityDpi) = resolveCaptureMetrics()
        val thread = HandlerThread("agora-screen-capture").apply { start() }
        val hnd = Handler(thread.looper)
        handlerThread = thread
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection !== mp) return
                DebugLog.d(TAG, "MediaProjection stopped by system")
                stopSelfCleanly()
            }
        }
        projectionCallback = callback
        // Lifecycle changes are main-thread only, including a platform-initiated stop.
        mp.registerCallback(callback, Handler(mainLooper))
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        var lastPreviewEmitMs = 0L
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
                val now = System.currentTimeMillis()
                val thumb = if (now - lastPreviewEmitMs >= PREVIEW_THROTTLE_MS) {
                    lastPreviewEmitMs = now
                    Bitmap.createScaledBitmap(
                        cropped,
                        (w / 3).coerceIn(120, 240),
                        (h / 3).coerceIn(120, 420),
                        true,
                    )
                } else null
                frames.publish(id, cropped, thumb)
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
            stopSelfCleanly()
            return
        }
        virtualDisplay = vd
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
        val previous = projection
        projection = null
        captureId?.let { id ->
            frames.end(id)
            requestedId.compareAndSet(id, null)
        }
        captureId = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        val reader = imageReader
        imageReader = null
        if (reader != null) {
            runCatching { reader.setOnImageAvailableListener(null, null) }
            // Closing a reader invalidates the buffers of all outstanding Images. Queue
            // the close behind any callback already copying pixels on this reader's thread.
            val looper = handlerThread?.looper
            if (looper == null || !Handler(looper).post { runCatching { reader.close() } }) {
                runCatching { reader.close() }
            }
        }
        projectionCallback?.let { callback -> runCatching { previous?.unregisterCallback(callback) } }
        projectionCallback = null
        runCatching { previous?.stop() }
        handlerThread?.quitSafely()
        handlerThread = null
    }

    private fun stopSelfCleanly() {
        teardownProjection()
        if (requested.value != null) return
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
        private const val EXTRA_CAPTURE = "capture_id"
        private const val ACTION_STOP = "com.newoether.agora.action.STOP_SCREEN_SHARE"
        private const val MAX_CAPTURE_LONG_EDGE = 1280
        private const val PREVIEW_THROTTLE_MS = 450L

        private val frames = ScreenFrameStore<Bitmap>()
        // One identity covers the pending grant and the running projection. Revocation is
        // immediate even when delivery of the corresponding Android command is delayed.
        private val requestedId = MutableStateFlow<String?>(null)
        internal val requested: StateFlow<String?> = requestedId.asStateFlow()
        internal val previewBitmap: StateFlow<Bitmap?> = frames.preview

        internal fun start(context: Context, id: String, resultCode: Int, data: Intent) {
            val intent = Intent(context, VoiceScreenCaptureService::class.java).apply {
                putExtra(EXTRA_CAPTURE, id)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            frames.begin(id)
            requestedId.value = id
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { t ->
                frames.end(id)
                if (requestedId.compareAndSet(id, null)) runCatching { context.stopService(intent) }
                DebugLog.w(TAG, "Failed to start screen capture service", t)
            }
        }

        internal fun stop(context: Context, id: String) {
            if (!requestedId.compareAndSet(id, null)) return
            frames.end(id)
            val intent = Intent(context, VoiceScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
                .onFailure { runCatching { context.stopService(intent) } }
        }

        /** Compresses the latest captured screen frame into a JPEG byte array, or null if none yet. */
        internal fun captureLatestJpeg(id: String, quality: Int = 84): ByteArray? = frames.read { bmp ->
            if (requested.value != id) return@read null
            if (bmp.isRecycled) return@read null
            runCatching {
                ByteArrayOutputStream().use { out ->
                    if (bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
                }
            }.getOrNull()
        }
    }
}

/** A worker may still be copying a frame or compressing a JPEG when a projection is replaced. */
internal class ScreenFrameStore<T : Any> {
    private val lock = Any()
    private var owner: Any? = null
    private var latest: T? = null
    private val thumbnail = MutableStateFlow<T?>(null)
    val preview = thumbnail.asStateFlow()

    fun begin(projection: Any) = synchronized(lock) {
        owner = projection
        latest = null
        thumbnail.value = null
    }

    fun publish(projection: Any, frame: T, thumb: T?) = synchronized(lock) {
        if (owner !== projection) return@synchronized
        latest = frame
        if (thumb != null) thumbnail.value = thumb
    }

    fun end(projection: Any) = synchronized(lock) {
        if (owner !== projection) return@synchronized
        owner = null
        latest = null
        thumbnail.value = null
    }

    fun <R> read(encode: (T) -> R?): R? {
        val (projection, frame) = synchronized(lock) { owner to (latest ?: return null) }
        val result = encode(frame)
        return synchronized(lock) { if (owner === projection) result else null }
    }
}
