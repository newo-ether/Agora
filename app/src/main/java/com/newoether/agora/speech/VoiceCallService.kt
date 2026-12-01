package com.newoether.agora.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.VoiceChatPhase
import com.newoether.agora.viewmodel.VoiceChatUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service (`microphone`) that keeps a Voice Chat session running while Agora is in the
 * background. Android stops delivering microphone audio to background apps unless a microphone
 * foreground service is running, and this service also shows the ongoing call notification with
 * mute and hang-up actions.
 *
 * The service holds no audio itself. The ViewModel-scoped VoiceChatController keeps owning the
 * session; [bind] starts and stops this service from the controller's UI state.
 */
class VoiceCallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HANG_UP -> {
                handlers?.onHangUp?.invoke()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                handlers?.onToggleMute?.invoke()
                return START_NOT_STICKY
            }
        }
        if (!promoted) {
            if (!promote(notificationState.value)) {
                stopSelf()
                return START_NOT_STICKY
            }
            promoted = true
            scope.launch {
                notificationState.collect { state ->
                    if (state == null) stopSelfCleanly() else notify(state)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun promote(state: NotificationState?): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(state), type)
        }.onFailure { DebugLog.w(TAG, "Failed to start voice call foreground service", it) }.isSuccess
    }

    private fun notify(state: NotificationState) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(state))
        }
    }

    private fun buildNotification(state: NotificationState?): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.voice_call_settings_title),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val muted = state?.muted == true
        val status = when {
            muted -> R.string.voice_chat_muted
            state?.phase == VoiceChatPhase.THINKING -> R.string.voice_chat_thinking
            state?.phase == VoiceChatPhase.AI_SPEAKING -> R.string.voice_chat_ai_speaking
            else -> R.string.voice_chat_listening
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.voice_chat_notification_title))
            .setContentText(getString(status))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                0,
                getString(if (muted) R.string.voice_chat_unmute else R.string.voice_chat_mute),
                actionIntent(ACTION_TOGGLE_MUTE, 1),
            )
            .addAction(0, getString(R.string.voice_chat_end), actionIntent(ACTION_HANG_UP, 2))
            .build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, VoiceCallService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun stopSelfCleanly() {
        promoted = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private data class NotificationState(val phase: VoiceChatPhase, val muted: Boolean)

    private class Handlers(val onHangUp: () -> Unit, val onToggleMute: () -> Unit)

    companion object {
        private const val TAG = "VoiceCallService"
        private const val CHANNEL_ID = "agora_voice_call"
        private const val NOTIFICATION_ID = 49022
        private const val ACTION_HANG_UP = "com.newoether.agora.action.VOICE_CALL_HANG_UP"
        private const val ACTION_TOGGLE_MUTE = "com.newoether.agora.action.VOICE_CALL_TOGGLE_MUTE"

        /** Null while no call is open; the running service stops itself when it sees null. */
        private val notificationState = MutableStateFlow<NotificationState?>(null)

        /**
         * True while a Voice Chat session is open. Mirrors the call notification, so code that only
         * needs the fact (not the UI state) can ask without holding the ViewModel.
         */
        val isCallActive: Boolean get() = notificationState.value != null

        @Volatile
        private var handlers: Handlers? = null

        /**
         * Mirrors [uiState] into the call notification for as long as [scope] lives: starts the
         * service when a session opens and stops it when the session closes. Must be called while
         * the app is in the foreground so Android allows the microphone service to start.
         */
        fun bind(
            context: Context,
            scope: CoroutineScope,
            uiState: StateFlow<VoiceChatUiState>,
            onHangUp: () -> Unit,
            onToggleMute: () -> Unit,
        ): Job {
            val appContext = context.applicationContext
            handlers = Handlers(onHangUp, onToggleMute)
            return scope.launch {
                try {
                    uiState
                        .map {
                            // Collapse phases the notification shows the same way so speech
                            // onset/offset does not repost the notification on every turn.
                            val shown = when (it.phase) {
                                VoiceChatPhase.THINKING, VoiceChatPhase.AI_SPEAKING -> it.phase
                                else -> VoiceChatPhase.LISTENING
                            }
                            if (it.isSessionOpen) NotificationState(shown, it.isMuted) else null
                        }
                        .distinctUntilChanged()
                        .collect { next ->
                            val wasOpen = notificationState.value != null
                            notificationState.value = next
                            if (next != null && !wasOpen) startService(appContext)
                        }
                } finally {
                    notificationState.value = null
                    handlers = null
                }
            }
        }

        private fun startService(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, VoiceCallService::class.java))
            }.onFailure { DebugLog.w(TAG, "Failed to start voice call service", it) }
        }
    }
}
