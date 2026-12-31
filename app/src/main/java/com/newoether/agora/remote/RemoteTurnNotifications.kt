package com.newoether.agora.remote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.newoether.agora.R
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One monitor per paired connection. Neither discovery nor publication needs a Remote screen. */
internal class RemoteTurnNotifications(
    private val context: Context, private val base: FiloClient, private val slots: Semaphore,
    private val enabled: () -> Boolean,
) {
    private class Watch(val route: RemoteAccessPath) {
        var pending = emptySet<String>()
        var job: Job? = null
        var cursor: String? = null
    }

    private val prefix = REMOTE_TARGET + remoteAlertHash(base.address) + "/"
    private val watches = mutableMapOf<String, Watch>()
    private val active = linkedMapOf<String, RemoteSessionStatus>()
    private val seen = linkedSetOf<String>()

    // A short turn can begin in the foreground and finish after the user leaves,
    // before the next catalog sample. A completion already viewed stays silent.
    fun presented(target: String, status: RemoteSessionStatus) {
        if (!target.startsWith(prefix)) return
        remember(target, status)
    }

    private fun remember(target: String, status: RemoteSessionStatus) {
        val previous = active[target]
        if (previous?.activeTurnId != null && previous.activeTurnId == status.completedTurnId) {
            active.remove(target)
        }
        if (!status.activeTurnId.isNullOrBlank() && status.activeTurnId != status.completedTurnId) {
            active[target] = status
            if (active.size > 256) active.remove(active.keys.first())
        }
    }

    fun clear() {
        watches.values.forEach { it.job?.cancel() }
        watches.clear()
        active.clear()
    }

    /** Slow catalogs must not postpone questions, approvals or other devices. */
    suspend fun refresh(feed: RemoteInteractionFeed) {
        val scope = CoroutineScope(currentCoroutineContext())
        val sources = feed.sources.filter { RemoteSource.find(it.id) != null }.associateBy { it.id }
        for ((id, watch) in watches.toMap()) {
            val fresh = sources[id]
            if (fresh?.partial == true && fresh.nativeScopeId.isBlank()) {
                watch.job?.cancel()
                continue
            }
            if (fresh?.nativeScopeId != watch.route.nativeScopeId) {
                watch.job?.cancel()
                watches.remove(id)
                active.keys.removeAll { it.startsWith("$prefix$id/") }
            }
        }
        for (source in sources.values) {
            if (source.nativeScopeId.isBlank()) continue
            val watch = watches.getOrPut(source.id) {
                Watch(RemoteAccessPath(source.id, nativeScopeId = source.nativeScopeId))
            }
            watch.pending = source.pending.mapTo(hashSetOf()) { it.sessionId }
            if (watch.job?.isActive == true) continue
            watch.job = scope.launch {
                try {
                    slots.withPermit {
                        withTimeoutOrNull(12_000L) { sample(watch) }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* No inference from missing or unavailable metadata. */ }
            }
        }
    }

    private suspend fun sample(watch: Watch) {
        val client = base.scoped(watch.route)
        val page = client.sessions()
        applyPage(client, watch, page)
        // Revisit a displaced active row without walking an entire library per poll.
        val path = prefix + watch.route.adapterId + "/"
        val recent = page.sessions.mapTo(hashSetOf()) { it.id }
        if (page.nextCursor == null || active.none { it.key.startsWith(path) && it.value.id !in recent }) {
            watch.cursor = null
            return
        }
        val cursor = watch.cursor ?: page.nextCursor
        watch.cursor = null
        val older = client.sessions(cursor)
        applyPage(client, watch, older)
        watch.cursor = older.nextCursor?.takeUnless { it == cursor }
    }

    private suspend fun applyPage(client: FiloClient, watch: Watch, page: RemoteSessionPage) {
        currentCoroutineContext().ensureActive()
        if (!enabled() || watches[watch.route.adapterId] !== watch) return
        val statuses = page.statuses.associateBy { it.id }
        val lookup = linkedMapOf<String, RemoteSession>()
        for (row in page.sessions) {
            val access = row.access ?: continue
            if (!access.capabilities.live || !access.matchesScope(watch.route.nativeScopeId)) continue
            val status = statuses[row.id]
            val target = alertTarget(base.address, watch.route.adapterId, watch.route.nativeScopeId, row.id)
            if (status != null) accept(watch, target, row, status)
            // Some gateways include a state but reserve the turn IDs for the status route.
            if (lookup.size < 12 && status?.activeTurnId == null && status?.completedTurnId == null &&
                (target in active || (status?.status ?: row.status) in setOf("active", "running"))) {
                lookup[row.id] = row
            }
        }
        if (lookup.isEmpty()) return
        val details = client.statuses(lookup.keys.toList())
        currentCoroutineContext().ensureActive()
        if (!enabled() || watches[watch.route.adapterId] !== watch) return
        for (status in details) {
            val row = lookup[status.id] ?: continue
            val target = alertTarget(base.address, watch.route.adapterId, watch.route.nativeScopeId, row.id)
            accept(watch, target, row, status)
        }
    }

    private fun accept(watch: Watch, target: String, row: RemoteSession, status: RemoteSessionStatus) {
        if (row.id !in watch.pending && status.shouldNotifyCompletion(active[target], PresentedRemote.target == target)) {
            publish(target, "turn/" + status.completedTurnId, row)
        }
        remember(target, status)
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
