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
    val discovered = ToolReferences<Set<String>>(128)
    val conversations = ToolReferences<ToolSessionRow>(2048)
    val pages = ToolReferences<RemotePageRef>(256)
    val anchors = ToolReferences<String>(2048)
    val texts = ToolReferences<RemoteTextRef>(256)
    val states = ToolReferences<RemoteInputState>(256)
    val mutations = Mutex()

    @Synchronized
    fun discover(run: String, names: Set<String>) {
        discovered.put(run, discovered.get(run).orEmpty() + names, 3600)
    }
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

    private suspend fun awaitConsent(request: RemoteConsent, revision: String) = coroutineScope {
        val revoked = async(start = CoroutineStart.UNDISPATCHED) {
            combine(store.state, store.connections.revision) { _, _ -> store.revision() }.first { it != revision }
        }
        val response = async { confirm(request) }
        try {
            select {
                revoked.onAwait { denied() }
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
                val effect = ctx.effect ?: denied()
                val revision = ctx.revision ?: denied()
                fun checkAccess() {
                    if (revision != store.revision() || !enabledForChat(effect.conversationId)) denied()
                }
                checkAccess()
                val args = RemoteToolCatalog.parse(name, arguments)
                val settings = store.state.value.settings
                val run = remoteKey(revision, effect.conversationId, effect.runId, effect.ownerToken.toString())
                val data = if (name == RemoteToolCatalog.SEARCH) {
                    val matches = RemoteToolCatalog.search(args.string("query"), settings)
                    handles.discover(run, matches.keys)
                    buildJsonObject { put("tools", JsonArray(matches.values.toList())) }
                } else {
                    val action = args.string("name")
                    if (action !in handles.discovered.get(run).orEmpty() || settings.policy(action) == RemotePolicy.DENY) denied()
                    val session = RemoteToolSession(
                        effect, revision, settings, directory, handles, receipts,
                        { awaitConsent(it, revision) }, ::checkAccess, sourceName,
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
