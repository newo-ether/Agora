package com.newoether.agora.service

import android.app.NotificationManager
import android.content.Context
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import java.util.concurrent.ConcurrentHashMap

/**
 * The automation lease is exclusive per conversation and also covers the foreground send bridge.
 * Bind at admission, then copy the category into each prompt. A deferred question can outlive
 * its generation or be followed by a manual turn in the very same conversation.
 */
internal object NotificationOrigins {
    private val tasks = ConcurrentHashMap<String, Int>()

    fun category(conversationId: String?): NotificationCategory =
        if (conversationId != null && tasks.containsKey(conversationId)) NotificationCategory.TASK
        else NotificationCategory.LOCAL

    suspend fun <T> during(conversationId: String, requestKind: String, run: suspend () -> T): T {
        if (requestKind != "task" && requestKind != "loop") return run()
        tasks.merge(conversationId, 1, Int::plus)
        return try { run() } finally {
            tasks.computeIfPresent(conversationId) { _, count -> if (count == 1) null else count - 1 }
        }
    }
}

internal const val EXTRA_ALERT_CATEGORY = "com.newoether.agora.alertCategory"

/** Never cancel the mandatory status of an active Android foreground service. */
internal fun clearDisabledCompletions(context: Context, options: NotificationOptions) {
    val manager = context.getSystemService(NotificationManager::class.java)
    runCatching {
        for (item in manager.activeNotifications) {
            val origin = item.notification.extras.getString(EXTRA_ALERT_CATEGORY) ?: continue
            val category = NotificationCategory.entries.firstOrNull { it.name == origin } ?: continue
            if (!options[category]) manager.cancel(item.tag, item.id)
        }
    }
}
