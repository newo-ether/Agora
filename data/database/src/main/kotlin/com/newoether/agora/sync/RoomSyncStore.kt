package com.newoether.agora.sync

import android.content.Context
import androidx.room.withTransaction
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.data.local.SyncFact
import com.newoether.agora.data.local.SyncDetail
import com.newoether.agora.data.local.SyncMessageRow
import com.newoether.agora.data.local.SyncRoot
import com.newoether.agora.data.local.SyncMembership
import com.newoether.agora.data.local.SyncLifecycle
import com.newoether.agora.data.local.encodeSelectionMap
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

/** Desktop persists calls on a visible model row with result children, without a tool_ side chain. */
const val SYNC_INLINE_TOOL_PREFIX = "peer_call_"

/** Only the authenticated service may submit history to this adapter. */
class RoomSyncStore(private val database: ChatDatabase, private val context: Context? = null) {
    // Bounded hints only. A display consumer must still verify the actual bytes.
    private val recent = android.util.LruCache<String, String>(256)
    fun recentMedia(root: String, digest: String): String? = recent.get("$root:$digest")

    private val preflight = SyncPreflight(database, context)
    private val projection = SyncProjectionIndex()
    private val dao = database.chatDao()
    private val sync = database.syncHistoryDao()

    suspend fun shared(pair: String): Map<String, String> {
        require(validId(pair))
        return sync.active(pair).associate { checkNotNull(it.conversationId) to it.root }
    }

    // Keep the original root and identities. Retired grants are permanent barriers.
    suspend fun includeSharedHistory(pair: String): Int {
        require(validId(pair))
        return sync.includeSharedHistory(pair)
    }

    suspend fun full(pair: String): Map<String, String> {
        require(validId(pair))
        return sync.active(pair).filter { it.full }.associate { checkNotNull(it.conversationId) to it.root }
    }

    suspend fun generationActive(pair: String, root: String): Boolean {
        val binding = sync.binding(root)?.takeIf { it.pair == pair } ?: return false
        return binding.conversationId?.let { dao.getLiveRun(it) } != null
    }

    suspend fun canReceiveFull(pair: String, root: String): Boolean {
        require(validId(pair) && validId(root))
        if (!PeerLifecycle(database).canSyncRoot(pair, root)) return false
        val binding = sync.binding(root)
        if (binding != null) return binding.pair == pair && binding.conversationId != null && binding.full
        if (root.startsWith(RENEWAL)) {
            try { sync.relinkTarget(pair, root) } catch (_: RenewalBlocked) { return false }
        }
        return true
    }

    private suspend fun relink(prior: SyncMembership, binding: SyncRoot) {
        check(binding.full && binding.conversationId == prior.conversationId)
        check(sync.binding(prior.root)?.conversationId == null)
        sync.moveMembers(prior.root, binding.root)
        sync.moveFacts(prior.root, binding.root)
        sync.moveDetails(prior.root, binding.root)
    }

    suspend fun share(pair: String, conversationId: String, full: Boolean = true): String {
        require(validId(pair))
        val expected = sync.local(conversationId)
        check(expected == null || expected.pair == pair) { "This conversation already belongs to a different device pair." }
        val allowFull = full || expected?.full == true
        val media = prepareLocal(conversationId.takeIf { allowFull })
        return database.withTransaction {
            check(sync.local(conversationId) == expected)
            val prior = if (expected == null && allowFull) sync.detached(conversationId).singleOrNull() else null
            val root = expected?.root ?: prior?.let {
                checkNotNull(sync.binding(it.root)).nextGrant(pair)
            } ?: freshId()
            val binding = SyncRoot(root, pair, conversationId, allowFull)
            if (expected == null) {
                val chat = checkNotNull(dao.getConversation(conversationId)) { "Conversation unavailable." }
                sync.bind(binding)
                if (prior != null) relink(prior, binding)
                initialize(binding, chat, local = true)
            } else if (!expected.full && full) check(sync.upgrade(binding.root) == 1)
            snapshot(binding, media)
            binding.root
        }
    }

    // Persist only the grant during first send. Live generations are not exportable yet.
    suspend fun shareNew(pair: String, conversationId: String): String {
        require(validId(pair))
        check(database.inTransaction()) { "A new chat grant must belong to the admission transaction." }
        val root = freshId()
        val binding = SyncRoot(root, pair, conversationId, full = true)
        val owner = checkNotNull(dao.getConversation(conversationId))
        require(owner.origin == "user" && owner.parentConversationId == null && owner.taskId == null)
        sync.bind(binding)
        initialize(binding, checkNotNull(dao.getConversation(conversationId)), local = true)
        return root
    }

