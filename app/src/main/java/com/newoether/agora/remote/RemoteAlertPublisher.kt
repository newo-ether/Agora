package com.newoether.agora.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.service.EXTRA_ALERT_CATEGORY
import kotlinx.coroutines.flow.MutableStateFlow

internal const val ALERT_ID = 1
internal const val COMPLETED_ID = 2
private const val INTERACTION_CHANNEL = "agora_remote_interactions"
private const val EXTRA_EVENT = "com.newoether.agora.remote.event"

/** Only the actually presented Remote conversation should suppress its own notification. */
internal object PresentedRemote {
    private data class Visit(val owner: Any, val target: String?, val status: RemoteSessionStatus?)
    private val visible = MutableStateFlow<Visit?>(null)
    val target get() = visible.value?.target
    fun show(owner: Any, turn: Pair<String, RemoteSessionStatus?>?) {
        visible.value = Visit(owner, turn?.first, turn?.second)
    }
    fun hide(owner: Any) {
        val current = visible.value
        if (current?.owner === owner) visible.compareAndSet(current, null)
    }
    suspend fun observe(onChange: (String?) -> Unit) { visible.collect { onChange(it?.target) } }
    suspend fun observeTurns(onTurn: (String, RemoteSessionStatus) -> Unit) {
        visible.collect { if (it?.target != null && it.status != null) onTurn(it.target, it.status) }
    }
}

internal fun remoteIntent(context: Context, target: String): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        action = "com.newoether.agora.REMOTE." + remoteAlertHash(target)
        putExtra(MainActivity.EXTRA_CONVERSATION_ID, target)
    }
    return PendingIntent.getActivity(context, 0, intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

internal class RemoteAlertPublisher(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Drop both completions and interactions on unpair, even if the service was killed. */
    fun retainDevices(addresses: Collection<String>) {
        val known = addresses.map(::remoteAlertHash).toSet()
        runCatching {
            for (item in manager.activeNotifications) {
                val tag = item.tag?.takeIf { it.startsWith(REMOTE_TARGET) } ?: continue
                if (item.id != ALERT_ID && item.id != COMPLETED_ID) continue
                if (tag.removePrefix(REMOTE_TARGET).substringBefore('/') !in known) manager.cancel(tag, item.id)
            }
        }
    }

    fun ledger(deviceName: (String) -> String): RemoteAlertLedger {
        val posted = runCatching {
            manager.activeNotifications.mapNotNull { old ->
                val tag = old.tag?.takeIf { it.startsWith(REMOTE_TARGET) && old.id == ALERT_ID }
                    ?: return@mapNotNull null
                old.notification.extras.getString(EXTRA_EVENT)?.let { tag to it }
            }.toMap()
        }.getOrDefault(emptyMap())
        return RemoteAlertLedger(
            publish = { target, event, source, approval ->
                post(target, event, deviceName(target.removePrefix(REMOTE_TARGET).substringBefore('/')), source, approval)
            },
            cancel = { tag -> runCatching { manager.cancel(tag, ALERT_ID) } },
            posted = posted,
        )
    }

    private fun post(target: String, event: String, device: String, source: String, approval: Boolean): Boolean {
        val notifications = NotificationManagerCompat.from(context)
        if (!notifications.areNotificationsEnabled()) return false
        val title = context.getString(if (approval) R.string.alerts_remote_approval else R.string.alerts_remote_question)
        val client = context.getString(remoteSourceNameRes(source))
        val channel = NotificationChannel(INTERACTION_CHANNEL, context.getString(R.string.remote_title),
            NotificationManager.IMPORTANCE_HIGH)
        notifications.createNotificationChannel(channel)
        if (manager.getNotificationChannel(INTERACTION_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }
        val alert = NotificationCompat.Builder(context, INTERACTION_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(listOf(device, client).filter { it.isNotBlank() }.joinToString(" · "))
            .setContentIntent(remoteIntent(context, target))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addExtras(Bundle().apply {
                putString(EXTRA_ALERT_CATEGORY, NotificationCategory.REMOTE.name)
                putString(EXTRA_EVENT, event)
            }).build()
        return try {
            notifications.cancel(target, COMPLETED_ID)
            notifications.notify(target, ALERT_ID, alert)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
