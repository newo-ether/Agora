package com.newoether.agora.remote.tools

import com.newoether.agora.remote.*
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable

internal data class ToolDevice(
    val pairing: String,
    val name: String,
    val sources: List<RemoteAdapter> = emptyList(),
    val online: Boolean = false,
    val checkedAt: String? = null,
)

@Serializable
internal data class RemoteTarget(
    val pairing: String, val adapter: String, val scope: String,
    val id: String, val canonical: String,
)

internal data class ToolSessionRow(
    val target: RemoteTarget,
    val title: String,
    val updated: Long,
    val status: String?,
    val agentName: String?,
    val parentId: String? = null,
    val authorizedParent: RemoteTarget? = null,
) {
    fun displayTitle(runtime: RemoteRuntime? = null): String =
        agentName ?: runtime?.title?.takeUnless { it.isBlank() || it == target.id }?.take(160) ?: title
}
internal data class SessionSlice(val rows: List<ToolSessionRow>, val next: String?, val scope: String)
internal data class VerifiedRemote(
    val device: ToolDevice,
    val adapter: RemoteAdapter,
    val client: FiloClient,
    val page: RemoteConversationPage,
    val grant: RemoteCapabilities,
    val fields: RemoteBodyFields = RemoteBodyFields(),
)

/** Independent of screen selection and viewed markers. A cached descriptor is display-only. */
internal class RemoteToolDirectory(
    private val connections: RemoteConnectionStore,
    private val createClient: (String, String) -> FiloClient = { address, token -> FiloClient(address, token) },
) {
    private val checks = Semaphore(3)
    private val cache = ConcurrentHashMap<String, ToolDevice>()

    private fun RemoteConnection.device() = ToolDevice(
        toolPairingKey, remoteDeviceName(name).take(80).ifBlank { "Remote device" },
    )

    private suspend fun connect(saved: RemoteConnection): Pair<ToolDevice, FiloClient> = checks.withPermit {
        val base = createClient(saved.endpoint, saved.token)
        withTimeoutOrNull(8_000) { base.connect() } ?: offline()
        val device = saved.device().copy(sources = base.adapters.orEmpty(), online = true, checkedAt = Instant.now().toString())
        cache[saved.toolPairingKey] = device
        device to base
    }

    suspend fun devices(selected: Set<String>, refresh: Boolean): List<ToolDevice> = coroutineScope {
        val saved = connections.load()
        cache.keys.retainAll(saved.map { it.toolPairingKey }.toSet())
        saved.filter { it.toolPairingKey in selected }.map { connection ->
            async {
                val prior = cache[connection.toolPairingKey]
                if (!refresh && prior != null) return@async prior
                try {
                    connect(connection).first
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    connection.device().copy(sources = prior?.sources.orEmpty(), checkedAt = Instant.now().toString())
                        .also { cache[connection.toolPairingKey] = it }
                }
            }
        }.awaitAll()
    }

    suspend fun requirePairing(pairing: String) =
        connections.load().singleOrNull { it.toolPairingKey == pairing && pairing.isNotBlank() } ?: stale()

    private suspend fun route(pairing: String, adapterId: String, scope: String?): Triple<ToolDevice, RemoteAdapter, FiloClient> {
        val saved = requirePairing(pairing)
        val (device, client) = connect(saved)
        val adapter = device.sources.singleOrNull { it.id == adapterId && it.verifiedSource != null } ?: stale()
        if (adapter.nativeScopeId.isBlank() || scope != null && remoteKey(adapter.nativeScopeId) != scope) stale()
        if (adapter.status != RemoteDeviceStatus.CONNECTED) offline()
        if (!adapter.capabilities.history) throw RemoteToolFailure("unsupported")
        return Triple(device, adapter, client)
    }

    suspend fun sessions(pairing: String, adapter: String, cursor: String?): SessionSlice {
        val (_, source, base) = route(pairing, adapter, null)
        val scope = remoteKey(source.nativeScopeId)
        val page = base.scoped(RemoteAccessPath(adapter, null, source.nativeScopeId)).sessions(cursor)
        val rows = page.sessions.mapNotNull { row ->
            val access = row.access?.takeIf { it.matchesScope(source.nativeScopeId) && it.capabilities.history } ?: return@mapNotNull null
            val target = RemoteTarget(pairing, adapter, scope, row.id, access.canonicalSessionRef)
            ToolSessionRow(target, row.title.takeUnless { it == row.id }.orEmpty().take(160), row.updatedAt,
                page.statuses.firstOrNull { it.id == row.id }?.status ?: row.status,
                row.agentName?.takeIf { row.parentId != null && it.isNotBlank() }?.take(160), row.parentId)
        }.distinctBy { it.target.canonical }
        val related = rows.map { row ->
            val parent = row.parentId?.takeIf { it != row.target.id }?.let { parentId ->
                rows.singleOrNull { it.target.id == parentId }?.target
            }
            row.copy(authorizedParent = parent)
        }
        return SessionSlice(related, page.nextCursor, scope)
    }

    suspend fun inspect(
        target: RemoteTarget, cursor: String? = null, roles: String? = null, limit: Int = 8,
        previous: VerifiedRemote? = null, statusOnly: Boolean = false, query: String? = null,
    ): VerifiedRemote {
        val (device, source, base) = previous?.let { Triple(it.device, it.adapter, it.client) }
            ?: route(target.pairing, target.adapter, target.scope)
        val path = RemoteAccessPath(source.id, null, source.nativeScopeId)
        val client = base.scoped(path)
        val result = if (statusOnly) client.historyBodies(target.id, null, null, 1)
            else if (roles == null) RemoteBodyPage(client.conversation(target.id, cursor))
            else if (source.bodyHistory && query != null) client.searchBodies(target.id, cursor, roles, limit, query)
            else client.historyBodies(target.id, cursor, roles.takeIf { source.bodyHistory }, limit)
        val page = result.page
        val access = page.access?.takeIf {
            it.matchesScope(path.nativeScopeId) && it.canonicalSessionRef == target.canonical
        } ?: stale()
        val grant = access.capabilities.intersect(source.capabilities)
        if (!grant.history) throw RemoteToolFailure("unsupported")
        return VerifiedRemote(device, source, base.scoped(path.copy(binding = access.binding)), page, grant, result.fields)
    }
}