    private suspend fun initialize(binding: SyncRoot, chat: ChatEntity, local: Boolean) {
        val old = sync.state(binding.root)
        check(old == null || old.mode == "reopening" && old.pair == binding.pair)
        val initial = PeerMetadata.initial(binding.root, chat.title, chat.isPinned, local)
        val state = old?.wire?.let(PeerMetadata::decode) ?: initial
        sync.saveState(SyncLifecycle(binding.root, binding.pair, chat.id, "active", state.encode()))
        if (old != null) sync.applyLabels(chat.id, state.title!!.value, state.pin!!.value, System.currentTimeMillis())
    }

    suspend fun unshare(pair: String, conversationId: String) {
        require(validId(pair))
        database.withTransaction {
            sync.local(conversationId)?.takeIf { it.pair == pair }?.let {
                check(!sync.isHidden(conversationId))
                sync.clearState(it.root)
                sync.clearRemoved(it.root)
                if (it.full && sync.members(it.root).none { row -> row.member == it.root }) {
                    sync.saveMember(SyncMembership(it.root, it.root, conversationId, SyncPlan.empty.encode()))
                }
            }
            sync.retire(pair, conversationId)
            sync.purgeRetiredMembers()
            sync.purgeRetiredDetails()
        }
    }

    suspend fun forget(pair: String, clearLocalTrash: Boolean = false) {
        require(validId(pair))
        database.withTransaction {
            if (clearLocalTrash) {
                // Forget is local. No purge operation may escape to the former peer.
                val graph = PeerGraph(database)
                for (root in sync.roots(pair, "trash")) {
                    val grant = sync.binding(root)
                    check(grant == null || grant.pair == pair)
                    grant?.conversationId?.let { id ->
                        graph.requireRemovable(checkNotNull(sync.retained(id)))
                        graph.deleteFamily(id)
                    }
                    sync.clearState(root)
                }
                // Release offline recovery copies into the local drawer.
                for (mode in listOf("recovery", "purged")) {
                    for (root in sync.roots(pair, mode)) sync.clearState(root)
                }
            }
            check(!sync.hasRetainedTrash(pair)) { "Resolve shared Trash and recoveries before forgetting this device." }
            for (grant in sync.active(pair).filter { it.full }) {
                if (sync.members(grant.root).none { it.member == grant.root })
                    sync.saveMember(SyncMembership(grant.root, grant.root, checkNotNull(grant.conversationId), SyncPlan.empty.encode()))
            }
            sync.forgetState(pair)
            sync.retirePair(pair)
            sync.purgeRetiredMembers()
            sync.purgeRetiredDetails()
        }
    }

    /** Only after explicit Forget when the single pairing credential cannot be opened. */
    suspend fun forgetLostIdentity() = database.withTransaction {
        sync.retireOrphanedBindings()
        sync.detachLostIdentityState()
        sync.purgeRetiredMembers()
        sync.purgeRetiredDetails()
    }

    // Revalidate a single grant rather than loading every root before each file chunk.
    suspend fun isShared(pair: String, root: String): Boolean {
        require(validId(pair) && validId(root))
        if (sync.state(root)?.mode == "empty") return false
        if (!PeerLifecycle(database).canSyncRoot(pair, root)) return false
        val grant = sync.binding(root) ?: return false
        return grant.pair == pair && grant.conversationId != null
    }

    suspend fun export(pair: String): List<SyncChat> {
        require(validId(pair))
        return sync.active(pair).mapNotNull { exportRoot(pair, it.root) }
    }

    suspend fun exportRoot(
        pair: String,
        root: String,
        allowPendingMedia: Boolean = false,
        failure: (String) -> Unit = {},
    ): SyncChat? = if (allowPendingMedia) exportOffer(pair, root, emptySet(), failure)?.chat
        else export(pair, root, false, null, failure)?.chat

    suspend fun exportOffer(
        pair: String, root: String, known: Set<String>, failure: (String) -> Unit = {},
    ): SyncOffer? = try {
        export(pair, root, true, OfferBuilder.create(database, root, known, projection), failure)
    } catch (_: RetryFull) {
        export(pair, root, true, null, failure)
    }

