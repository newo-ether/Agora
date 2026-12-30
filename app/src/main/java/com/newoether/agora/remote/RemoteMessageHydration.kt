package com.newoether.agora.remote

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.ui.chat.HydratedMessagePayloadLru
import com.newoether.agora.ui.chat.message.mergeAdjacentSegments
import com.newoether.agora.ui.chat.message.toRenderableMarkdownText
import com.newoether.agora.viewmodel.MessagePayloadProjector
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdownFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.intellij.markdown.ast.ASTNode

// Agora publishes one managed original per View Image via the indexed attachment route.
// Other native tool previews use Filo's unindexed activity image route.
private fun RemoteMessageNode.indexedToolImage(adapter: RemoteAdapter) =
    adapter.source == RemoteSource.AGORA && activity?.type == "tool" && imageCount == 1

/** Page bodies prime the original payload cache before their stable list positions are published. */
internal class RemoteMessageHydration(
    private val state: StateFlow<RemoteState>,
    private val read: suspend (String, String?) -> RemoteConversationPage,
    private val failed: (Exception) -> Unit,
    private val image: (suspend (String, RemotePayloadRequest) -> com.newoether.agora.model.ToolImageAttachment)? = null,
    private val maxRecordBytes: Long = 8L * 1024 * 1024,
    private val formatRetry: (RemoteRetry) -> String? = { null },
    projectionDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
) {
    private val cacheLock = Any()
    // Object identity distinguishes two incarnations of the same saved address and session.
    private class Lease(val owner: String)
    private var cacheOwner: Lease? = null
    // Packet admission must not evict its own small rows through the ordinary 16-row viewport cap.
    private var cache = HydratedMessagePayloadLru(maxEntries = Int.MAX_VALUE, maxWeightBytes = maxRecordBytes)
    private val revisions = mutableMapOf<String, List<String>>()
    private val records = linkedMapOf<String, Pair<String, RemoteMessage>>()
    private var recordBytes = 0L
    private var previousRuntime: RemoteRuntime? = null
    private var deltas = RemoteStreamDeltas()
    private val slots = Semaphore(2)
    private val projector = MessagePayloadProjector(projectionDispatcher)
    private data class Target(val group: RemoteMessageGroup, val runtime: RemoteRuntime?, val retry: Long)

    private fun resetCache(lease: Lease?) {
        cacheOwner = lease
        cache = HydratedMessagePayloadLru(maxEntries = Int.MAX_VALUE, maxWeightBytes = maxRecordBytes)
        revisions.clear()
        records.clear()
        recordBytes = 0
        previousRuntime = null
        deltas = RemoteStreamDeltas()
    }

    fun forgetDevice(deviceId: String) = synchronized(cacheLock) {
        if (cacheOwner?.owner?.startsWith("$deviceId/") == true) resetCache(null)
    }

    private fun admit(owner: String): Lease = synchronized(cacheLock) {
        if (state.value.payloadOwner != owner) throw CancellationException()
        cacheOwner?.takeIf { it.owner == owner } ?: Lease(owner).also(::resetCache)
    }

    private fun checkOwner(lease: Lease) = synchronized(cacheLock) {
        if (cacheOwner !== lease || state.value.payloadOwner != lease.owner) throw CancellationException()
    }

    private fun weight(message: RemoteMessage) = 256L + 2L * (message.text.length.toLong() +
        (message.compactDetail?.length ?: 0) +
        (message.activity?.arguments?.length ?: 0) + (message.activity?.result?.length ?: 0) +
        (message.activity?.resultText?.length ?: 0) + (message.activity?.structuredResult?.length ?: 0) +
        (message.activity?.displayName?.length ?: 0) + (message.activity?.target?.length ?: 0)) +
        message.attachmentNames.sumOf { 32L + 2L * it.length } +
            32L * message.streamingTextDeltas.size + message.imageLinks.sumOf { 32L + 2L * it.length } +
        message.inlineImages.entries.sumOf { (link, image) -> 256L + 2L * (link.length + (image.attachment?.path?.length ?: 0)) }
    internal val retainedRevisionCount: Int get() = synchronized(cacheLock) { revisions.size }
    internal val retainedRecordBytes: Long get() = synchronized(cacheLock) { recordBytes }
    internal val retainedPayloadBytes: Long get() = synchronized(cacheLock) { cache.totalWeightBytes }
    /** Retire pending reads even when the same owner reopens before a response arrives.
     * Completed records stay available at their original revision for the first layout. */
    fun resetStreaming() = synchronized(cacheLock) {
        cacheOwner = cacheOwner?.let { Lease(it.owner) }
        previousRuntime = null
        deltas = RemoteStreamDeltas()
    }

    private fun rememberRecords(lease: Lease, page: RemoteConversationPage, live: Boolean, preserveImages: Boolean = true) = synchronized(cacheLock) {
        checkOwner(lease)
        val messages = if (live) deltas.apply(if (previousRuntime == null) emptyList() else records.values.map { it.second },
            page.messages, previousRuntime, page.runtime)
            else page.messages
        if (live) previousRuntime = page.runtime
        val nodes = page.nodes.associateBy { it.id }
        for (message in messages) {
            val node = nodes[message.id] ?: error("Filo page metadata is missing")
            val old = records.remove(message.id)
            old?.let { recordBytes -= weight(it.second) }
            val retained = when {
                !preserveImages || old == null -> message
                old.first == node.revision -> message.copy(
                    activity = message.activity?.copy(images = old.second.activity?.images.orEmpty()),
                    inlineImages = old.second.inlineImages,
                )
                live && message.role == "assistant" && message.turnId == old.second.turnId &&
                    message.text.startsWith(old.second.text) -> message.copy(
                    inlineImages = old.second.inlineImages.filter { (link, value) ->
                        link in message.imageLinks && value.attachment != null
                    },
                )
                else -> message
            }
            records[message.id] = node.revision to retained
            recordBytes += weight(retained)
            while (recordBytes > maxRecordBytes && records.isNotEmpty()) {
                val key = records.keys.first()
                recordBytes -= weight(records.remove(key)!!.second)
            }
        }
    }

    private fun target(owner: String, id: String): Target? {
        val snapshot = state.value
        if (!snapshot.hydrationEnabled || snapshot.payloadOwner != owner) return null
        val group = snapshot.messageGroups.firstOrNull { it.stub.id == id } ?: return null
        return Target(group, snapshot.runtime.takeIf { snapshot.messageGroups.lastOrNull()?.stub?.id == id },
            snapshot.hydrationRevision)
    }

    fun cachedMessage(owner: String, group: RemoteMessageGroup): ChatMessage? = synchronized(cacheLock) {
        // A synchronous Compose read must never cancel, evict, or rebind another screen.
        if (state.value.payloadOwner != owner) return@synchronized null
        if (group.timeline.isEmpty()) return@synchronized group.stub
        if (cacheOwner?.owner != owner) return@synchronized null
        cache[group.stub.id]?.takeIf { revisions[group.stub.id] == group.revision }
            ?.copy(status = group.stub.status, parentId = group.stub.parentId, displayPageId = group.stub.displayPageId)
    }

    private fun remember(lease: Lease, group: RemoteMessageGroup, message: ChatMessage) = synchronized(cacheLock) {
        checkOwner(lease)
        cache.put(message)
        if (cache.contains(group.stub.id)) revisions[group.stub.id] = group.revision
        else revisions.remove(group.stub.id)
        // The LRU evicts by weight. Sweep only when stale IDs outnumber resident entries,
        // keeping revision metadata proportional without a whole-cache scan on every insert.
        if (revisions.size > cache.size * 2) revisions.keys.removeAll { !cache.contains(it) }
    }

    private fun cachedRecords(lease: Lease, group: RemoteMessageGroup): List<RemoteMessage>? = synchronized(cacheLock) {
        checkOwner(lease)
        group.nodes.map { node ->
            records[node.id]?.takeIf { it.first == node.revision }?.second ?: return null
        }
    }

    private suspend fun project(owner: String, group: RemoteMessageGroup, messages: List<RemoteMessage>): ChatMessage {
        val compact = group.nodes.singleOrNull()?.takeIf { it.compaction != null }
        if (compact != null) {
            val adapter = state.value.takeIf { it.payloadOwner == owner }?.selectedAdapter ?: throw CancellationException()
            val body = messages.singleOrNull()
            return if (adapter.verifiedSource == RemoteSource.AGORA && compact.hasCompactDetail &&
                body?.id == compact.id && body.turnId == compact.turnId && body.role == "assistant" && body.text.isEmpty())
                group.stub.copy(text = body.compactDetail.orEmpty()) else group.stub
        }
        val message = projector.project {
            val details = group.nodes.zip(messages).filter { it.second.activity?.deferred == true }.associate { it.first.id to it.first.revision }
            val display = group.displayMessages(messages)
            val adapter = state.value.takeIf { it.payloadOwner == owner }?.selectedAdapter ?: throw CancellationException()
            val imageKeys = group.nodes.filter { it.activity?.hasImage == true || it.indexedToolImage(adapter) }
                .associate { it.id to it.revision }
            val projected = projectRemoteMessages(display, adapterId = adapter.id, formatRetry = formatRetry).firstOrNull()
                ?.copy(id = group.stub.id, parentId = group.stub.parentId, status = group.stub.status,
                    displayPageId = group.stub.displayPageId) ?: group.stub
            val files = display.flatMapIndexed { offset, item ->
                item.artifacts.take(16).mapIndexed { index, file ->
                    com.newoether.agora.model.RemoteFileReference(item.id, group.timeline[offset].revision, index,
                        file.name, file.mime, file.inlineLink?.takeIf { link ->
                            link.isNotBlank() && (file.mime.startsWith("video/") || file.mime.startsWith("audio/") ||
                                file.mime == "text/html" && link.startsWith("filo-vis-")) &&
                                link in item.text && item.phase != "commentary"
                        })
                }
            }
            projected.copy(remoteFiles = files, segments = projected.segments?.map { segment ->
                if (segment.remoteToolSource == "filo" &&
                    segment.toolState == com.newoether.agora.model.ToolExecutionStates.BACKGROUND_RUNNING) segment
                else segment.copy(toolImageRequestKey = imageKeys[segment.toolCallId], remoteDetailRevision = details[segment.toolCallId])
            })
        }
        if (message.participant != Participant.MODEL ||
            message.status !in setOf(MessageStatus.SUCCESS, MessageStatus.ERROR, MessageStatus.STOPPED)) return message
        val texts = buildSet {
            add(message.text)
            message.thoughts?.let(::add)
            mergeAdjacentSegments(message.segments.orEmpty())
                .filter { it.type == "answer" || it.type == "thought" }.forEach { add(it.content) }
        }.filter { it.isNotBlank() }
        val prepared = linkedMapOf<String, State.Success>()
        var bytes = 0L
        for (text in texts) for (inlineMath in listOf(false, true)) {
            currentCoroutineContext().ensureActive()
            val markdown = projector.project { text.toRenderableMarkdownText(inlineMath) }
            if (markdown in prepared) continue
            // The public parser retains its own dispatcher inside the existing bounded permit.
            val parsed = projector.project {
                parseMarkdownFlow(markdown).first { it !is State.Loading }
            }
            if (parsed !is State.Success) continue
            bytes += projector.project {
                val nodes = java.util.ArrayDeque<ASTNode>()
                nodes.add(parsed.node)
                var weight = 256L + markdown.length * 2L
                while (nodes.isNotEmpty()) {
                    val node = nodes.removeLast()
                    weight += 256L
                    nodes.addAll(node.children)
                }
                weight
            }
            prepared[markdown] = parsed
        }
        return message.copy(preparedMarkdown = prepared, preparedMarkdownBytes = bytes)
    }

    suspend fun accept(owner: String, page: RemoteConversationPage, groups: List<RemoteMessageGroup>, live: Boolean = true) {
        val lease = admit(owner)
        val firstStream = synchronized(cacheLock) { live && previousRuntime == null }
        rememberRecords(lease, page, live)
        val ids = page.nodes.mapTo(HashSet()) { it.id }
        for (group in groups) {
            if (group.timeline.none { it.id in ids }) continue
            if (!firstStream && cachedMessage(owner, group) != null) continue
            val body = cachedRecords(lease, group) ?: continue
            val message = project(owner, group, body)
            currentCoroutineContext().ensureActive()
            remember(lease, group, message)
        }
    }

    private suspend fun loadRecords(lease: Lease, group: RemoteMessageGroup): List<RemoteMessage> = slots.withPermit {
        val owner = lease.owner
        cachedRecords(lease, group)?.let { return@withPermit it }
        // A native page bookmark returns a bounded body batch, never one HTTP call per message.
        var cursor = group.nodes.lastOrNull()?.pageCursor
        val visited = mutableSetOf<String?>()
        val found = mutableMapOf<String, RemoteMessage>()
        val wanted = group.nodes.associate { it.id to it.revision }
        do {
            currentCoroutineContext().ensureActive()
            if (state.value.payloadOwner != owner || !state.value.hydrationEnabled) throw CancellationException()
            require(visited.add(cursor)) { "Filo history cursor did not advance" }
            checkOwner(lease)
            val page = try { read(owner, cursor) } finally { checkOwner(lease) }
            currentCoroutineContext().ensureActive()
            // Native history can change before its new topology reaches the phone. Never
            // present or share a replacement body under an earlier selection's revision.
            val revisions = page.nodes.associate { it.id to it.revision }
            for (message in page.messages) {
                val revision = wanted[message.id] ?: continue
                require(revisions[message.id] == revision) { "Filo message changed; reload history" }
                found[message.id] = message
            }
            rememberRecords(lease, page, live = false)
            cursor = page.nextCursor
        } while (found.size != wanted.size && cursor != null)
        require(found.size == wanted.size) { "Filo page changed; reload history" }
        group.nodes.map { found.getValue(it.id) }
    }

    fun observeMessage(owner: String, id: String): Flow<ChatMessage?> = channelFlow {
        state.map { target(owner, id) }.distinctUntilChanged().collectLatest { target ->
            if (target == null) { send(null); return@collectLatest }
            val group = target.group
            if (group.timeline.isEmpty()) { send(group.stub); return@collectLatest }
            val lease = admit(owner)
            val cached = cachedMessage(owner, group)
            if (cached != null) send(cached)
            try {
                val inlineCount = group.nodes.sumOf { if (it.activity?.type == "tool") 0 else it.imageCount }
                val needsImages = inlineCount > 0 &&
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        (inlineCount > cached?.markdownImages.orEmpty().size) ||
                            cached?.markdownImages.orEmpty().values.any { it.attachment?.path?.let { path -> java.io.File(path).isFile } != true }
                    }
                if (cached != null && !needsImages) return@collectLatest
                val records = loadRecords(lease, group)
                val fresh = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    records.map { message -> message.copy(inlineImages = message.inlineImages.mapValues { (_, value) ->
                        value.takeIf { it.attachment?.path?.let { path -> java.io.File(path).isFile } == true }
                            ?: MarkdownImage()
                    }) }.toMutableList()
                }
                suspend fun publish() {
                    currentCoroutineContext().ensureActive()
                    checkOwner(lease)
                    if (target(owner, id)?.group?.revision != group.revision) throw CancellationException()
                    val projected = project(owner, group, fresh)
                    currentCoroutineContext().ensureActive()
                    if (target(owner, id)?.group?.revision != group.revision) throw CancellationException()
                    rememberRecords(lease, RemoteConversationPage(fresh.toList(), null, emptyList(), nodes = group.nodes),
                        live = false, preserveImages = false)
                    remember(lease, group, projected)
                    send(projected)
                }
                // Publish pending slots once, before waiting for any authenticated image bytes.
                publish()
                if (image == null) return@collectLatest
                for (position in fresh.indices) {
                    val message = fresh[position]
                    if (message.imageLinks.isEmpty() || message.activity?.type == "tool") continue
                    // Both record loaders return the native node order, even across wire pages.
                    val node = group.nodes[position]
                    check(node.id == message.id)
                    val inline = message.inlineImages.toMutableMap()
                    for ((index, link) in message.imageLinks.withIndex()) {
                        if (inline[link]?.attachment != null) continue
                        val request = RemotePayloadRequest(node.id, node.revision, index,
                            link.takeIf { message.role == "assistant" })
                        checkOwner(lease)
                        val attachment = try {
                            image(owner, request)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) {
                            currentCoroutineContext().ensureActive()
                            checkOwner(lease)
                            if (target(owner, id)?.group?.revision != group.revision) throw CancellationException()
                            failed(error)
                            null
                        }
                        inline[link] = MarkdownImage(attachment, failed = attachment == null)
                        fresh[position] = message.copy(inlineImages = inline.toMap())
                        publish()
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                checkOwner(lease)
                if (target(owner, id)?.group?.revision != group.revision) throw CancellationException()
                failed(error)
                if (cached == null) send(null)
            }
        }
    }

    /** Only an expanded preview admits image bytes; topology and text observation never do. */
    suspend fun loadToolImage(owner: String, id: String, revision: String): com.newoether.agora.model.ToolImageAttachment {
        val lease = admit(owner)
        fun validate(): RemotePayloadRequest {
            checkOwner(lease)
            val snapshot = state.value
            if (snapshot.payloadOwner != owner || !snapshot.hydrationEnabled) throw CancellationException()
            val node = snapshot.messageGroups.firstNotNullOfOrNull { group ->
                group.nodes.firstOrNull { it.id == id && it.revision == revision }
            } ?: throw CancellationException()
            val indexed = node.indexedToolImage(snapshot.selectedAdapter)
            if (!indexed && node.activity?.hasImage != true) throw CancellationException()
            return RemotePayloadRequest(id, revision, imageIndex = if (indexed) 0 else null)
        }
        currentCoroutineContext().ensureActive()
        val request = validate()
        val attachment = try {
            image?.invoke(owner, request)
                ?: throw java.io.IOException("Image storage is unavailable")
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            validate()
            failed(error)
            throw error
        }
        currentCoroutineContext().ensureActive()
        validate()
        return attachment
    }

    /** Original Search requests bounded batches without downloading image bytes. */
    suspend fun loadMessages(owner: String, ids: List<String>): List<ChatMessage> = buildList {
        if (ids.isEmpty() || state.value.payloadOwner != owner) return@buildList
        val lease = admit(owner)
        for (id in ids.distinct()) {
            checkOwner(lease)
            val group = target(owner, id)?.group ?: continue
            val existing = cachedMessage(owner, group)
            if (existing != null) { add(existing); continue }
            val message = project(owner, group, loadRecords(lease, group))
            currentCoroutineContext().ensureActive()
            if (target(owner, id)?.group?.revision != group.revision) throw CancellationException()
            remember(lease, group, message)
            add(message)
        }
    }
}

internal suspend fun loadRemoteToolDetail(
    state: StateFlow<RemoteState>, owner: String, segment: com.newoether.agora.model.MessageSegment,
    selectionEpoch: () -> Long, clientFor: (RemoteState) -> FiloClient?,
    sameSource: (RemoteState, FiloClient) -> Boolean,
): com.newoether.agora.model.MessageSegment {
    val snapshot = state.value
    val id = requireNotNull(segment.toolCallId)
    val revision = requireNotNull(segment.remoteDetailRevision)
    require(snapshot.payloadOwner == owner && snapshot.nodes.any { it.id == id && it.revision == revision })
    val selected = selectionEpoch()
    val client = requireNotNull(clientFor(snapshot))
    val activity = client.toolPayload(snapshot.session!!.id, id, revision)
    if (selected != selectionEpoch() || !sameSource(snapshot, client) || state.value.payloadOwner != owner ||
        state.value.nodes.none { it.id == id && it.revision == revision }) throw CancellationException()
    return segment.withRemoteToolContent(activity).copy(remoteDetailRevision = null)
}
