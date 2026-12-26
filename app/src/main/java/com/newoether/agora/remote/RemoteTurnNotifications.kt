package com.newoether.agora.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import kotlinx.coroutines.*

internal const val REMOTE_TARGET = "@filo/"
internal fun RemoteState.notificationTarget(id: String) = REMOTE_TARGET + sessionKey(id)

/** Monitor known live turns only. Never open an owner or download history to send a notification. */
internal class RemoteTurnNotifications(private val context: Context) {
    private val seen = linkedSetOf<String>()

    fun watch(scope: CoroutineScope, read: () -> RemoteState, visible: () -> Boolean,
        clientFor: (RemoteState) -> FiloClient?, update: (List<RemoteSessionStatus>) -> Unit) = scope.launch {
        while (isActive) {
            delay(4000)
            val snapshot = read()
            if (snapshot.selectedAdapter.legacy || !snapshot.selectedAdapter.capabilities.live ||
                snapshot.devices.none { it.id == snapshot.deviceId && it.status == RemoteDeviceStatus.CONNECTED }) continue
            val rows = (listOfNotNull(snapshot.session) + snapshot.sessions).distinctBy { it.id }
            val live = rows.filter { row ->
                if (visible() && row.id == snapshot.session?.id) return@filter false
                val prior = snapshot.sessionStatuses[snapshot.sessionKey(row.id)]
                prior?.activeTurnId != null || prior?.status == "active" || row.status == "active" && prior == null
            }.take(12)
            if (live.isEmpty()) continue
            val client = clientFor(snapshot) ?: continue
            try {
                val results = client.statuses(live.map { it.id })
                if (snapshot.confirmationPath != read().confirmationPath || clientFor(read()) !== client) continue
                for (status in results) {
                    val row = live.firstOrNull { it.id == status.id } ?: continue
                    val key = snapshot.sessionKey(row.id)
                    val prior = snapshot.sessionStatuses[key]
                    val target = snapshot.notificationTarget(row.id)
                    val showing = visible() && read().session?.id == row.id
                    if (status.requestId != null && status.activeTurnId != null) {
                        publish(target, "request/" + status.requestId, row, status.approval, showing)
                    } else if (status.completedTurnId != null && status.completedTurnId == prior?.activeTurnId) {
                        publish(target, "turn/" + status.completedTurnId, row, null, showing)
                    } else if (status.status != null && prior?.requestId != null) {
                        context.getSystemService(NotificationManager::class.java).cancel(target, 1)
                    }
                }
                update(results)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* No reachable, authenticated status. */ }
        }
    }

    private fun publish(target: String, event: String, row: RemoteSession, approval: Boolean?, visible: Boolean) {
        val key = "$target/$event"
        if (visible || key in seen) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val (channel, label) = when (approval) {
            true -> "shell_confirmation" to R.string.shell_confirm_notification_channel
            false -> "ask_user" to R.string.ask_user_notification_channel
            null -> "agora_completed" to R.string.response_ready_channel_name
        }
        val title = context.getString(label)
        manager.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_CONVERSATION_ID, target)
        }
        val pending = PendingIntent.getActivity(context, target.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(row.displayTitle(context.getString(R.string.new_chat))).setContentIntent(pending)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        try { manager.notify(target, 1, notification) } catch (_: SecurityException) { return }
        seen += key
        if (seen.size > 256) seen.remove(seen.first())
    }
}