    private suspend fun export(
        pair: String, root: String, allowPendingMedia: Boolean, builder: OfferBuilder?, failure: (String) -> Unit,
    ): SyncOffer? {
        require(validId(pair) && validId(root))
        return try {
            if (!isShared(pair, root)) return null
            val expected = sync.binding(root)?.takeIf { it.pair == pair && it.conversationId != null } ?: return null
            val offer = builder?.takeIf { expected.full }
            val media = prepareLocal(expected.conversationId.takeIf { expected.full }, allowPendingMedia, offer)
            database.withTransaction {
                if (sync.binding(root) != expected || !isShared(pair, root)) return@withTransaction null
                // Discovery is outside the transaction. Re-check before using any skipped row.
                offer?.verify(database, root)
                val chat = snapshot(expected, media, offer)
                offer?.finish(database, chat) ?: SyncOffer(chat, emptyMap(), emptySet())
            }
        } catch (error: UnsupportedHistory) {
            failure(error.code)
            null
        } catch (_: IllegalArgumentException) {
            failure("unsupported")
            null
        } catch (_: IOException) {
            failure("media")
            null
        }
    }

    internal suspend fun prepareLocal(id: String?, allowPendingMedia: Boolean = false, offer: OfferBuilder? = null) =
        preflight.prepareLocal(id, allowPendingMedia, offer)

    private suspend fun snapshot(binding: SyncRoot, media: LocalMedia, offer: OfferBuilder? = null): SyncChat {
        val owner = checkNotNull(binding.conversationId)
        if (!binding.full) return snapshotMember(binding, media, false)
        val family = database.family(owner)
        val parts = family.map { chat ->
            if (chat.id != owner && sync.messageCount(chat.id) == 0 && dao.getLiveRun(chat.id) == null)
                SyncChat(binding.root, chat.title, emptyList(), emptyList(), full = true)
            else snapshotMember(binding.copy(conversationId = chat.id), media, chat.id != owner, offer = offer)
        }
        val tree = parts.first().copy(
            runs = parts.flatMap { it.runs }.sortedBy { it.id },
            messages = parts.flatMap { it.messages }.sortedBy { it.id },
            blobs = media.referenced(),
            members = SyncFamily(database).capture(binding.root, family, parts),
            snapshots = parts.flatMap { it.snapshots.entries }.associate { it.key to it.value },
        )
        tree.validate(media.allowPending, offer?.bytes ?: 0)
        tree.owners()
        tree.checkSnapshots(offer?.omittedRuns.orEmpty())
        return tree
    }

