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
import kotlinx.coroutines.delay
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

internal class PeerSyncService(context: Context, database: ChatDatabase, private val scope: CoroutineScope) {
    private val store = RoomSyncStore(database, context)
    private val watch = database.syncHistoryDao()
    private val chats = database.chatDao()
    private val incoming = File(context.noBackupFilesDir, "peer-incoming")
    private val progress = PeerSyncProgress()
    val chatStatuses = progress.statuses
    private var observer: Job? = null
    private val grants = Mutex()
    private var forgetting = false
    private val file = AtomicFile(File(context.noBackupFilesDir, "peer-sync-v1"))
    private val setting = context.getSharedPreferences("peer-sync-runtime", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(PeerSyncState())
    val state: StateFlow<PeerSyncState> = mutableState
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val historyChanges: SharedFlow<Unit> = changes
    @Volatile private var profile: PhoneProfile? = null
    // Use the enrolled identities. No device names are sent over the network.
    val desktopAddress: String? get() = profile?.host
    val phoneTag: String? get() = profile?.keys?.id?.hex()?.take(8)?.uppercase()
    private var job: Job? = null
    private var socket: Socket? = null
    private var version = 0L

    init {
        if (file.baseFile.exists()) {
            try {
                val stored = file.readFully().decodeToString()
                require(SecretCrypto.isEncrypted(stored))
                profile = PhoneProfile.load(Base64.getDecoder().decode(SecretCrypto.decrypt(stored)))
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
        progress.network(if (state.value.enabled) "Connecting" else "Paused")
        observer = scope.launch(Dispatchers.IO) {
            watch.watchShares(paired.pair).distinctUntilChanged().collect { rows ->
                synchronized(this@PeerSyncService) {
                    if (profile === paired) {
                        progress.observe(rows)
                        if (state.value.status == "Synced" && chatStatuses.value.any { it.value != "Synced" }) {
                            mutableState.value = PeerSyncState(true, true, "Some chats pending")
                        }
                    }
                }
            }
        }
    }

    fun destination(invitation: String): String? = runCatching { Invitation.parse(invitation.trim()).host }.getOrNull()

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
                    val enrolled = open(generation) { raw ->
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
            val applied = mutableMapOf<String, String>()
            var backoff = 2000L
            while (isActive) {
                try {
                    val complete = open(generation) { raw -> exchange(raw, active, applied, generation) }
                    publish(generation, PeerSyncState(true, true, if (complete) "Synced" else "Some chats pending"))
                    backoff = 2000L
                    progress.waitForChanges()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    publish(generation, PeerSyncState(true, true, "Waiting for desktop"))
                    delay(backoff + kotlin.random.Random.nextLong(500L))
                    backoff = minOf(backoff * 2, 30000L)
                }
            }
        }
    }

    private suspend fun <T> open(generation: Long, work: suspend (Socket) -> T): T {
        val raw = Socket()
        return raw.use {
            synchronized(this) {
                check(generation == version)
                socket = raw
            }
            val timeout = scope.launch(Dispatchers.IO) {
                delay(if (profile == null) 125000L else 120000L)
                raw.close()
            }
            try {
                work(raw)
            } finally {
                timeout.cancel()
                synchronized(this) { if (socket === raw) socket = null }
            }
        }
    }

    private suspend fun exchange(raw: Socket, peer: PhoneProfile, applied: MutableMap<String, String>, generation: Long): Boolean {
        val pair = peer.pair
        return PeerTransport.connect(raw, peer.host, bytes(peer.desktop[2]), peer.keys).use { tls ->
            val roots = store.shared(pair).values
            val pending = progress.pending(roots)
            val rejected = mutableSetOf<String>()
            val protocol = PeerProtocol(peer, tls.inputStream, tls.outputStream, File(incoming, pair),
                progress = { root, status ->
                    synchronized(this) {
                        check(generation == version)
                        if (status == "Sync blocked") rejected.add(root)
                        else if (root in rejected) return@PeerProtocol
                        progress.report(root, status, pending[root])
                    }
                },
                cached = { store.exportRoot(pair, it) },
                canReceiveFull = { store.canReceiveFull(pair, it) },
            )
            protocol.authenticateSession()
            synchronized(this) {
                check(generation == version)
                progress.network(null)
            }
            val allowed: suspend (String) -> Boolean = { root ->
                currentCoroutineContext().ensureActive()
                store.shared(pair).containsValue(root)
            }
            val sent = protocol.sendRoots(pending.keys, { store.exportRoot(pair, it) }, allowed) { root ->
                val stamp = pending[root]
                when {
                    stamp == null || chats.getLiveRun(stamp.conversationId) != null -> "Some chats pending"
                    else -> "Sync blocked"
                }
            }
            val received = protocol.receiveChats({ chat ->
                currentCoroutineContext().ensureActive()
                if (store.apply(pair, if (chat.full) chat else chat.copy(full = true))) changes.tryEmit(Unit)
            }, applied, allowed)
            sent && received && chatStatuses.value.values.all { it == "Synced" }
        }
    }

    @Synchronized
    private fun publish(generation: Long, value: PeerSyncState) {
        if (generation == version) {
            if (value.status == "Waiting for desktop") progress.network(value.status)
            mutableState.value = value
        }
    }

    @Synchronized
    fun stop() {
        ++version
        progress.network("Paused")
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
        setting.edit().putBoolean("enabled", false).apply()
        mutableState.value = PeerSyncState(false, profile != null, if (profile != null) "Paused" else "Off")
    }

    @Synchronized
    fun forget() {
        if (forgetting) return
        forgetting = true
        val previous = job
        stop()
        val old = profile
        mutableState.value = PeerSyncState(paired = true, status = "Paused")
        scope.launch(Dispatchers.IO) {
            try {
                previous?.join()
                grants.withLock {
                    if (old != null) {
                        store.forget(old.pair)
                        pruneIncoming(File(incoming, old.pair))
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

    suspend fun share(conversationId: String) = updateShare(conversationId, true)
    suspend fun unshare(conversationId: String) = updateShare(conversationId, false)

    private suspend fun updateShare(id: String, enable: Boolean) = withContext(Dispatchers.IO) {
        val paired = checkNotNull(profile)
        grants.withLock {
            synchronized(this@PeerSyncService) { check(!forgetting && profile === paired) }
            if (enable) store.share(paired.pair, id, full = true) else store.unshare(paired.pair, id)
            changes.tryEmit(Unit)
        }
        synchronized(this@PeerSyncService) {
            if (profile === paired && state.value.enabled) mutableState.value = PeerSyncState(true, true, "Some chats pending")
        }
    }
}
