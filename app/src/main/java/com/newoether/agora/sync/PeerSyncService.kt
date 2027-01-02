package com.newoether.agora.sync

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.util.SecretCrypto
import java.io.File
import java.net.Socket
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class PeerSyncState(
    val enabled: Boolean = false,
    val paired: Boolean = false,
    val status: String = "Off",
    val comparison: String? = null,
)

internal enum class ChatSyncChange { START, PAUSE, STOP, RETRY }

internal class PeerSyncService(context: Context, database: ChatDatabase, private val scope: CoroutineScope,
    val libraries: LibraryGrants,
) {
    private val store = RoomSyncStore(database, context)
    private val lifecycle = PeerLifecycle(database, context)
    @Volatile private var delivery = PeerLifeDelivery()
    @Volatile private var lifePending = emptySet<String>()
    private val watch = database.syncHistoryDao()
    private val chats = database.chatDao()
    private val incoming = File(context.noBackupFilesDir, "peer-incoming")
    private val progress = PeerSyncProgress()
    internal val answers = AnswerTransfers(context, watch, store, { pairId?.takeIf { state.value.enabled } })
    val chatStatuses = progress.statuses
    val chatSwitches = progress.chatSwitches
    val lastConfirmed = progress.lastConfirmed
    private var observer: Job? = null
    private val grants = Mutex()
    private var forgetting = false
    private val file = AtomicFile(File(context.noBackupFilesDir, "peer-sync-v1"))
    private val setting = context.getSharedPreferences("peer-sync-runtime", Context.MODE_PRIVATE)
    private val autoForPair = MutableStateFlow(setting.getString("autoForPair", null))
    val newChatsFor: StateFlow<String?> = autoForPair

    val pairId: String? get() = profile?.pair
    @Volatile var pauseGeneration = setting.getLong("pauseGeneration", 0L)
        private set
    val audience: String get() = "Desktop · " + pairId.orEmpty().take(8).uppercase()

    @Synchronized
    fun setNewChats(enable: Boolean, audience: String?) {
        val pair = pairId ?: return
        if (forgetting || pair != audience) return
        val value = pair.takeIf { enable }
        setting.edit().putString("autoForPair", value).apply()
        autoForPair.value = value
    }

    // Called inside the first-input Room transaction. Do not wait on the grants mutex
    // here: a manual grant may already own it while waiting for this same database.
    suspend fun grantNew(expectedPair: String, expectedGeneration: Long, conversationId: String) {
        fun validate() = synchronized(this) {
            check(!forgetting && state.value.enabled && pairId == expectedPair && pauseGeneration == expectedGeneration)
        }
        validate()
        store.shareNew(expectedPair, conversationId)
        validate()
    }

    fun retry(conversationId: String) {
        if (state.value.enabled) progress.retry(conversationId)
    }

    private val mutableState = MutableStateFlow(PeerSyncState())
    val state: StateFlow<PeerSyncState> = mutableState
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val historyChanges: SharedFlow<Unit> = changes
    @Volatile private var profile: PhoneProfile? = null
    // Use the enrolled identities. No device names are sent over the network.
    val desktopAddress: String? get() = profile?.host?.let(com.newoether.agora.util.Tailcat::label)
    val phoneTag: String? get() = profile?.keys?.id?.hex()?.take(8)?.uppercase()
    private var job: Job? = null
    private val connection = PeerConnection()
    private var version = 0L

    init {
        if (file.baseFile.exists()) {
            try {
                val stored = file.readFully().decodeToString()
                require(SecretCrypto.isEncrypted(stored))
                profile = PhoneProfile.load(Base64.getDecoder().decode(SecretCrypto.decrypt(stored)))
                libraries.restore(checkNotNull(profile))
                val enabled = setting.getBoolean("enabled", false)
                mutableState.value = PeerSyncState(enabled, true, if (enabled) "Connecting" else "Paused")
                observe(checkNotNull(profile))
            } catch (_: Exception) {
                // Keep the Forget action available even after loss of a keystore key.
                mutableState.value = PeerSyncState(paired = true, status = "Storage unavailable")
            }
        }
    }

    private fun observe(paired: PhoneProfile) {
        observer?.cancel()
        delivery = PeerLifeDelivery()
        lifePending = emptySet()
        progress.network(if (state.value.enabled) "Connecting" else "Paused")
        observer = scope.launch(Dispatchers.IO) {
            try {
                refreshLifecycle(paired)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep observing edits. The next authenticated exchange retries the read.
                if (profile === paired) mutableState.value = state.value.copy(status = "Storage unavailable")
            }
            watch.watchShares(paired.pair).distinctUntilChanged().collect { rows ->
                synchronized(this@PeerSyncService) {
                    if (profile === paired) {
                        val previousChats = chatStatuses.value.keys
                        progress.observe(rows)
                        if (chatStatuses.value.keys != previousChats) changes.tryEmit(Unit)
                        if (state.value.status == "Synced" && chatStatuses.value.any { it.value !in setOf("Synced", "Paused") }) {
                            mutableState.value = PeerSyncState(true, true, "Some chats pending")
                        }
                    }
                }
            }
        }
    }

    fun destination(invitation: String): String? = runCatching { com.newoether.agora.util.Tailcat.label(Invitation.parse(invitation.trim()).host) }.getOrNull()

    private fun persist(paired: PhoneProfile) {
        val sealed = SecretCrypto.encrypt(Base64.getEncoder().encodeToString(paired.serialize()))
        require(SecretCrypto.isEncrypted(sealed))
        val output = file.startWrite()
        try {
            output.write(sealed.toByteArray())
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun join(invitation: String) = start(invitation.trim())
    fun resume() = start(null)

    @Synchronized
    private fun start(invitation: String?) {
        if (forgetting || job?.isActive == true || (invitation == null) != (profile != null)) return
        if (invitation != null && state.value.paired) return
        if (Build.VERSION.SDK_INT < 29) {
            mutableState.value = PeerSyncState(false, profile != null, "TLS 1.3 required")
            return
        }
        val generation = ++version
        mutableState.value = PeerSyncState(true, profile != null, "Connecting")
        if (profile != null) setting.edit().putBoolean("enabled", true).apply()
        job = scope.launch(Dispatchers.IO) {
            var current = profile
            if (current == null) {
                try {
                    val invite = Invitation.parse(checkNotNull(invitation))
                    val enrolled = connection.open(125000L) { raw ->
                        PeerTransport.enroll(raw, invite) { code ->
                            publish(generation, PeerSyncState(true, false, "Verify code", code))
                        }
                    }
                    synchronized(this@PeerSyncService) {
                        check(generation == version)
                        persist(enrolled)
                        profile = enrolled
                        setting.edit().putBoolean("enabled", true).apply()
                        mutableState.value = PeerSyncState(true, true, "Paired")
                        observe(enrolled)
                    }
                    current = enrolled
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    publish(generation, PeerSyncState(status = "Pairing failed"))
                    return@launch
                }
            }
            val active = checkNotNull(current)
            try {
                grants.withLock {
                    currentCoroutineContext().ensureActive()
                    if (store.includeSharedHistory(active.pair) > 0) changes.tryEmit(Unit)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                publish(generation, PeerSyncState(false, true, "Storage unavailable"))
                return@launch
            }
            val inventory = PeerInventory()
            var backoff = 2000L
            while (isActive) {
                try {
                    val complete = connection.open(120000L) { raw -> exchange(raw, active, inventory, generation) }
                    publish(generation, PeerSyncState(true, true, if (complete) "Synced" else "Some chats pending"))
                    backoff = 2000L
                    progress.waitForChanges()
                } catch (_: PeerUpgradeRequired) {
                    publish(generation, PeerSyncState(true, true, "Update both devices to sync"))
                    progress.waitForRetry(30000L)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    publish(generation, PeerSyncState(true, true, "Waiting for desktop"))
                    progress.waitForRetry(backoff + kotlin.random.Random.nextLong(500L))
                    backoff = minOf(backoff * 2, 30000L)
                }
            }
        }
    }

    private suspend fun exchange(raw: Socket, peer: PhoneProfile, inventory: PeerInventory, generation: Long): Boolean {
        val pair = peer.pair
        return PeerTransport.connect(raw, peer.host, bytes(peer.desktop[2]), peer.keys, answers = true).use { tls ->
            var pending = emptyMap<String, com.newoether.agora.data.local.ShareStamp?>()
            val rejected = mutableSetOf<String>()
            val failures = mutableMapOf<String, String>()
            val protocol = PeerProtocol(peer, tls.inputStream, tls.outputStream, File(incoming, pair),
                progress = { root, status ->
                    synchronized(this) {
                        check(generation == version)
                        if (root in rejected) return@PeerProtocol
                        if (status.isBlockedSync()) rejected.add(root)
                        progress.report(root, status, pending[root])
                    }
                },
                cached = { store.exportRoot(pair, it, allowPendingMedia = true) },
                canReceiveFull = { store.canReceiveFull(pair, it) },
                generationActive = { store.generationActive(pair, it) },
                inventory = inventory,
                proofs = ReopenProof(watch, pair),
                offer = { root, known -> store.exportOffer(pair, root, known) { failures[root] = it } },
            )
            val v6 = libraries.upgraded(pair)
            val transcript = protocol.authenticateSession(if (v6) 6 else 5)
            val meta = PeerLifeProtocol(peer, tls.inputStream, tls.outputStream)
            val states = lifecycle.export(pair)
            val session = delivery
            val reopen = lifecycle.reopening(pair)
            inventory.receipts.keys.removeAll(reopen.toSet())
            val metadataSent = meta.send(session, states, reopen) { root ->
                currentCoroutineContext().ensureActive()
                val row = watch.state(root)
                row?.pair == pair && row.mode !in setOf("paused", "removed", "recovery") && row.wire == states[root]
            }
            val previous = lifePending
            var metadataChanged = false
            meta.receive({ root, json ->
                currentCoroutineContext().ensureActive()
                if (lifecycle.apply(pair, root, json)) {
                    inventory.receipts.remove(root)
                    metadataChanged = true
                }
            }, { root ->
                session.invalidate(root)
                progress.request(root)
            })
            refreshLifecycle(peer, states.takeUnless { metadataChanged })
            if (previous != lifePending || metadataChanged) changes.tryEmit(Unit)
            val roots = store.shared(pair).values
            inventory.receipts.keys.retainAll(roots.toHashSet())
            pending = progress.pending(roots)
            synchronized(this) {
                check(generation == version)
                progress.network(null)
            }
            val allowed: suspend (String) -> Boolean = { root ->
                currentCoroutineContext().ensureActive()
                store.isShared(pair, root)
            }
            val sent = protocol.sendRoots(pending.keys, { root ->
                store.exportRoot(pair, root, allowPendingMedia = true) { failures[root] = it }
            }, allowed) { root ->
                val stamp = pending[root]
                when {
                    stamp == null -> "Some chats pending"
                    failures[root] == "busy" || chats.getLiveRun(stamp.conversationId) != null -> "Generation active"
                    failures[root] == "media" -> "Missing attachment"
                    failures[root] == "limit" -> "History limit"
                    failures[root] == "unsupported" -> "Unsupported history"
                    else -> "Sync blocked"
                }
            }
            val received = protocol.receiveChats({ chat ->
                currentCoroutineContext().ensureActive()
                check(lifecycle.canSyncRoot(pair, chat.root))
                if (store.apply(pair, chat, allowPendingMedia = true)) changes.tryEmit(Unit)
            }, inventory.receipts, allowed)
            if (v6) LibraryExchange(peer, tls.inputStream, tls.outputStream, libraries, transcript).exchange()
            if (tls.applicationProtocol == "agora-peer/1+media") {
                AnswerExchange(peer, tls.inputStream, tls.outputStream, File(incoming, pair), answers).exchange()
            } else answers.page().forEach { it.done.complete(null) }
            sent && received && metadataSent && chatStatuses.value.values.all { it == "Synced" || it == "Paused" }
        }
    }

    @Synchronized
    private fun publish(generation: Long, value: PeerSyncState) {
        if (generation == version) {
            if (value.status == "Waiting for desktop" || value.status == "Update both devices to sync")
                progress.network(value.status)
            mutableState.value = value
        }
    }

    @Synchronized
    fun stop() {
        ++version
        progress.network("Paused")
        job?.cancel()
        job = null
        connection.close()
        pauseGeneration++
        setting.edit().putBoolean("enabled", false).putLong("pauseGeneration", pauseGeneration).apply()
        mutableState.value = PeerSyncState(false, profile != null, if (profile != null) "Paused" else "Off")
    }

    @Synchronized
    fun forget(audience: String?) {
        if (forgetting || audience != pairId) return
        setting.edit().remove("autoForPair").apply()
        autoForPair.value = null
        forgetting = true
        val previous = job
        stop()
        val old = profile
        mutableState.value = PeerSyncState(paired = true, status = "Paused")
        scope.launch(Dispatchers.IO) {
            try {
                previous?.join()
                connection.awaitClosed()
                grants.withLock {
                    if (old != null) {
                        libraries.forget(old.pair)
                        store.forget(old.pair, clearLocalTrash = true)
                        val directory = File(incoming, old.pair)
                        pruneIncoming(directory)
                        pruneIncoming(File(directory, "answers"))
                    } else store.forgetLostIdentity()
                    file.delete()
                    check(!file.baseFile.exists())
                    synchronized(this@PeerSyncService) {
                        observer?.cancel()
                        progress.observe(emptyList())
                        profile = null
                        mutableState.value = PeerSyncState()
                    }
                }
            } catch (_: Exception) {
                mutableState.value = PeerSyncState(paired = true, status = "Storage unavailable")
            } finally {
                synchronized(this@PeerSyncService) { forgetting = false }
            }
        }
    }

    suspend fun shared(): Map<String, String> = withContext(Dispatchers.IO) {
        profile?.let { store.shared(it.pair) }.orEmpty()
    }

    fun lifecyclePending(root: String): Boolean = root in lifePending

    suspend fun managedChats(): List<PeerRecord> = withContext(Dispatchers.IO) {
        profile?.let { lifecycle.list(it.pair) }.orEmpty()
    }

    private suspend fun refreshLifecycle(peer: PhoneProfile, snapshot: Map<String, String>? = null) {
        val states = snapshot ?: lifecycle.export(peer.pair)
        val paused = watch.roots(peer.pair, "paused").toSet()
        val pending = states.filterNot { (root, json) -> delivery.confirmed(root, json) }.keys.toSet()
        synchronized(this) {
            if (peer !== profile) return
            lifePending = pending
            progress.lifecycle(paused, pending)
        }
    }

    suspend fun manage(root: String, action: String, audience: String?): String? = withContext(Dispatchers.IO) {
        val paired = checkNotNull(profile)
        check(paired.pair == audience)
        grants.withLock {
            synchronized(this@PeerSyncService) { check(!forgetting && profile === paired) }
            val confirmed = if (action == "remove") {
                checkNotNull(watch.stamp(root))
            } else null
            val result = lifecycle.act(paired.pair, root, action, confirmed)
            if (action != "copy" && action != "recover") {
                delivery.invalidate(root)
                progress.request(root)
            }
            refreshLifecycle(paired)
            changes.tryEmit(Unit)
            result
        }
    }

    suspend fun emptyTrash(audience: String, items: List<PeerRecord>) = grants.withLock {
        val paired = synchronized(this@PeerSyncService) {
            check(!forgetting)
            checkNotNull(profile).also { check(it.pair == audience) }
        }
        lifecycle.emptyTrash(audience, items)
        items.forEach { delivery.invalidate(it.root) }
        progress.request(items.first().root)
        changes.tryEmit(Unit)
        refreshLifecycle(paired)
    }

    suspend fun setChatSync(id: String, enabled: Boolean, audience: String?) =
        changeChatSync(id, if (enabled) ChatSyncChange.START else ChatSyncChange.PAUSE, audience)

    suspend fun unshare(id: String, audience: String?) = changeChatSync(id, ChatSyncChange.STOP, audience)

    /** Recheck delayed confirmations after admission, serialized with Stop, Forget and regrant.
     * The predicate may read Room but must never try to acquire the grant lock itself. */
    suspend fun changeChatSync(
        id: String,
        action: ChatSyncChange,
        audience: String?,
        stillCurrent: (suspend () -> Boolean)? = null,
    ) = withContext(Dispatchers.IO) {
        val paired = checkNotNull(profile)
        check(audience == paired.pair)
        grants.withLock {
            if (stillCurrent != null) check(stillCurrent())
            currentCoroutineContext().ensureActive()
            synchronized(this@PeerSyncService) {
                check(!forgetting && profile === paired)
                if (action == ChatSyncChange.RETRY) {
                    check(state.value.enabled && chatStatuses.value[id]?.canRetrySync() == true)
                    retry(id)
                    return@withContext
                }
            }
            // Only explicit Stop retires the grant.
            if (action == ChatSyncChange.STOP) store.unshare(paired.pair, id)
            else {
                val root = lifecycle.setChatSync(paired.pair, id, action == ChatSyncChange.START)
                delivery.invalidate(root)
                progress.request(root)
            }
            refreshLifecycle(paired)
            changes.tryEmit(Unit)
        }
        synchronized(this@PeerSyncService) {
            if (profile === paired && state.value.status == "Synced") {
                mutableState.value = state.value.copy(status = "Some chats pending")
            }
        }
    }
}