    private suspend fun snapshotMember(
        binding: SyncRoot, media: LocalMedia, child: Boolean, revised: Boolean = false, offer: OfferBuilder? = null,
    ): SyncChat {
        val id = checkNotNull(binding.conversationId)
        val conversation = dao.getConversation(id) ?: throw UnsupportedHistory()
        supported(conversation.taskId == null && if (child)
            conversation.origin == "subagent" && conversation.parentConversationId != null
        else conversation.origin == "user" && conversation.parentConversationId == null)
        preflight.preflight(id, binding.full, checkSize = offer == null)
        val allRuns = dao.getRunsForConversationSnapshot(id)
        if (allRuns.any { !it.status.isTerminal }) throw UnsupportedHistory("busy")
        supported(allRuns.none { it.legacyAmbiguous })
        val (messages, facts) = offer?.readMember(sync, binding.root, id, allRuns.map { it.id })
            ?: (sync.rowKeys(id) to sync.facts(binding.root))
        val owners = messages.mapTo(hashSetOf()) { it.runId }
        offer?.checkBudget(sync, id, owners)
        val runs = allRuns.filter { it.id in owners }
        val parents = allRuns.associate { it.id to it.parentRunId }
        val edited = hashSetOf<String>()
        val old = facts.associateBy { it.wireId }
        val runIds = localToWire(facts, RUN, runs.map { it.id })
        val messageIds = localToWire(facts, MESSAGE, messages.map { it.id })
        val snapshots = mutableMapOf<String, String>()
        val restored = offer?.reuse(sync, binding.root, runIds, media, snapshots).orEmpty()
        // Header-only rows stay internal to validation, never sent as message bodies.
        val headers = messages.filter { offer?.omitted(it.runId) == true }.map { row ->
            SyncMessage(messageIds.getValue(row.id), row.parentId?.let { messageIds[it] ?: throw RetryFull() },
                runIds.getValue(row.runId), row.runSequence, row.participant.ordinal, row.status.ordinal,
                row.timestamp, "", null, null)
        }
        val details = mutableListOf<SyncDetail>()
        val projections = mutableMapOf<String, SyncMessage>()
        val result = SyncChat(
            binding.root,
            conversation.title,
            runs.map { row ->
                // Local branch removal may retain an empty structural ancestor.
                var parent = row.parentRunId
                var hops = 0
                while (parent != null && parent !in owners) {
                    supported(++hops <= allRuns.size && parent in parents)
                    parent = parents[parent]
                }
                SyncRun(
                    runIds.getValue(row.id), parent?.let { runIds[it] ?: throw UnsupportedHistory() },
                    row.status.ordinal, row.startedAt, checkNotNull(row.endedAt),
                )
            }.sortedBy { it.id },
            (headers + restored + messages.filterNot { offer != null && it.runId in offer.skip }.chunked(16).flatMap { page ->
                val keys = page.map { it.id }
                val previous = sync.pageDetails(binding.root, keys).associateBy { it.localId }
                val rows = sync.pageRows(id, keys)
                require(rows.size == keys.size)
                rows.map { row ->
                    if (binding.full) row.planSnapshotJson?.let { snapshots[messageIds.getValue(row.id)] = it }
                    val body = if (!binding.full) {
                        supported(textOnly(row.toolCallJson) && !row.id.startsWith("tool_") &&
                            !row.id.startsWith("result_") && !row.id.startsWith("compact_"))
                        null
                    } else {
                        TreeContent.read(row, true).also { offer?.recordFiles(row.id, it, media) }
                            .mapPaths({ media.reference(row.id, it) }) { messageIds[it] ?: throw UnsupportedHistory() }
                    }
                    val canonical = body?.encoded()
                    val message = SyncMessage(
                        messageIds.getValue(row.id),
                        row.parentId?.let { messageIds[it] ?: throw UnsupportedHistory() },
                        runIds[row.runId] ?: throw UnsupportedHistory(), row.runSequence, row.participant.ordinal,
                        row.status.ordinal, row.timestamp, if (binding.full) row.portableText() else row.text,
                        row.modelName, canonical,
                    )
                    val sizes = body?.mediaSizes(media::blob).orEmpty()
                    val saved = previous[row.id]?.copy(mediaSizes = sizes)
                    val published = if (saved == null || body == null) {
                        if (canonical != null) {
                            details += SyncDetail(binding.root, row.id, traceFingerprint(row.text, canonical), canonical, sizes)
                        }
                        message
                    } else saved.publishedTrace(message, body, old[message.id]?.digest, details)?.also {
                        if (saved != previous[row.id] && details.lastOrNull()?.localId != row.id) details.add(saved)
                    } ?: run {
                        // A text edit can reissue the generation, but cannot reauthorize different bytes.
                        val previousMedia = try {
                            Json.decodeFromString<TreeContent>(saved.wire).paths()
                        } catch (_: IllegalArgumentException) {
                            throw UnsupportedHistory("media")
                        }
                        if (previousMedia != body.paths()) throw UnsupportedHistory("media")
                        edited.add(message.runId)
                        message
                    }
                    if (media.allowPending && published != message && published.canRestoreFrom(message)) {
                        projections[message.id] = message
                    } else if (!media.allowPending && body != null && body != body.v2()) {
                        val content = TreeContent.parse(published, true)
                        val legacy = content.v2()
                        if (content != legacy) projections[message.id] = published.copy(detail = legacy.encoded())
                    }
                    published
                }
            }).sortedBy { it.id },
            full = binding.full,
            blobs = media.referenced(),
            snapshots = snapshots,
        )
        try {
            result.validate(media.allowPending, bodySizes = offer?.sizes)
        } catch (_: IllegalArgumentException) {
            throw UnsupportedHistory()
        }
        val retained = (headers + restored).mapTo(hashSetOf()) { it.id }
        val localMessages = messageIds.invert()
        val mapped = result.copy(messages = result.messages.filterNot { it.id in retained })
            .facts(runIds.invert(), localMessages).toHashSet()
        for (key in retained) {
            val fact = old[key]?.takeIf { it.localId == localMessages[key] } ?: throw RetryFull()
            mapped.add(if (fact.legacyDigest == null) fact else fact.copy(legacyDigest = null))
        }
        val currentFacts = facts.mapTo(hashSetOf()) { if (it.legacyDigest == null) it else it.copy(legacyDigest = null) }
        val additions = mapped - currentFacts
        val runByMessage = result.messages.associate { it.id to it.runId }
        for (fact in additions) {
            val owner = if (fact.kind == RUN) fact.wireId else runByMessage.getValue(fact.wireId)
            if (fact.wireId in old || owner in old) edited.add(owner)
        }
        if (edited.isNotEmpty()) {
            if (offer != null && offer.skip.isNotEmpty()) throw RetryFull()
            supported(binding.full && !revised)
            sync.reissue(result, facts, edited)
            return snapshotMember(binding, media, child, revised = true, offer = offer)
        }
        supported(binding.full || mapped.containsAll(currentFacts))
        if (additions.isNotEmpty()) sync.remember(additions.toList())
        if (details.isNotEmpty()) sync.rememberDetails(details)
        offer?.collect(result, runIds.invert(), localMessages, projections.keys, mapped)
        if (projections.isEmpty()) return result
        val projected = result.copy(messages = result.messages.map { projections[it.id] ?: it })
        projected.validate(media.allowPending)
        if (media.allowPending) {
            // A verified restoration changes what the peer can see. Its digest must also
            // become the one used by deletion, replay barriers and all subsequent edits.
            val updated = projections.values.map { original ->
                val fact = old.getValue(original.id)
                require(sync.upgradeTraceDigest(binding.root, fact.wireId, original.digest()) == 1)
                val body = TreeContent.parse(original, true)
                SyncDetail(binding.root, fact.localId, traceFingerprint(original.text, original.detail),
                    checkNotNull(original.detail), body.mediaSizes(media::blob))
            }
            sync.rememberDetails(updated)
        }
        return projected
    }

