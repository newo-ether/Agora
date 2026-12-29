package com.newoether.agora.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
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
import kotlinx.coroutines.flow.takeWhile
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
        val action = intent?.action
        if (action == ACTION_HANG_UP || action == ACTION_TOGGLE_MUTE) {
            val owner = handlers
            val live = owner?.uiState?.value
            val id = live?.callId
            if (owner != null && live != null && live.isSessionOpen && id != null &&
                intent.data == actionUri(action, id, live.isMuted)
            ) {
                if (action == ACTION_HANG_UP) owner.onHangUp() else owner.onToggleMute()
            }
            // An action delivered after process death does not open or promote a call.
            if (!promoted && notificationState.value == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!promoted) {
            if (!promote(notificationState.value)) {
                stopSelf()
                return START_NOT_STICKY
            }
            promoted = true
            scope.launch {
                notificationState.takeWhile { it != null }.collect { state -> notify(requireNotNull(state)) }
                stopSelfCleanly()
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
            .apply {
                if (state != null) {
                    addAction(
                        0,
                        getString(if (muted) R.string.voice_chat_unmute else R.string.voice_chat_mute),
                        actionIntent(ACTION_TOGGLE_MUTE, state),
                    )
                    addAction(0, getString(R.string.voice_chat_end), actionIntent(ACTION_HANG_UP, state))
                }
            }
            .build()
    }

    // PendingIntent identity includes data. Extras alone could alias a replacement call.
    private fun actionUri(action: String, callId: String, muted: Boolean): Uri =
        Uri.Builder().scheme("agora-call").authority("notification").appendPath(callId).apply {
            if (action == ACTION_TOGGLE_MUTE) appendPath(if (muted) "unmute" else "mute")
        }.build()

    private fun actionIntent(action: String, state: NotificationState): PendingIntent =
        PendingIntent.getService(
            this,
            0,
            Intent(this, VoiceCallService::class.java).setAction(action)
                .setData(actionUri(action, state.callId, state.muted)),
            PendingIntent.FLAG_IMMUTABLE,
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

    private data class NotificationState(val callId: String, val phase: VoiceChatPhase, val muted: Boolean)

    private class Handlers(
        val uiState: StateFlow<VoiceChatUiState>,
        val onHangUp: () -> Unit,
        val onToggleMute: () -> Unit,
    )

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
            return scope.launch(Dispatchers.Main.immediate) {
                val binding = Handlers(uiState, onHangUp, onToggleMute)
                handlers = binding
                try {
                    uiState
                        .map {
                            // Collapse phases the notification shows the same way so speech
                            // onset/offset does not repost the notification on every turn.
                            val shown = when (it.phase) {
                                VoiceChatPhase.THINKING, VoiceChatPhase.AI_SPEAKING -> it.phase
                                else -> VoiceChatPhase.LISTENING
                            }
                            if (it.isSessionOpen && it.callId != null) {
                                NotificationState(it.callId, shown, it.isMuted)
                            } else null
                        }
                        .distinctUntilChanged()
                        .collect { next ->
                            if (handlers !== binding) return@collect
                            val wasOpen = notificationState.value != null
                            notificationState.value = next
                            if (next != null && !wasOpen) startService(appContext)
                        }
                } finally {
                    if (handlers === binding) {
                        handlers = null
                        notificationState.value = null
                    }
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
