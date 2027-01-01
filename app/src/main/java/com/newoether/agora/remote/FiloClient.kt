package com.newoether.agora.remote

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
private data class RemoteModels(val models: List<RemoteModel>)
@Serializable
private data class FiloInfo(
    val protocolVersion: Int, val agent: String = "", val sessionMode: String = "",
    val messageDelivery: String = "", val outputMode: String = "", val device: String = "",
    val supportsLazyMessages: Boolean = false,
    val desktop: JsonObject? = null,
    val extensions: JsonObject? = null,
    val adapters: List<RemoteAdapter>? = null,
    val sources: List<RemoteAdapter>? = null,
)
@Serializable
private data class SendInput(val text: String, val clientId: String, val attachments: List<String> = emptyList())
@Serializable
private data class SendResult(val turnId: String, val clientId: String)
// createSessionResponse: the full session spread plus the first-turn receipt.
@Serializable
private data class CreateResult(val id: String, val title: String, val cwd: String, val updatedAt: Long,
    val status: String? = null, val turnId: String = "", val clientId: String,
    val access: RemoteSessionAccess? = null, val kind: String = "", val state: String = "", val messageId: String = "")

private fun RemoteSendReceipt.validated(expected: String) = apply {
    require(clientId == expected && clientId.isNotBlank() && turnId.length <= 1024 && messageId.length <= 1024 &&
        (kind == "" && state == "" && turnId.isNotBlank() ||
            kind == "submitted_observed" && state in setOf("submitted", "observed", "unconfirmed") &&
            (state != "observed" || turnId.isNotBlank() || messageId.isNotBlank())))
}

@Serializable
private data class FiloError(val code: String? = null, val error: String? = null)

internal class FiloHttpException(val status: Int, val code: String? = null, val detail: String? = null) : IOException("Filo HTTP $status")
internal class FiloStreamException(val detail: String? = null, val code: String? = null) : IOException("Filo could not read the native session")
internal fun remoteErrorDetail(error: Exception): String? = when (error) {
    is FiloHttpException -> error.detail
    is FiloStreamException -> error.detail
    is RemoteAttachmentException -> error.message
    else -> null
}
internal fun remoteErrorCode(error: Exception): String? = when (error) {
    is FiloHttpException -> error.code
    is FiloStreamException -> error.code
    else -> null
}
internal class FiloInputException : IllegalArgumentException("Invalid Filo message")
internal class FiloConfigurationException : IllegalArgumentException("Invalid Filo connection")
internal enum class RemoteFailure { NETWORK, AUTHENTICATION, CONFIGURATION, PROTOCOL, SERVICE, STORAGE, SESSION_BUSY, CONTENT_TOO_LARGE, UNKNOWN }

internal fun classifyRemoteFailure(error: Exception): RemoteFailure = when (error) {
    is RemoteContentLimitException -> RemoteFailure.CONTENT_TOO_LARGE
    is RemoteStorageException -> RemoteFailure.STORAGE
    is RemoteAttachmentException -> RemoteFailure.STORAGE
    is com.newoether.agora.util.ConchAuthenticationException -> RemoteFailure.AUTHENTICATION
    is com.newoether.agora.util.ConchServiceException -> RemoteFailure.SERVICE
    is com.newoether.agora.util.ConchChannelException -> RemoteFailure.PROTOCOL
    is FiloConfigurationException, is FiloInputException -> RemoteFailure.CONFIGURATION
    is FiloStreamException -> RemoteFailure.SERVICE
    is FiloHttpException -> when {
        error.status == 409 && error.code == "session_busy" -> RemoteFailure.SESSION_BUSY
        error.status == 401 || error.status == 403 -> RemoteFailure.AUTHENTICATION
        else -> RemoteFailure.SERVICE
    }
    is IllegalArgumentException -> RemoteFailure.PROTOCOL
    is IOException -> RemoteFailure.NETWORK
    else -> RemoteFailure.UNKNOWN
}