    private fun localToWire(facts: List<SyncFact>, kind: String, ids: List<String>): Map<String, String> {
        val known = facts.filter { it.kind == kind }.associate { it.localId to it.wireId }
        return ids.associateWith { known[it] ?: freshId() }
    }

    private fun Map<String, String>.invert() = entries.associate { it.value to it.key }

    private fun SyncChat.facts(runsByWire: Map<String, String>, messagesByWire: Map<String, String>) =
        runs.map { SyncFact(root, RUN, it.id, runsByWire.getValue(it.id), it.digest()) } +
            messages.map { SyncFact(root, MESSAGE, it.id, messagesByWire.getValue(it.id), it.digest()) }

    suspend fun apply(pair: String, chat: SyncChat, allowPendingMedia: Boolean = false): Boolean = try {
        applyHistory(pair, chat, allowPendingMedia, reuse = true)
    } catch (_: RetryFull) {
        applyHistory(pair, chat, allowPendingMedia, reuse = false)
    }

    private suspend fun applyHistory(pair: String, chat: SyncChat, allowPendingMedia: Boolean, reuse: Boolean): Boolean {
        require(validId(pair))
        check(PeerLifecycle(database).canSyncRoot(pair, chat.root))
        val incoming = chat.copy(
            runs = chat.runs.toList(), messages = chat.messages.toList(), blobs = chat.blobs.toList(),
        )
        incoming.validate(allowPendingMedia)
        incoming.owners()
        incoming.checkSnapshots()
        val before = sync.binding(chat.root)
        require(before == null || before.pair == pair && before.conversationId != null && (!chat.full || before.full))
        // Validate every row, but keep only small references during the transaction.
        val needed = hashSetOf<String>()
        val kinds = mutableMapOf<String, String?>()
        val calls = hashSetOf<String>()
        val prefixes = mutableMapOf<String, String>()
        for (message in incoming.messages) {
            if (!allowPendingMedia) TreeContent.parse(message, false)
            val links = message.checkedLinks()
            needed.addAll(links.media)
            kinds[message.id] = links.kind
            prefixes[message.id] = links.prefix
            calls.addAll(links.calls)
        }
        require(calls.all { kinds[it] == "tool" })
        val empty = sync.state(chat.root)?.mode == "empty"
        val prior = if (before == null && chat.full) sync.relinkTarget(pair, chat.root) else null
        val offer = if (reuse && allowPendingMedia && before?.full == true && !empty)
            OfferBuilder.create(database, chat.root, emptySet(), projection) else null
        val localMedia = prepareLocal(before?.conversationId?.takeIf { before.full && !empty } ?: prior?.conversationId,
            allowPendingMedia, offer)
        val media = IncomingMedia(context, pair)
        return withContext(Dispatchers.IO) {
            try {
                media.prepare(incoming.blobs, localMedia, needed)
                currentCoroutineContext().ensureActive()
                // A cancellation between SQLite commit and file adoption must never erase
                // already referenced bytes. Keep the two decisions together.
                withContext(NonCancellable) {
                    val changed = merge(pair, incoming, before, prior, kinds, prefixes, localMedia, media, offer)
                    media.commit()
                    for (file in incoming.blobs) {
                        if (media.available(file.hash)) media.blob(file.hash)?.let {
                            recent.put("${incoming.root}:${file.hash}", it.path)
                        }
                    }
                    changed
                }
            } finally {
                media.rollback()
            }
        }
    }

