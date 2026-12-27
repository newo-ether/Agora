package com.newoether.agora.remote

import com.newoether.agora.util.ShellCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable

@Serializable
internal data class RemoteInteractionFeed(val sources: List<RemoteInteractionSource>) {
    fun validated() = apply {
        require(sources.size <= 32 && sources.distinctBy { it.id }.size == sources.size)
        for (source in sources) {
            require(source.id.matches(Regex("[a-z][a-z0-9-]{0,63}")))
            require(source.nativeScopeId.length <= 512 && source.nativeScopeId.none { it.isISOControl() })
            require(source.pending.isEmpty() || source.nativeScopeId.isNotBlank())
            require(source.pending.size <= 256 && source.pending.distinctBy { it.sessionId }.size == source.pending.size)
            for (item in source.pending) {
                require(item.sessionId.isNotBlank() && item.sessionId.length <= 512 &&
                    item.sessionId !in listOf(".", "..") && item.sessionId.none { it.isISOControl() || it == '/' || it == '\\' })
                require(item.eventId.length in 1..256 && item.eventId.none { it.isISOControl() })
            }
        }
    }
}

@Serializable
internal data class RemoteInteractionSource(
    val id: String,
    val nativeScopeId: String = "",
    val pending: List<RemotePendingAlert>,
    val partial: Boolean = false,
)

@Serializable
internal data class RemotePendingAlert(val sessionId: String, val eventId: String, val approval: Boolean = false)

internal const val REMOTE_TARGET = "@filo/"
internal const val MONITOR_TARGET = REMOTE_TARGET + "monitor"
internal fun remoteAlertHash(value: String) = ShellCrypto.sha256Hex(value.toByteArray())

/** Keep routing data out of notification tags, intents and system logs. Never route by title. */
internal fun alertTarget(device: String, source: String, scope: String, session: String) =
    REMOTE_TARGET + listOf(remoteAlertHash(device), source, remoteAlertHash(scope), remoteAlertHash(session)).joinToString("/")

internal fun RemoteState.notificationTarget(id: String) =
    alertTarget(deviceId.orEmpty(), selectedAdapter.id, selectedAdapter.nativeScopeId, id)

/** Older gateways expose catalog and status endpoints only. Limit their polling rate and
 * isolate adapter failures so reconnecting one terminal cannot suppress the other clients. */
internal class RemoteInteractionReader(private val client: FiloClient) {
    private var compatiblePolls = 0
    val intervalMs: Long get() = if (compatiblePolls > 0) 15_000L else 5_000L

    suspend fun next(): RemoteInteractionFeed {
        if (compatiblePolls == 0) {
            try {
                return client.interactions()
            } catch (e: FiloHttpException) {
                if (e.status !in setOf(404, 405, 501, 503)) throw e
                compatiblePolls = 8
            }
        }
        compatiblePolls--
        client.connect()
        val slots = Semaphore(3)
        val rows = coroutineScope {
            client.adapters.orEmpty().filter { !it.legacy && it.capabilities.history && it.capabilities.live &&
                it.nativeScopeId.isNotBlank() }.map { adapter ->
                async {
                    val source = RemoteInteractionSource(adapter.id, adapter.nativeScopeId, emptyList())
                    try {
                        slots.withPermit {
                            val scoped = client.scoped(RemoteAccessPath(adapter.id, nativeScopeId = adapter.nativeScopeId))
                            legacyRoster(source, scoped::sessions, scoped::statuses)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        source.copy(partial = true)
                    }
                }
            }.awaitAll()
        }
        return RemoteInteractionFeed(rows).validated()
    }
}

internal suspend fun legacyRoster(
    source: RemoteInteractionSource,
    list: suspend (String?) -> RemoteSessionPage,
    statuses: suspend (List<String>) -> List<RemoteSessionStatus>,
): RemoteInteractionSource {
    val pending = linkedMapOf<String, RemotePendingAlert>()
    val seen = mutableSetOf<String?>()
    var cursor: String? = null
    try {
        while (seen.size < 32 && seen.add(cursor)) {
            val page = list(cursor)
            for (alert in legacyPending(page, statuses)) {
                if (pending.size >= 256) return source.copy(pending = pending.values.toList(), partial = true)
                pending.putIfAbsent(alert.sessionId, alert)
            }
            cursor = page.nextCursor?.takeIf { it.isNotEmpty() } ?:
                return source.copy(pending = pending.values.toList())
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Incomplete history cannot retire a pending alert from a page that was not read.
    }
    return source.copy(pending = pending.values.toList(), partial = true)
}

internal suspend fun legacyPending(page: RemoteSessionPage, statuses: suspend (List<String>) -> List<RemoteSessionStatus>):
    List<RemotePendingAlert> {
    val known = page.statuses.associateBy { it.id }.toMutableMap()
    val ids = page.sessions.distinctBy { it.id }.filter { row ->
        val status = known[row.id]
        row.access?.capabilities?.live != false && status?.requestId.isNullOrBlank() &&
            (status?.activeTurnId != null || status?.status == "active" || row.status == "active" ||
                status?.status == null && row.access?.capabilities?.live == true)
    }.map { it.id }
    for (chunk in ids.chunked(12)) {
        statuses(chunk).forEach { if (it.id in chunk) known[it.id] = it }
    }
    return page.sessions.distinctBy { it.id }.mapNotNull { row ->
        if (row.access?.capabilities?.live == false) return@mapNotNull null
        val item = known[row.id] ?: return@mapNotNull null
        val request = item.requestId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        RemotePendingAlert(row.id, remoteAlertHash(request), item.approval)
    }
}