/** A dedicated transport: credentials, redirects and retries never enter the provider client. */
internal class FiloClient(
    address: String,
    private val token: String,
    private val calls: Call.Factory = OkHttpClient.Builder()
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        // Conch closes idle connections at 120s, so pooled ones must expire earlier. Without this
        // the encrypted path reuses a dead socket and the POST cannot be replayed safely.
        .connectionPool(okhttp3.ConnectionPool(5, 45, TimeUnit.SECONDS))
        .addInterceptor(com.newoether.agora.util.ConchEncryptedHttp(token))
        .callTimeout(30, TimeUnit.SECONDS).build(),
    private val mutationTimeoutMillis: Long = 210_000,
    private val accessPath: RemoteAccessPath? = null,
    private val transportIdentity: Any = Any(),
) {
    private val endpoint = try { address.trim().toHttpUrl().also {
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null &&
            it.fragment == null && it.encodedPath == "/")
        require(token.matches(Regex("[a-fA-F0-9]{64}")))
    } } catch (_: IllegalArgumentException) { throw FiloConfigurationException() }
    val address: String get() = endpoint.toString()
    val attachmentScope by lazy {
        com.newoether.agora.util.ShellCrypto.sha256Hex(remoteIdentity(address, token).toByteArray())
    }
    private val json = Json { ignoreUnknownKeys = true }
    var adapters: List<RemoteAdapter>? = null
        private set
    /** Scoped clients share the existing transport, but capture one immutable request route. */
    fun scoped(path: RemoteAccessPath): FiloClient = FiloClient(address, token, calls,
        mutationTimeoutMillis, accessPath = path, transportIdentity = transportIdentity)
    fun sharesTransport(other: FiloClient): Boolean = transportIdentity === other.transportIdentity
    private fun decodeError(text: String): FiloError {
        val error = runCatching { json.decodeFromString<FiloError>(text) }.getOrNull() ?: return FiloError()
        return error.copy(code = error.code?.takeIf { it.matches(Regex("[a-z][a-z0-9_]{0,63}")) }, error = error.error?.replace(token, "[redacted]")
            ?.filter { !it.isISOControl() || it == '\n' }?.trim()?.take(2048)?.takeIf { it.isNotBlank() })
    }
    private fun httpError(response: Response, text: String = response.body.source().readRemoteResponse()): FiloHttpException {
        val error = decodeError(text)
        return FiloHttpException(response.code, error.code, error.error)
    }
    // A server can close an idle pooled connection just before its next use. GETs can
    // recover on a fresh connection; native mutations keep the non-retrying transport.
    private val readCalls: Call.Factory = (calls as? OkHttpClient)?.newBuilder()
        ?.retryOnConnectionFailure(calls.interceptors.none { it is com.newoether.agora.util.ConchEncryptedHttp })?.build() ?: calls
    // Filo allows 180 seconds for cold executor readiness and native mutation acknowledgement.
    // Both the socket read and whole-call deadline must outlive that inner operation.
    private val mutationCalls: Call.Factory = (calls as? OkHttpClient)?.newBuilder()
        ?.retryOnConnectionFailure(false)?.followRedirects(false)?.followSslRedirects(false)
        ?.readTimeout(mutationTimeoutMillis, TimeUnit.MILLISECONDS)
        ?.callTimeout(mutationTimeoutMillis, TimeUnit.MILLISECONDS)?.build() ?: calls

    suspend fun connect(): RemoteDeviceStatus {
        val info = json.decodeFromString<FiloInfo>(request("v1/info"))
        require(info.protocolVersion == 2) { "Incompatible Filo service" }
        val extensionValue = info.extensions?.get("multiAdapter")
        val extension = (extensionValue as? JsonPrimitive)?.intOrNull
        require(extensionValue == null || extension != null) { "Invalid adapter extension" }
        if (extension != null) {
            require(extension == 1)
            val catalog = info.extensions.get("sourceCatalog")
            val sources = if (catalog == null) {
                require(info.sources == null)
                requireNotNull(info.adapters).also { require(it.size <= 4) }
            } else {
                require(catalog == JsonPrimitive(1) || catalog == JsonPrimitive(2))
                requireNotNull(info.sources).also { all ->
                    require(all.size in 1..RemoteSource.entries.size)
                    require(all.filter { it.source?.original == true } == info.adapters.orEmpty())
                }
            }
            require(sources.distinctBy { it.id }.size == sources.size)
            sources.forEach { adapter ->
                RemoteAccessPath(adapter.id)
                require(adapter.nativeScopeId.length <= 512 && adapter.nativeScopeId.none { it.isISOControl() })
                val expected = requireNotNull(adapter.verifiedSource)
                require(expected.original || catalog != null)
                require(expected.catalog == 1 || catalog == JsonPrimitive(2))
                validateCapabilities(adapter.capabilities)
            }
            adapters = sources
        } else {
            require(info.adapters == null && info.sources == null && info.extensions?.get("sourceCatalog") == null) { "Adapter discovery needs its extension" }
            require(info.agent == "codex" && info.sessionMode == "existing" &&
                info.messageDelivery == "native-steer" && info.outputMode == "live-messages" &&
                info.supportsLazyMessages) { "Incompatible Filo service" }
            adapters = listOf(RemoteAdapter.legacy(remoteNativeStatus(
                (info.desktop?.get("state") as? JsonPrimitive)?.contentOrNull)))
        }
        return adapters.orEmpty().firstOrNull { it.legacy || it.source == RemoteSource.CODEX_DESKTOP }?.status
            ?: RemoteDeviceStatus.IDLE
    }

    suspend fun interactions(): RemoteInteractionFeed = withContext(Dispatchers.Default) {
        require(accessPath == null)
        json.decodeFromString<RemoteInteractionFeed>(request("v1/interactions")).validated()
    }

    suspend fun statuses(ids: List<String>): List<RemoteSessionStatus> {
        require(ids.size in 1..12 && ids.none { ',' in it })
        val response = request("v1/sessions/status", statusIds = ids.joinToString(","))
        return json.decodeFromString<Map<String, List<RemoteSessionStatus>>>(response).getValue("statuses")
            .also { items -> require(items.map { it.id }.distinct().size == items.size && items.all { it.id in ids }) }
    }

    suspend fun sessions(cursor: String? = null): RemoteSessionPage = withContext(Dispatchers.Default) {
        val page = json.decodeFromString<RemoteSessionPage>(request("v1/sessions", cursor))
        page.sessions.forEach { validateAccess(it.access) }
        page.copy(sessions = page.sessions.map { it.copy(listCursor = cursor) })
    }

    suspend fun conversation(id: String, cursor: String? = null): RemoteConversationPage = withContext(Dispatchers.Default) {
        decodePage(
            request("v1/sessions/${sessionId(id)}", cursor, includeActivity = true, includeMetadata = true),
        )
    }

    /** Tool reads never opt in to timeline activity, payloads or metadata. */
    suspend fun historyBodies(id: String, cursor: String?, roles: String?, limit: Int) = withContext(Dispatchers.Default) {
        val query = if (roles == null) emptyMap() else mapOf("bodyRoles" to roles, "bodyLimit" to limit.toString())
        decodePage(request("v1/sessions/${sessionId(id)}", cursor, query = query)).also { page ->
            require(!page.bodySearch && page.bodyRoles == roles && (!page.scanLimited || page.nextCursor != null))
            require(page.textCursors.all { (key, value) ->
                roles != null && value.isNotBlank() && value.length <= 24576 &&
                    page.messages.any { it.id == key && it.textContinues }
            })
            if (roles != null) require(page.messages.size <= limit && page.messages.all {
                it.activity == null && it.role in roles.split(',') && it.text.codePointCount(0, it.text.length) <= 4000
            })
        }
    }

    suspend fun searchBodies(id: String, cursor: String?, roles: String, limit: Int, query: String) =
        withContext(Dispatchers.Default) {
            val fields = mapOf("bodyRoles" to roles, "bodyLimit" to limit.toString(), "bodyQuery" to query)
            decodePage(request("v1/sessions/${sessionId(id)}", cursor, query = fields)).also { page ->
                require(page.bodySearch && page.bodyRoles == roles && page.textCursors.isEmpty())
                require(page.messages.size <= limit && page.messages.all {
                    it.activity == null && it.role in roles.split(',') && it.text.codePointCount(0, it.text.length) <= 240
                })
            }
        }

    suspend fun toolPayload(session: String, id: String, revision: String): RemoteActivity = withContext(Dispatchers.Default) {
        val data = request("v1/sessions/${sessionId(session)}/payloads",
            payloadQuery = json.encodeToString(listOf(RemotePayloadRequest(id, revision))))
        val item = json.decodeFromString<Map<String, List<RemoteMessage>>>(data).getValue("messages").single()
        require(item.id == id && item.role == "assistant")
        requireNotNull(item.activity).also { require(it.type == "tool" && !it.deferred) }
    }

    suspend fun artifact(id: String, ref: com.newoether.agora.model.RemoteFileReference, dir: java.io.File,
        progress: RemoteProgress = { _, _ -> }): java.io.File {
        val requested = RemotePayloadRequest(ref.messageId, ref.revision, ref.index)
        val url = endpoint.newBuilder().addPathSegments(route("v1/sessions/${sessionId(id)}/image"))
            .addQueryParameter("artifact", "true")
            .addQueryParameter("artifactSize", "true")
            .addQueryParameter("messages", json.encodeToString(listOf(requested))).build()
        val call = readCalls.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
        return withContext(Dispatchers.IO) {
            val extension = ref.downloadExtension()
            dir.mkdirs()
            val file = java.io.File.createTempFile("filo-", ".$extension", dir)
            try {
                call.execute().use { response ->
                    val declared = response.body.contentLength()
                    val type = response.header("Content-Type").orEmpty()
                    val size = if (type == ref.mime) declared
                        else type.removePrefix(ref.mime + "; size=").toLongOrNull()
                            ?.takeIf { type == ref.mime + "; size=" + it && it > 0 }
                            ?: error("Invalid artifact media type")
                    val limit = if (extension == "html") 2L shl 20 else 128L shl 20
                    require(response.isSuccessful && (declared == -1L || declared == size))
                    require(size == -1L || size in 1L..limit)
                    response.body.byteStream().use { input ->
                        file.outputStream().use { out ->
                            val buffer = ByteArray(65536)
                            // Encrypted responses have no declared length. Read through the
                            // authenticated end frame and enforce the bound on decoded bytes.
                            var received = 0L
                            var lastUpdate = 0L
                            progress(0, size)
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                received += count
                                require(count > 0 && received <= limit && (size < 0 || received <= size))
                                out.write(buffer, 0, count)
                                val now = System.nanoTime()
                                if (lastUpdate == 0L || now - lastUpdate >= 50_000_000L) {
                                    progress(received, size)
                                    lastUpdate = now
                                }
                            }
                            require(received > 0 && (size == -1L || received == size))
                            progress(received, received)
                        }
                    }
                }
                file
            } catch (e: Throwable) { call.cancel(); file.delete(); throw e }
        }
    }

    suspend fun image(
        id: String, requested: RemotePayloadRequest,
        persist: (java.io.InputStream, String) -> com.newoether.agora.model.ToolImageAttachment,
    ): com.newoether.agora.model.ToolImageAttachment = suspendCancellableCoroutine { continuation ->
        val url = endpoint.newBuilder().addPathSegments(route("v1/sessions/${sessionId(id)}/image"))
            .addQueryParameter("messages", json.encodeToString(listOf(requested))).build()
        val call = readCalls.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (!it.isSuccessful) throw httpError(it)
                        if (it.body.contentLength() > com.newoether.agora.tool.ToolImageStore.MAX_IMAGE_BYTES)
                            throw RemoteContentLimitException()
                        val image = persist(it.body.byteStream(), it.header("Content-Type").orEmpty())
                        continuation.resume(image) { _, value, _ -> java.io.File(value.path).delete() }
                    } catch (error: Exception) {
                        if (!continuation.isCancelled) continuation.resumeWithException(error)
                    }
                }
            }
        })
    }

    private fun decodePage(text: String): RemoteConversationPage =
        json.decodeFromString<RemoteConversationPage>(text).also { page ->
            validateAccess(page.access)
            page.runtime?.settingsChange?.let { change ->
                require(change.id.isNotBlank() && change.id.length <= 256 &&
                    change.state in setOf("pending", "confirmed", "failed") &&
                    (change.requested.model != null || change.requested.effort != null) &&
                    !change.requested.updateServiceTier && change.actualModel.length <= 256 &&
                    change.actualEffort.length <= 256 && change.turnId.length <= 1024 &&
                    (change.state != "confirmed" || change.turnId.isNotBlank())) { "Invalid native settings evidence" }
            }
            require(page.messages.all { it.role == "user" || it.role == "assistant" })
            require(page.messages.map { it.id }.toSet().size == page.messages.size)
            page.agents?.let { agents ->
                require(agents.size <= 256 && agents.all { it.id.isNotBlank() && it.id.length <= 512 &&
                    it.name.length <= 192 && it.id.none(Char::isISOControl) })
            }
            page.nodes.forEach { node ->
                if (node.hasCompactDetail) require(accessPath?.adapterId == RemoteSource.AGORA.id &&
                    node.compaction != null && node.imageCount == 0)
                if (node.compaction != null) require(node.role == "assistant" && node.id.isNotBlank() &&
                    node.textLength == 0 && node.activity == null &&
                    node.compaction in setOf("running", "completed", "failed", "stopped"))
            }
            require(page.inputReceipts.size <= 128 && page.inputReceipts.all {
                it.clientId.isNotBlank() && it.clientId.length <= 256 && it.turnId.length <= 1024 && it.messageId.length <= 1024 &&
                    (it.kind == "" && it.state == "" && it.turnId.isNotBlank() && it.messageId.isNotBlank() ||
                    it.kind == "submitted_observed" && it.state in setOf("submitted", "unconfirmed", "rejected", "observed") &&
                    (it.state != "observed" || it.turnId.isNotBlank() || it.messageId.isNotBlank()))
            }) { "Invalid native input receipt" }
            require(page.inputReceipts.map { it.clientId }.distinct().size == page.inputReceipts.size)
            page.messages.forEach { message -> message.activity?.let { activity ->
                require(message.role == "assistant" && activity.type in setOf("thought", "tool"))
                require(activity.type != "tool" || !activity.toolName.isNullOrBlank())
                require(activity.durationMs == null || activity.durationMs >= 0)
                require(activity.state == null || activity.state in setOf("running", "succeeded", "failed", "stopped"))
            } }
        }

    fun events(id: String): Flow<RemoteConversationPage> = eventStream(id, "paged", ::decodePage)

    private fun <T> eventStream(id: String, view: String?, decode: (String) -> T): Flow<T> = callbackFlow {
        val request = Request.Builder().url(endpoint.newBuilder()
            .addPathSegments(route("v1/sessions/${sessionId(id)}/events"))
            .apply { view?.let { addQueryParameter("view", it) }; if (accessPath != null) addQueryParameter("toolDetails", "lazy") }.build())
            .header("Authorization", "Bearer $token").build()
        val call = readCalls.newCall(request)
        call.timeout().clearTimeout()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (!it.isSuccessful) throw httpError(it)
                        val source = it.body.source()
                        var errorEvent = false
                        while (!call.isCanceled()) {
                            val line = source.readRemoteEventLine() ?: break
                            if (line.startsWith("event:")) errorEvent = line.removePrefix("event:").trim() == "error"
                            if (line.isEmpty() && errorEvent) throw FiloStreamException()
                            if (line.startsWith("data: ")) {
                                val data = line.removePrefix("data: ")
                                if (errorEvent) {
                                    val failure = decodeError(data)
                                    throw FiloStreamException(failure.error, failure.code)
                                }
                                trySend(decode(data))
                            }
                        }
                        if (errorEvent) throw FiloStreamException()
                        close(IOException("Filo stream closed"))
                    } catch (error: Exception) { close(error) }
                }
            }
        })
        awaitClose { call.cancel() }
    }.buffer(Channel.CONFLATED)

    suspend fun rename(id: String, name: String): RemoteSession =
        json.decodeFromString<RemoteSession>(request("v1/sessions/${sessionId(id)}/rename",
            body = json.encodeToString(mapOf("name" to name)))).also { require(it.id == id) }
    suspend fun unarchiveSession(id: String) {
        val result = json.parseToJsonElement(request("v1/sessions/${sessionId(id)}/unarchive", body = "{}")).jsonObject
        require(result["unarchived"]?.jsonPrimitive?.booleanOrNull == true) { "Native unarchive is unconfirmed" }
    }

    suspend fun archiveSession(id: String) {
        val result = json.parseToJsonElement(request("v1/sessions/${sessionId(id)}/archive", body = "{}")).jsonObject
        require(result["archived"]?.jsonPrimitive?.booleanOrNull == true) { "Native archive is unconfirmed" }
    }

    // Creation always carries the first message: no session ever exists without one.
    suspend fun create(text: String, clientId: String, attachments: List<String> = emptyList(), settings: RemoteSettings? = null): RemoteSession {
        if ((text.isBlank() && attachments.isEmpty()) || attachments.size > REMOTE_ATTACHMENT_COUNT ||
            attachments.any { !validRemoteUploadId(it, accessPath != null) }) throw FiloInputException()
        if (accessPath == null && settings?.model.isNullOrEmpty()) throw FiloInputException()
        val body = JsonObject(buildJsonObject {
            put("text", JsonPrimitive(text)); put("clientId", JsonPrimitive(clientId))
            put("attachments", JsonArray(attachments.map(::JsonPrimitive)))
            settings?.draftPermission?.let { put("permission", JsonPrimitive(it)) }
            settings?.takeIf { it.model != null || it.draftPermission == null }?.let { put("settings", it.jsonSettings()) }
        }).toString()
        if (body.toByteArray(Charsets.UTF_8).size > 65536) throw FiloInputException()
        return json.decodeFromString<CreateResult>(request("v1/sessions", body = body))
            .let {
                require(it.id.isNotBlank())
                validateAccess(it.access)
                val receipt = RemoteSendReceipt(it.turnId, it.clientId, it.kind, it.state, it.messageId).validated(clientId)
                RemoteSession(it.id, it.title, it.cwd, it.updatedAt, it.status,
                    acceptedTurnId = receipt.turnId.takeIf(String::isNotBlank), access = it.access,
                    creationReceipt = receipt.takeIf { ack -> ack.kind.isNotEmpty() || ack.messageId.isNotBlank() })
            }
    }

    // Only explicitly supported controls leave the device. A draft must also select a model.
    private fun RemoteSettings.jsonSettings(): JsonObject {
        val source = (json.parseToJsonElement(body()) as? JsonObject) ?: JsonObject(emptyMap())
        val settings = buildJsonObject {
            source["model"]?.let { put("model", it) }
            source["effort"]?.let { put("effort", it) }
            source["serviceTier"]?.let { put("serviceTier", it) }
            source["composer"]?.let {
                require(accessPath != null && composer?.expectedModel == model)
                put("composer", it)
            }
        }
        require((settings["model"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true) { "Settings need a model" }
        return JsonObject(settings)
    }
    suspend fun models(): List<RemoteModel> = json.decodeFromString<RemoteModels>(request("v1/models")).models
    suspend fun composerPreview(id: String?, settings: RemoteSettings): RemoteComposerPreview {
        val model = requireNotNull(settings.model)
        require(accessPath != null && (id == null || accessPath.binding != null && id.isNotBlank()))
        val body = buildJsonObject {
            if (id != null) {
                put("sessionId", JsonPrimitive(id))
                put("accessBinding", JsonPrimitive(requireNotNull(accessPath.binding)))
            }
            put("settings", settings.jsonSettings())
        }
        return json.decodeFromString<RemoteComposerPreview>(request("v1/composer-preview", body = body.toString()))
            .validated(model, id == null)
    }
    suspend fun composerTools(id: String?, model: String): RemoteComposerTools {
        require(accessPath != null && model.isNotBlank() && (id == null || accessPath.binding != null))
        val query = buildMap {
            put("model", model)
            if (id != null) {
                require(id.isNotBlank() && id.length <= 512 && id.none { it.isISOControl() })
                put("sessionId", id)
            }
        }
        return json.decodeFromString<RemoteComposerTools>(request("v1/composer-tools", query = query))
            .also { require(it.model == model && it.groups.distinctBy { group -> group.id }.size == it.groups.size) }
    }
    suspend fun usage(): RemoteUsage = json.decodeFromString(request("v1/usage"))
    suspend fun setModel(id: String, model: String) {
        request("v1/sessions/${sessionId(id)}/model", body = json.encodeToString(mapOf("model" to model)))
    }
    suspend fun updateSettings(id: String, settings: RemoteSettings) {
        if (settings.composer != null) require(accessPath?.binding != null)
        request("v1/sessions/${sessionId(id)}/settings", body = settings.body())
    }
    suspend fun desktopControl(id: String, mode: String?) {
        val action = if (mode == null) "compact" else "permission"
        val response = request("v1/sessions/${sessionId(id)}/$action",
            body = if (mode == null) "{}" else json.encodeToString(mapOf("mode" to mode)))
        require(json.decodeFromString<Map<String, Boolean>>(response)["accepted"] == true)
    }

    suspend fun messageAction(id: String, grant: RemoteMessageActions, action: String, text: String?): RemoteMessageActionReceipt {
        require(accessPath?.binding != null && grant.allows(action, text))
        val body = buildJsonObject {
            put("messageId", JsonPrimitive(grant.messageId))
            put("revision", JsonPrimitive(grant.revision))
            put("action", JsonPrimitive(action))
            text?.let { put("text", JsonPrimitive(it)) }
        }.toString()
        if (body.toByteArray(Charsets.UTF_8).size > 65536) throw FiloInputException()
        return json.decodeFromString<RemoteMessageActionReceipt>(
            request("v1/sessions/${sessionId(id)}/message-action", body = body)
        ).also {
            require(it.accepted && (action == "fork" || action == "forkConversation") == !it.sessionId.isNullOrBlank() && it.sessionId != id &&
                (action == "regenerate" || action == "edit") == !it.turnId.isNullOrBlank())
            it.targetMessageId?.let { target ->
                require((action == "next" || action == "previous") && target.isNotBlank() &&
                    target.length <= 512 && target != grant.messageId)
            }
        }
    }

    suspend fun answer(id: String, reply: RemoteQuestionReply) {
        request("v1/sessions/${sessionId(id)}/answer", body = json.encodeToString(reply))
    }

    suspend fun removeQueued(id: String, queueId: String) {
        require(accessPath?.adapterId == RemoteSource.AGORA.id && !accessPath.binding.isNullOrBlank())
        require(validRemoteQueueId(queueId))
        val response = request("v1/sessions/${sessionId(id)}/queue-remove",
            body = json.encodeToString(mapOf("queueId" to queueId)))
        require(json.decodeFromString<Map<String, Boolean>>(response)["accepted"] == true)
    }

    suspend fun stop(id: String, turnId: String) {
        request("v1/sessions/${sessionId(id)}/stop", body = json.encodeToString(mapOf("turnId" to turnId)))
    }

    suspend fun upload(item: com.newoether.agora.model.SelectedAttachment): RemoteUpload =
        uploadRemoteAttachment(item, scoped = accessPath != null) { path, method, payload ->
            if (path == "v1/uploads" && accessPath != null) {
                val buffer = okio.Buffer()
                payload.writeTo(buffer)
                request(path, body = buffer.readUtf8(), method = method)
            } else request(path, uploadBody = payload, method = method)
        }

    private fun validateCapabilities(capabilities: RemoteCapabilities) {
        require(capabilities.activeSend in setOf("unsupported", "native-steer"))
        require(capabilities.historyMode in setOf("complete", "bounded"))
        capabilities.permissionCatalog?.let { catalog ->
            require(catalog.modes.size <= 32 && catalog.modes.all { it.isNotBlank() && it.length <= 64 })
            require(catalog.default == null || catalog.default in catalog.modes)
        }
        require(capabilities.settings.size <= 3 && capabilities.settings.distinct().size == capabilities.settings.size &&
            capabilities.settings.all { it in setOf("model", "effort", "serviceTier") })
    }

    private fun validateAccess(access: RemoteSessionAccess?) {
        access ?: return
        require(accessPath != null && access.matchesScope(accessPath.nativeScopeId) &&
            access.canonicalSessionRef.length <= 4096 && access.canonicalSessionRef.none { it.isISOControl() })
        RemoteAccessPath(accessPath.adapterId, access.binding, access.nativeScopeId)
        validateCapabilities(access.capabilities)
    }

    suspend fun sendReceipt(id: String, text: String, clientId: String, attachments: List<String> = emptyList()): RemoteSendReceipt {
        val body = json.encodeToString(SendInput(text, clientId, attachments))
        if ((text.isBlank() && attachments.isEmpty()) || attachments.size > REMOTE_ATTACHMENT_COUNT ||
            attachments.any { !validRemoteUploadId(it, accessPath != null) } || body.toByteArray(Charsets.UTF_8).size > 65536) throw FiloInputException()
        return json.decodeFromString<RemoteSendReceipt>(
            request("v1/sessions/${sessionId(id)}/messages", body = body),
        ).validated(clientId)
    }
    suspend fun send(id: String, text: String, clientId: String, attachments: List<String> = emptyList()): String =
        sendReceipt(id, text, clientId, attachments).turnId

    private fun route(path: String): String = if (path == "v1/info") path else accessPath?.route(path) ?: path

    private fun sessionId(id: String): String {
        if (accessPath == null) require(id.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")))
        else require(id.isNotBlank() && id.length <= 512 && id.none { it.isISOControl() })
        return okhttp3.HttpUrl.Builder().scheme("https").host("filo.invalid").addPathSegment(id)
            .build().encodedPath.removePrefix("/")
    }

    private suspend fun request(
        path: String, cursor: String? = null, body: String? = null, includeActivity: Boolean = false,
        includeMetadata: Boolean = false, payloadQuery: String? = null, statusIds: String? = null,
        uploadBody: okhttp3.RequestBody? = null, method: String? = null,
        query: Map<String, String> = emptyMap(),
    ): String =
        suspendCancellableCoroutine { continuation ->
            val url = requireNotNull(endpoint.resolve(route(path))).newBuilder().apply {
                cursor?.let { addQueryParameter("cursor", it) }
                if (path == "v1/info") {
                    addQueryParameter("sourceCatalog", "2")
                    addQueryParameter("serviceInstances", "1")
                    addQueryParameter("elevatedTerminals", "1")
                }
                if (includeActivity) addQueryParameter("includeActivity", "true")
                statusIds?.let { addQueryParameter("ids", it) }
                query.forEach { (key, value) -> addQueryParameter(key, value) }
                payloadQuery?.let { addQueryParameter("messages", it) }
                if (includeMetadata && accessPath != null) addQueryParameter("toolDetails", "lazy")
                if (includeMetadata) addQueryParameter("includeMetadata", "true")
            }.build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .apply {
                    val sessionMutation = path.startsWith("v1/sessions/") && body != null
                    val scopeMutation = accessPath != null && body != null &&
                        (path == "v1/sessions" || path == "v1/uploads" || path == "v1/composer-preview")
                    val boundBody = if (sessionMutation && accessPath != null) {
                        val binding = accessPath.binding ?: throw FiloInputException()
                        JsonObject(json.parseToJsonElement(body).jsonObject +
                            ("accessBinding" to JsonPrimitive(binding))).toString()
                    } else if (scopeMutation) {
                        require(accessPath.nativeScopeId.isNotBlank())
                        JsonObject(json.parseToJsonElement(body).jsonObject +
                            ("nativeScopeId" to JsonPrimitive(accessPath.nativeScopeId))).toString()
                    } else body
                    val payload = uploadBody ?: boundBody?.toRequestBody("application/json".toMediaType())
                    if (payload != null) {
                        accessPath?.binding?.let { header("X-Filo-Access-Binding", it) }
                        method(method ?: "POST", payload)
                    }
                }.build()
            val call = (if (body == null && uploadBody == null) readCalls else mutationCalls).newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            val text = it.body.source().readRemoteResponse()
                            if (!it.isSuccessful) throw httpError(it, text)
                            if (!continuation.isCancelled) continuation.resume(text)
                        } catch (error: Exception) {
                            if (!continuation.isCancelled) continuation.resumeWithException(error)
                        }
                    }
                }
            })
        }
}