    private suspend fun merge(
        pair: String,
        offered: SyncChat,
        before: SyncRoot?,
        prior: SyncRoot?,
        kinds: Map<String, String?>,
        prefixes: Map<String, String>,
        localMedia: LocalMedia,
        media: IncomingMedia,
        offer: OfferBuilder?,
    ): Boolean = database.withTransaction {
        check(PeerLifecycle(database).canSyncRoot(pair, offered.root))
        var binding = sync.binding(offered.root)
        require(binding == before) {
            "Conversation no longer shared with this device."
        }
        if (before == null && offered.full) check(sync.relinkTarget(pair, offered.root) == prior)
        if (prior != null) {
            val id = checkNotNull(prior.conversationId)
            val previous = if (prior.pair == pair) sync.retireForRenewal(prior, id) else null
            val member = sync.detached(id).single()
            check(member.root == prior.root && sync.local(id) == null)
            val restored = SyncRoot(offered.root, pair, id, true)
            sync.bind(restored)
            relink(member, restored)
            if (previous != null) sync.restoreMetadata(previous, offered.root)
            else initialize(restored, checkNotNull(dao.getConversation(id)), local = false)
            binding = restored
        }
        val state = sync.state(offered.root)
        val local = binding?.let {
            if (state?.mode == "empty") SyncChat(offered.root, "", emptyList(), emptyList(), full = true)
            else {
                offer?.verify(database, offered.root)
                snapshot(it, localMedia, offer).also { tree -> offer?.finish(database, tree) }
            }
        }
        if (prior != null && prior.pair != pair) {
            // A former peer does not get private additions from the disconnected period.
            val present = offered.runs.mapTo(hashSetOf()) { it.id }
            check(checkNotNull(local).runs.all { it.id in present } && local.members == offered.members) {
                "Share this conversation here too to include offline changes."
            }
        }
        val known = sync.facts(offered.root)
        val removed = state?.wire?.let(PeerMetadata::decode)?.removed.orEmpty()
        val incoming = offered.withoutRetiredHistory(local, known, removed)
        val existingRuns = local?.runs.orEmpty().associateBy { it.id }
        val existingMessages = local?.messages.orEmpty().associateBy { it.id }
        for (run in offered.runs) require(existingRuns[run.id]?.equals(run) != false)
        val enrich = mutableSetOf<String>()
        val restore = mutableSetOf<String>()
        val visible = incoming.messages.mapTo(hashSetOf()) { it.id }
        for (message in offered.messages) {
            val existing = existingMessages[message.id] ?: continue
            if (localMedia.allowPending && message != existing) {
                if (existing.canRestoreFrom(message)) {
                    if (message.id in visible) restore += message.id
                    continue
                }
                if (message.canRestoreFrom(existing)) continue
            }
            require(existing.copy(detail = message.detail) == message)
            if (message.detail != null && existing.detail != message.detail) {
                require(existing.detail == null && kinds.getValue(message.id) == null)
                if (message.id in visible) enrich += message.id
            }
        }

        val newRuns = incoming.runs.filter { it.id !in existingRuns }
        val newMessages = incoming.messages.filter { it.id !in existingMessages }
        val repairs = if (localMedia.allowPending) known.filter {
            it.kind == MESSAGE && it.wireId in visible && it.wireId !in enrich && it.wireId in existingMessages &&
                (it.wireId in restore || localMedia.missing(it.localId).values.any { blob ->
                    media.available(blob.hash) || blob.size < 0 && (media.blob(blob.hash)?.size ?: -1) >= 0
                })
        } else emptyList()
        val conversationId = binding?.conversationId ?: UUID.randomUUID().toString()
        val owners = offered.owners()
        var planChanged = false
        val memberStore = SyncFamily(database)
        val existingOwners = if (binding != null)
            memberStore.merge(offered, local, conversationId) { planChanged = true } else null
        for (message in offered.messages) {
            if (message.id !in existingMessages) continue
            val frozen = offered.snapshots[message.id] ?: continue
            val prior = local?.snapshots?.get(message.id)
            require(prior == null || prior == frozen)
            if (prior == null && message.id in visible) {
                val saved = checkNotNull(dao.getMessage(known.single { it.wireId == message.id }.localId))
                dao.upsertMessage(saved.copy(planSnapshotJson = frozen))
                planChanged = true
            }
        }
        if (!planChanged && newRuns.isEmpty() && newMessages.isEmpty() && enrich.isEmpty() && repairs.isEmpty())
            return@withTransaction prior != null
        require(newMessages.none { it.runId in existingRuns }) { "A settled Run cannot grow." }
        if (local != null) {
            val byId = incoming.messages.associateBy { it.id }
            local.copy(
                runs = local.runs + newRuns,
                messages = local.messages.map { if (it.id in enrich || it.id in restore) byId.getValue(it.id) else it } + newMessages,
                blobs = (local.blobs + incoming.blobs).sortedByDescending { it.size }.distinctBy { it.hash },
            ).validate(localMedia.allowPending)
        }
        // An imported answer cannot authorize serving local device files back to its author.
        val runMap = wireToLocal(known, RUN, incoming.runs.map { it.id }) { "peer_" }
        val inlineCalls = incoming.messages.asSequence()
            .filter { kinds.getValue(it.id) == "result" }
            .mapNotNull { it.parentId }
            .filter { kinds.getValue(it) == null }
            .toSet()
        require(incoming.messages.none { it.id in inlineCalls && it.role != 1 })
        val messageMap = wireToLocal(known, MESSAGE, incoming.messages.map { it.id }) {
            if (it in inlineCalls) SYNC_INLINE_TOOL_PREFIX else prefixes.getValue(it)
        }
        val portableIds = messageMap.invert()
        val details = mutableListOf<SyncDetail>()
        if (repairs.isNotEmpty()) {
            val byId = incoming.messages.associateBy { it.id }
            for (fact in repairs) {
                val original = byId.getValue(fact.wireId).takeIf { it.id in restore }
                val current = checkNotNull(dao.getMessage(fact.localId))
                val paths = localMedia.missing(fact.localId).filterValues { media.available(it.hash) }
                    .mapValues { media.resolve(MEDIA_PREFIX + it.value.hash) }
                val body = TreeContent.parse(byId.getValue(fact.wireId), localMedia.allowPending)
                val previous = sync.pageDetails(incoming.root, listOf(fact.localId)).single()
                val sizes = body.mediaSizes(media::blob)
                if (paths.isNotEmpty() || original != null) {
                    val updated = current.repaired(paths, original?.let { body }, original?.text ?: current.text)
                    dao.upsertMessage(updated)
                    if (original != null) {
                        val projected = TreeContent.read(updated.toSyncRow(), true)
                            .mapPaths({ raw ->
                                if (raw.removePrefix("file://") in paths.values) media.reference(raw)
                                else localMedia.reference(fact.localId, raw)
                            }, portableIds::getValue).encoded()
                        require(sync.upgradeTraceDigest(incoming.root, fact.wireId, original.digest()) == 1)
                        details += previous.copy(
                            wire = checkNotNull(original.detail), mediaSizes = sizes,
                            fingerprint = traceFingerprint(updated.text, projected),
                        )
                        continue
                    }
                }
                if (previous.mediaSizes != sizes) details += previous.copy(mediaSizes = sizes)
            }
        }
        val runs = parentFirst(incoming.runs, SyncRun::id, SyncRun::parentId)
        val messages = parentFirst(incoming.messages, SyncMessage::id, SyncMessage::parentId)
        // Parallel result siblings are not separate UI branches. Follow the sibling
        // that leads to the next visible pass, independent of random portable IDs.
        val parents = messages.mapNotNullTo(hashSetOf()) { it.parentId }
        val selectionOrder = messages.sortedBy { it.parentId in inlineCalls && it.id !in parents }
        val now = System.currentTimeMillis()
        if (binding == null) {
            check(dao.getConversation(conversationId) == null)
            dao.upsertConversation(ChatEntity(
                id = conversationId,
                title = incoming.title,
                lastUpdated = now,
                dataChangedAt = now,
                selectedBranchesJson = initialSelections(selectionOrder.filter { owners[it.runId] == offered.root }, messageMap, SyncMessage::id, SyncMessage::parentId),
                selectedRunBranchesJson = initialSelections(runs.filter { owners[it.id] == offered.root }, runMap, SyncRun::id, SyncRun::parentId),
            ))
            val created = SyncRoot(incoming.root, pair, conversationId, incoming.full)
            sync.bind(created)
            initialize(created, checkNotNull(dao.getConversation(conversationId)), local = false)
        } else {
            if (state?.mode == "empty") {
                sync.saveState(state.copy(mode = "active"))
                check(dao.updateSelectionsForRunDeletion(
                    conversationId,
                    initialSelections(selectionOrder.filter { owners[it.runId] == offered.root }, messageMap, SyncMessage::id, SyncMessage::parentId),
                    initialSelections(runs.filter { owners[it.id] == offered.root }, runMap, SyncRun::id, SyncRun::parentId),
                    now,
                ) == 1)
            } else check(dao.touchConversationData(conversationId, now) == 1)
        }
        val destinations = existingOwners ?: memberStore.merge(offered, local, conversationId) {}
        for (member in offered.members.filter { it.parent != null && it.runs.isNotEmpty() }) {
            val target = destinations.getValue(member.runs.first())
            if (sync.messageCount(target) == 0) {
                check(dao.updateSelectionsForRunDeletion(target,
                    initialSelections(selectionOrder.filter { owners[it.runId] == member.id }, messageMap, SyncMessage::id, SyncMessage::parentId),
                    initialSelections(runs.filter { owners[it.id] == member.id }, runMap, SyncRun::id, SyncRun::parentId), now) == 1)
            }
        }
        for (run in runs) {
            if (run.id in existingRuns) continue
            val status = RunStatus.entries[run.status]
            dao.insertRun(RunEntity(
                id = runMap.getValue(run.id),
                conversationId = destinations.getValue(run.id),
                parentRunId = run.parentId?.let(runMap::getValue),
                status = status,
                activeSlot = null,
                startedAt = run.startedAt,
                lastCheckpointAt = run.endedAt,
                endedAt = run.endedAt,
                endReason = when (status) {
                    RunStatus.COMPLETED -> RunEndReason.MODEL_COMPLETED
                    RunStatus.STOPPED -> RunEndReason.USER_STOPPED
                    RunStatus.FAILED -> RunEndReason.PROVIDER_ERROR
                    else -> error("Cannot import a live Run.")
                },
            ))
        }
        for (message in messages) {
            if (message.id in existingMessages && message.id !in enrich) continue
            val row = MessageEntity(
                id = messageMap.getValue(message.id),
                parentId = message.parentId?.let(messageMap::getValue),
                conversationId = destinations.getValue(message.runId),
                planSnapshotJson = offered.snapshots[message.id],
                text = message.text,
                status = MessageStatus.entries[message.status],
                participant = Participant.entries[message.role],
                timestamp = message.timestamp,
                modelName = message.model,
                runId = runMap.getValue(message.runId),
                runSequence = message.sequence,
                consumedAtPass = if (message.role == 0) 0 else null,
            )
            val body = TreeContent.parse(message, localMedia.allowPending)
            val complete = body.applyTo(row, media, messageMap)
            if (message.id in enrich) {
                val current = checkNotNull(dao.getMessage(row.id))
                dao.upsertMessage(body.applyTo(current, media, messageMap))
            } else dao.insertMessage(complete)
            message.detail?.let { wire ->
                val projected = TreeContent.read(complete.toSyncRow(), true)
                    .mapPaths(media::reference, portableIds::getValue).encoded()
                val sizes = body.mediaSizes(media::blob)
                details += SyncDetail(incoming.root, row.id, traceFingerprint(row.text, projected), wire, sizes)
            }
        }
        val additions = incoming.copy(runs = newRuns, messages = newMessages).facts(runMap, messageMap)
        val replaced = known.filter { it.localId == "retired:" + it.wireId }.mapTo(hashSetOf()) { it.wireId }
        for (fact in additions) if (fact.wireId in replaced) {
            check(sync.rebindRevision(fact.root, fact.wireId, fact.localId) == 1)
            if (fact.kind == MESSAGE) check(sync.upgradeTraceDigest(fact.root, fact.wireId, fact.digest) == 1)
        }
        sync.remember(additions.filterNot { it.wireId in replaced })
        if (details.isNotEmpty()) sync.rememberDetails(details)
        true
    }

