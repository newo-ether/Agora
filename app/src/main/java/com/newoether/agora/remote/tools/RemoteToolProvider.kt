package com.newoether.agora.remote.tools

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.remote.*
import com.newoether.agora.tool.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.*

internal data class RemoteToolAccess(val revision: String?, val effect: RunEffectIdentity?)

internal data class RemoteConsent(
    val action: String, val owner: String, val device: String,
    val source: String, val title: String, val detail: String,
)

internal class ToolReferences<T>(private val limit: Int) {
    private val values = linkedMapOf<String, Pair<Long, T>>()

    @Synchronized
    fun put(key: String, item: T, lifetimeSeconds: Long = 1800) {
        values.remove(key)
        values[key] = (System.nanoTime() + lifetimeSeconds * 1_000_000_000L) to item
        if (values.size > limit) values.remove(values.keys.first())
    }

    @Synchronized
    fun get(key: String, consume: Boolean = false): T? {
        val entry = if (consume) values.remove(key) else values[key]
        return entry?.takeIf { System.nanoTime() < it.first }?.second
    }
}

internal data class RemotePageRef(
    val query: String, val nativeCursor: String?, val offset: Int, val signature: String?,
    val anchor: String? = null, val fence: String? = null, val recent: List<String> = emptyList(),
)

internal data class RemoteInputState(
    val conversation: String, val signature: String, val deadline: Long = System.nanoTime() + 120_000_000_000L,
)

internal fun RemoteInputState?.verifyState(id: String, current: String, now: Long = System.nanoTime()) {
    val reason = when {
        this == null || id != conversation -> "state_unavailable"
        now - deadline >= 0 -> "state_expired"
        signature != current -> "state_changed"
        else -> return
    }
    throw RemoteToolFailure("stale_target", "refresh", reason)
}

internal class RemoteToolHandles {
    val conversations = ToolReferences<ToolSessionRow>(2048)
    val pages = ToolReferences<RemotePageRef>(256)
    val anchors = ToolReferences<String>(2048)
    val texts = ToolReferences<RemoteTextRef>(256)
    val states = ToolReferences<RemoteInputState>(256)
    val mutations = Mutex()
}

internal class RemoteToolProvider(
    private val store: RemoteToolStore,
    private val directory: RemoteToolDirectory,
    private val receipts: RemoteToolReceipts,
    private val confirm: suspend (RemoteConsent) -> Boolean,
    private val enabledForChat: (String) -> Boolean,
    private val sourceName: (String) -> String,
) : ScopedToolProvider<RemoteToolAccess>(ToolProjection.remote) {
    private val handles = RemoteToolHandles()

    private suspend fun awaitConsent(request: RemoteConsent, check: () -> Unit) = coroutineScope {
        val revoked = async(start = CoroutineStart.UNDISPATCHED) {
            combine(store.state, store.connections.revision) { _, _ ->
                try { check(); null } catch (failure: RemoteToolFailure) { failure }
            }.first { it != null }
        }
        val response = async { confirm(request) }
        try {
            select {
                revoked.onAwait { throw requireNotNull(it) }
                response.onAwait { it }
            }
        } finally {
            response.cancel()
            revoked.cancel()
        }
    }

    override fun definitions(ctx: RemoteToolAccess): List<ToolDefinition> =
        if (ctx.revision != null && ctx.revision == store.revision()) RemoteToolCatalog.definitions else emptyList()

    override fun handles(name: String) = name == RemoteToolCatalog.SEARCH || name == RemoteToolCatalog.CALL

    override fun presentationMetadata(name: String, arguments: String?): ToolPresentationMetadata? {
        if (name != RemoteToolCatalog.CALL) return null
        return RemoteToolCatalog.presentationName(arguments)?.let { ToolPresentationMetadata(displayName = it) }
    }

    override suspend fun execute(name: String, arguments: String, ctx: RemoteToolAccess) =
        executeOneShotResult(name, arguments, ctx).text

    override suspend fun executeOneShotResult(name: String, arguments: String, ctx: RemoteToolAccess): ToolExecutionResult =
        withContext(Dispatchers.Default) {
            try {
                val effect = ctx.effect ?: throw RemoteToolFailure("invalid_context")
                val args = RemoteToolCatalog.parse(name, arguments)
                val action = if (name == RemoteToolCatalog.CALL) args.string("name") else name
                val initial = store.state.value
                val settings = initial.settings
                val pairingRevision = store.connections.revision.value
                fun checkAccess() {
                    val now = store.state.value
                    if (!now.settings.enabled || !enabledForChat(effect.conversationId))
                        throw RemoteToolFailure("disabled")
                    if (now.settings.deviceKeys.isEmpty() || now.settings.policy(action) == RemotePolicy.DENY) denied()
                    if (ctx.revision == null) throw RemoteToolFailure("invalid_context")
                    if (ctx.revision != store.revision() || now.scopeRevision != initial.scopeRevision ||
                        pairingRevision != store.connections.revision.value || now.epoch(action) != initial.epoch(action)) stale()
                }
                checkAccess()
                val data = if (name == RemoteToolCatalog.SEARCH) {
                    val matches = RemoteToolCatalog.search(args.string("query"), settings)
                    buildJsonObject { put("tools", JsonArray(matches.values.toList())) }
                } else {
                    val session = RemoteToolSession(
                        effect, requireNotNull(ctx.revision), initial, directory, handles, receipts,
                        { awaitConsent(it, ::checkAccess) }, ::checkAccess, sourceName,
                        { store.state.value.settings.policy(it) },
                    )
                    session.call(action, args.getValue("arguments").jsonObject)
                }
                checkAccess()
                val text = buildJsonObject { put("ok", true); put("data", data) }.toString()
                ToolExecutionResult(text, structuredContent = text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = when (e) {
                    is RemoteToolFailure -> e
                    is FiloHttpException -> when (e.status) {
                        401, 403, 404 -> RemoteToolFailure("not_found")
                        409 -> RemoteToolFailure("stale_target", "refresh")
                        else -> RemoteToolFailure("temporarily_unavailable", "refresh")
                    }
                    is java.io.IOException -> RemoteToolFailure("offline", "refresh")
                    else -> RemoteToolFailure("temporarily_unavailable", "refresh")
                }
                val text = buildJsonObject {
                    put("ok", false)
                    put("error", buildJsonObject {
                        put("code", reason.code)
                        put("message", "Remote: " + reason.code.replace('_', ' ') + ".")
                        put("next", reason.next)
                        reason.reason?.let { put("reason", it) }
                    })
                }.toString()
                ToolExecutionResult(text, structuredContent = text, isError = true)
            }
        }
}
