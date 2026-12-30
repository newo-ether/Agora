package com.newoether.agora.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.newoether.agora.R
import kotlinx.coroutines.*

/** Completion alerts for previously observed turns. The service owns all pending interactions. */
internal class RemoteTurnNotifications(private val context: Context, private val enabled: () -> Boolean) {
    private val seen = linkedSetOf<String>()

    fun watch(scope: CoroutineScope, read: () -> RemoteState, visible: () -> Boolean,
        clientFor: (RemoteState) -> FiloClient?, update: (List<RemoteSessionStatus>) -> Unit) = scope.launch {
        while (isActive) {
            delay(4000)
            if (!enabled()) continue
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
                    if (status.shouldNotifyCompletion(prior, showing)) {
                        publish(target, "turn/" + status.completedTurnId, row)
                    }
                }
                update(results)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* No reachable, authenticated status. */ }
        }
    }

    private fun publish(target: String, event: String, row: RemoteSession) {
        val key = "$target/$event"
        if (!enabled() || key in seen) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val title = context.getString(R.string.response_ready_channel_name)
        manager.createNotificationChannel(NotificationChannel("agora_completed", title, NotificationManager.IMPORTANCE_HIGH))
        val notification = NotificationCompat.Builder(context, "agora_completed")
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(row.displayTitle(context.getString(R.string.new_chat)))
            .setContentIntent(remoteIntent(context, target))
            .addExtras(android.os.Bundle().apply {
                putString(com.newoether.agora.service.EXTRA_ALERT_CATEGORY,
                    com.newoether.agora.data.NotificationCategory.REMOTE.name)
            })
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        try { manager.notify(target, COMPLETED_ID, notification) } catch (_: SecurityException) { return }
        seen += key
        if (seen.size > 256) seen.remove(seen.first())
    }
}

internal fun RemoteSessionStatus.shouldNotifyCompletion(prior: RemoteSessionStatus?, showing: Boolean): Boolean =
    !showing && !silentCompletion && requestId == null && completedTurnId != null &&
        prior?.id == id && completedTurnId == prior.activeTurnId