    private fun MessageEntity.toSyncRow() = SyncMessageRow(
        id, parentId, runId, runSequence, participant, status, timestamp, text, modelName,
        toolCallJson, images, attachmentMeta, thoughts, thoughtTitle, thoughtTimeMs, tokenCount, consumedAtPass,
        inputTokenCount, cachedInputTokenCount, cacheWriteInputTokenCount, uncachedInputTokenCount,
        outputTokenCount, reasoningTokenCount, generationDurationMs,
    )

    private fun wireToLocal(
        facts: List<SyncFact>, kind: String, ids: List<String>, prefix: (String) -> String = { "" },
    ): Map<String, String> {
        val known = facts.filter { it.kind == kind && it.localId != "retired:" + it.wireId }
            .associate { it.wireId to it.localId }
        return ids.associateWith { known[it] ?: (prefix(it) + UUID.randomUUID()) }
    }

    private fun <T> initialSelections(
        ordered: List<T>, ids: Map<String, String>, id: (T) -> String, parent: (T) -> String?,
    ): String {
        val selected = linkedMapOf<String?, String>()
        for (item in ordered) selected.putIfAbsent(parent(item)?.let(ids::getValue), ids.getValue(id(item)))
        return encodeSelectionMap(selected)
    }

    class UnsupportedHistory internal constructor(val code: String = "unsupported") : IllegalStateException(
        "Share a settled conversation with available attachments.",
    )

    private fun supported(value: Boolean) {
        if (!value) throw UnsupportedHistory()
    }

    private fun textOnly(json: String?): Boolean {
        if (json.isNullOrBlank()) return true
        return try {
            Json.decodeFromString<List<MessageSegment>>(json).all {
                it.type in setOf("answer", "thought") && it.toolName == null && it.toolImages.isEmpty()
            }
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
