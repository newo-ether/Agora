package com.newoether.agora.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.newoether.agora.AgoraApplication
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.SpeechInputController
import com.newoether.agora.viewmodel.SpeechInputState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.takeWhile

/** A visible, user-stoppable foreground lifetime for one explicitly started dictation. */
class SpeechInputService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observation: Job? = null
    private var latestStart = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A notification from a dead process must never start a new recording.
        val controller = runCatching { (application as AgoraApplication).requireContainer().chatRuntime.speechInput }
            .getOrNull()
        handleCommand(controller, intent, startId)
        return START_NOT_STICKY
    }

    internal fun handleCommand(controller: SpeechInputController?, intent: Intent?, startId: Int) {
        latestStart = startId
        val id = intent?.getStringExtra(EXTRA_SESSION)
        val current = controller?.state?.value
        val owner = current?.activeOwnerId
        if (id == null || controller == null || owner == null || current.sessionId != id) {
            if (observation?.isActive != true) stopSelfResult(startId)
            return
        }
        when (intent.action) {
            CANCEL -> controller.cancel(owner)
            FINISH -> controller.finishComposer(owner)
            else -> {
                observation?.cancel()
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
                try {
                    ServiceCompat.startForeground(this, NOTIFICATION, notification(id, current), type)
                } catch (failure: RuntimeException) {
                    controller.onForegroundFailure(id, failure)
                    stopSelfResult(startId)
                    return
                }
                observation = scope.launch {
                    controller.state.takeWhile { it.sessionId == id }.collect { state ->
                        if (state != current) {
                            try {
                                getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(id, state))
                            } catch (failure: SecurityException) {
                                DebugLog.w("SpeechInput", "Cannot update transcription notification", failure)
                            }
                        }
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(latestStart)
                }
            }
        }
    }

    private fun notification(id: String, state: SpeechInputState): android.app.Notification {
        val recording = state is SpeechInputState.Recording
        val title = getString(R.string.speech_input_start)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW),
        )
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(getString(if (recording) R.string.speech_test_recording else R.string.speech_test_transcribing))
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
        if (recording) notification.addAction(0, getString(R.string.speech_input_stop), action(id, FINISH))
        notification.addAction(0, getString(R.string.cancel), action(id, CANCEL))
        return notification.build()
    }

    private fun action(id: String, action: String): PendingIntent = PendingIntent.getService(
        this, id.hashCode(), Intent(this, SpeechInputService::class.java).setAction(action).putExtra(EXTRA_SESSION, id),
        PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION = 49023
        private const val CHANNEL = "agora_voice_input"
        private const val EXTRA_SESSION = "session"
        private const val FINISH = "finish"
        private const val CANCEL = "cancel"

        internal fun start(context: Context, id: String) {
            checkNotNull(context.startForegroundService(
                Intent(context, SpeechInputService::class.java).putExtra(EXTRA_SESSION, id),
            ))
        }
    }
}
