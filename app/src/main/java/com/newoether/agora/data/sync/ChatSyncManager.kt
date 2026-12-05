package com.newoether.agora.data.sync

import android.content.Context
import android.net.Uri
import com.newoether.agora.data.DataExporter
import com.newoether.agora.data.DataImporter
import com.newoether.agora.data.PortableSettingsArchive
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.util.DebugLog
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Reasons the Data Control page shows instead of a raw exception message. */
enum class ChatSyncIssue { NONE, FOLDER_UNAVAILABLE, PASSPHRASE_REQUIRED, PASSPHRASE_INVALID, UNSEALED_ARCHIVE, FAILED }

data class ChatSyncState(
    val enabled: Boolean = false,
    val folderSet: Boolean = false,
    val folderUri: String = "",
    val passphraseSet: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncAt: Long = 0L,
    val issue: ChatSyncIssue = ChatSyncIssue.NONE,
)

/**
 * Keeps every device that picked the same folder on the same conversations.
 *
 * Each device uploads one full `.agora` archive of its own state. A pull downloads another
 * device's archive, keeps only the conversations whose `dataChangedAt` is newer than the local
 * row, and imports that filtered copy through the ordinary native importer with MERGE. Appended
 * messages therefore converge, a stale archive cannot overwrite newer local metadata, and media
 * rides the existing archive path instead of a second transfer format.
 *
 * Deletions converge through tombstones. Settings are last-archive-wins: this device imports the
 * remote settings only while its portable settings still equal the snapshot it last uploaded, so
 * a local change is never replaced by a device that has not seen it.
 *
 * The passphrase, when set, seals the uploaded archive and its tombstones with AES-GCM; the
 * plaintext baseline stays in app storage for incremental export and never leaves the device.
 * Once set, a plaintext archive or tombstone from a peer is refused instead of imported.
 */
class ChatSyncManager internal constructor(
    private val context: Context,
    private val settingsManager: SettingsManager,
    private val preferences: ChatSyncPreferenceStore,
    private val conversations: ConversationRepository,
    private val chatDao: ChatDao,
    private val exporter: DataExporter,
    private val importer: DataImporter,
    private val scope: CoroutineScope,
) {
    private data class Live(val syncing: Boolean = false, val error: ChatSyncIssue = ChatSyncIssue.NONE)

    private val tombstones = ChatSyncTombstones(context)
    private val live = MutableStateFlow(Live())
    private val json = Json

    val state: StateFlow<ChatSyncState> = combine(
        combine(
            preferences.enabled,
            preferences.folder,
            preferences.passphraseSet,
            preferences.lastSyncAt,
            preferences.lastError,
        ) { enabled, folder, passphrase, lastSyncAt, error ->
            ChatSyncState(
                enabled = enabled,
                folderSet = folder.isNotBlank(),
                folderUri = folder,
                passphraseSet = passphrase,
                lastSyncAt = lastSyncAt,
                issue = parseIssue(error),
            )
        },
        live,
    ) { persisted, current ->
        persisted.copy(
            syncing = current.syncing,
            issue = if (current.error == ChatSyncIssue.NONE) persisted.issue else current.error,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ChatSyncState())

    fun setEnabled(enabled: Boolean) {
        scope.launch {
            preferences.saveEnabled(enabled)
            if (enabled && preferences.folder.first().isNotBlank()) runSync()
        }
    }

    /** Picking a folder is also the moment the user expects the first pull to start. */
    fun setFolder(folder: String) {
        scope.launch {
            preferences.saveFolder(folder)
            runSync()
        }
    }

    /**
     * Empty or null removes the passphrase; the next push writes plaintext archives again.
     * Setting one re-uploads this device's archive immediately so the folder does not keep the
     * previous plaintext copy.
     */
    fun setPassphrase(passphrase: String?) {
        scope.launch {
            preferences.savePassphrase(passphrase)
            runSync()
        }
    }

    fun requestSync() {
        scope.launch { runSync() }
    }

    /** Runs only when the last sync is old enough; the app-open and worker entry point. */
    suspend fun syncIfDue(minIntervalMs: Long = MIN_INTERVAL_MS): Boolean {
        val last = preferences.lastSyncAt.first()
        if (System.currentTimeMillis() - last < minIntervalMs) return false
        return runSync()
    }

    suspend fun isEnabled(): Boolean = preferences.enabled.first()

    /** Hook called by [ConversationRepository] for every conversation row the user deleted. */
    suspend fun recordDeletions(ids: List<String>) {
        if (ids.isEmpty() || !preferences.enabled.first()) return
        tombstones.record(ids, preferences.deviceId())
    }

    suspend fun runSync(): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val folder = preferences.folder.first()
            if (!preferences.enabled.first() || folder.isBlank()) return@withLock false
            live.value = Live(syncing = true)
            try {
                syncOnce(folder)
                preferences.saveLastSyncAt(System.currentTimeMillis())
                preferences.saveLastError("")
                live.value = Live()
                true
            } catch (cancelled: CancellationException) {
                live.value = Live()
                throw cancelled
            } catch (issue: SyncIssueException) {
                preferences.saveLastError(issue.issue.name)
                live.value = Live(error = issue.issue)
                false
            } catch (error: Exception) {
                DebugLog.e("ChatSync", "Sync failed", error)
                preferences.saveLastError(ChatSyncIssue.FAILED.name)
                live.value = Live(error = ChatSyncIssue.FAILED)
                false
            }
        }
    }

    private suspend fun syncOnce(folder: String) {
        val target = ChatSyncTarget(context, Uri.parse(folder))
        if (!target.prepare()) throw SyncIssueException(ChatSyncIssue.FOLDER_UNAVAILABLE)
        val cache = File(context.cacheDir, CACHE_DIRECTORY).apply { mkdirs() }
        cache.listFiles()?.forEach { it.delete() }

        val deviceId = preferences.deviceId()
        val includeSettings = preferences.lastSettings()?.let { it == settingsSnapshot() } ?: true
        val applied = preferences.appliedFileMap().toMutableMap()
        // Deletions land before the import so a conversation another device removed cannot be
        // pulled back in by an archive written before the deletion.
        mergeRemoteTombstones(target, deviceId, applied)
        // A broken remote archive must not stop this device from publishing its own state.
        var pullFailure: Exception? = null
        val pulled = try {
            pull(target, deviceId, applied, includeSettings, cache)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            pullFailure = error
            false
        }
        push(target, deviceId, forcePush = pulled, cache)
        pullFailure?.let { throw it }
    }

    // ── Pull ──────────────────────────────────────────────────

    private suspend fun pull(
        target: ChatSyncTarget,
        deviceId: String,
        applied: MutableMap<String, String>,
        includeSettings: Boolean,
        cache: File,
    ): Boolean {
        val entries = target.entries(DEVICE_FOLDER) ?: throw SyncIssueException(ChatSyncIssue.FOLDER_UNAVAILABLE)
        var importedConversation = false
        var failure: Exception? = null
        for (entry in entries) {
            if (!entry.name.endsWith(ARCHIVE_SUFFIX) || entry.name == ownArchiveName(deviceId)) continue
            if (entry.identity.isNotBlank() && applied[entry.name] == entry.identity) continue
            // A failure and a "retry later" outcome both leave the identity unrecorded, so the
            // next sync reads the archive again instead of treating a partial upload as done.
            val outcome = (try {
                importRemote(target, entry, includeSettings, cache)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = failure ?: error
                null
            }) ?: continue
            if (outcome) importedConversation = true
            applied[entry.name] = entry.identity
            preferences.saveAppliedFiles(applied)
        }
        failure?.let { throw it }
        return importedConversation
    }

    /** True when conversations were imported, false when there was nothing newer, null to retry. */
    private suspend fun importRemote(
        target: ChatSyncTarget,
        entry: RemoteSyncEntry,
        includeSettings: Boolean,
        cache: File,
    ): Boolean? {
        val downloaded = File(cache, "remote.agora")
        val input = target.openInput(entry) ?: throw IOException("Unreadable remote archive")
        input.use { source -> downloaded.outputStream().use { source.copyTo(it) } }

        val passphrase = preferences.passphrase()
        val plain = when (
            chatSyncPayloadKey(
                passphraseSet = passphrase != null,
                sealed = ChatSyncArchiveCrypto.isEncrypted(downloaded.prefix(PREFIX_BYTES)),
            )
        ) {
            ChatSyncPayloadKey.PLAIN -> downloaded
            ChatSyncPayloadKey.REJECT_UNSEALED -> {
                // A peer without the passphrase must not downgrade the folder to plaintext.
                throw SyncIssueException(ChatSyncIssue.UNSEALED_ARCHIVE)
            }
            ChatSyncPayloadKey.PASSPHRASE_REQUIRED -> {
                throw SyncIssueException(ChatSyncIssue.PASSPHRASE_REQUIRED)
            }
            ChatSyncPayloadKey.SEALED -> {
                val decrypted = File(cache, "remote-plain.agora")
                if (
                    passphrase == null ||
                    !ChatSyncArchiveCrypto.decrypt(downloaded, decrypted, passphrase)
                ) {
                    throw SyncIssueException(ChatSyncIssue.PASSPHRASE_INVALID)
                }
                decrypted
            }
        }

        // An active Run is the one writer this feature must not race: skip this pull and retry
        // after the Run settles. The local conversation's watermark also protects it.
        if (chatDao.getActiveRunCount() > 0) return null

        val watermarks = chatDao.getConversationSyncRows().associate { it.id to it.dataChangedAt }
        val blocked = tombstones.loadLocal().keys
        val filtered = File(cache, "import.agora")
        val result = ChatSyncArchiveFilter.filter(
            source = plain,
            destination = filtered,
            keep = { id, dataChangedAt ->
                id !in blocked && dataChangedAt > (watermarks[id] ?: Long.MIN_VALUE)
            },
            includeSettings = includeSettings,
        ) ?: run {
            // Only version 5+ archives are per-conversation; an older app on another device keeps
            // its conversations local until it updates.
            DebugLog.w("ChatSync", "Skipping unsupported archive ${entry.name}")
            return false
        }
        if (result.keptConversations == 0 && !result.settingsIncluded) return false

        val decisions = mapOf(
            DataExporter.ExportCategory.CONVERSATIONS to DataImporter.ImportStrategy.MERGE,
            DataExporter.ExportCategory.SETTINGS to
                if (includeSettings) DataImporter.ImportStrategy.MERGE else DataImporter.ImportStrategy.SKIP,
            DataExporter.ExportCategory.SYSTEM_PROMPTS to
                if (includeSettings) DataImporter.ImportStrategy.MERGE else DataImporter.ImportStrategy.SKIP,
            DataExporter.ExportCategory.MEMORIES to DataImporter.ImportStrategy.SKIP,
            DataExporter.ExportCategory.API_KEYS to DataImporter.ImportStrategy.SKIP,
        )
        val imported = importer.import(Uri.fromFile(filtered), decisions)
        if (imported.errors.isNotEmpty()) throw IOException(imported.errors.joinToString("; "))
        return result.keptConversations > 0
    }

    /**
     * Deletions only travel between devices this install has actually synced with, so a file
     * dropped into the shared folder by something else cannot erase conversations.
     */
    private suspend fun mergeRemoteTombstones(
        target: ChatSyncTarget,
        deviceId: String,
        applied: Map<String, String>,
    ) {
        val knownDevices = applied.keys
            .filter { it.endsWith(ARCHIVE_SUFFIX) }
            .mapTo(mutableSetOf()) { it.removeSuffix(ARCHIVE_SUFFIX) }
        if (knownDevices.isEmpty()) return
        val entries = target.entries(DELETED_FOLDER) ?: return
        val passphrase = preferences.passphrase()
        for (entry in entries) {
            val raw = target.openInput(entry)?.use { it.readBytes() } ?: continue
            val plain = when (
                chatSyncPayloadKey(
                    passphraseSet = passphrase != null,
                    sealed = ChatSyncArchiveCrypto.isEncrypted(raw),
                )
            ) {
                ChatSyncPayloadKey.PLAIN -> raw
                ChatSyncPayloadKey.SEALED -> {
                    ChatSyncArchiveCrypto.decryptBytes(raw, passphrase ?: continue) ?: continue
                }
                // A deletion written outside the folder's confidentiality policy is ignored
                // rather than fatal: conversations still converge, only that peer's tombstones
                // wait until it seals them too.
                ChatSyncPayloadKey.PASSPHRASE_REQUIRED,
                ChatSyncPayloadKey.REJECT_UNSEALED -> continue
            }
            val tombstone = tombstones.parse(plain) ?: continue
            if (tombstone.device.isBlank() || tombstone.device == deviceId) continue
            if (tombstone.device !in knownDevices) continue
            if (!tombstones.adopt(tombstone)) continue
            if (chatDao.getConversation(tombstone.id) == null) continue
            runCatching { conversations.deleteConversation(tombstone.id) }
                .onFailure { DebugLog.e("ChatSync", "Remote deletion failed for ${tombstone.id}", it) }
        }
    }

    // ── Push ──────────────────────────────────────────────────

    private suspend fun push(
        target: ChatSyncTarget,
        deviceId: String,
        forcePush: Boolean,
        cache: File,
    ) {
        val ownName = ownArchiveName(deviceId)
        val remoteDevices = target.entries(DEVICE_FOLDER)
            ?: throw SyncIssueException(ChatSyncIssue.FOLDER_UNAVAILABLE)
        val remoteTombstones = target.entries(DELETED_FOLDER)?.mapTo(mutableSetOf()) { it.name }.orEmpty()
        val pendingTombstones = tombstones.loadLocal().keys
            .filter { ChatSyncTombstones.fileName(it) !in remoteTombstones }
        val latestChange = chatDao.getLatestConversationChangeAt() ?: 0L
        val snapshot = settingsSnapshot()
        val dirty = forcePush ||
            remoteDevices.none { it.name == ownName } ||
            latestChange > preferences.pushWatermark() ||
            snapshot != preferences.lastSettings() ||
            pendingTombstones.isNotEmpty()
        if (dirty && !uploadArchive(target, ownName, cache)) {
            throw IOException("Could not write the sync archive")
        }
        for (id in pendingTombstones) {
            if (!uploadTombstone(target, id)) throw IOException("Could not write a deletion marker")
        }
        preferences.savePushWatermark(latestChange)
        preferences.saveLastSettings(snapshot)
    }

    private suspend fun uploadArchive(target: ChatSyncTarget, ownName: String, cache: File): Boolean {
        val exported = File(cache, "export.agora")
        val baseline = File(context.filesDir, BASELINE_PATH)
        baseline.parentFile?.mkdirs()
        try {
            exporter.export(
                uri = Uri.fromFile(exported),
                categories = ARCHIVE_CATEGORIES,
                includeApiKeys = false,
                baselineFile = baseline.takeIf(File::isFile),
            )
            val payload = preferences.passphrase()?.let { passphrase ->
                val sealed = File(cache, "export.enc")
                ChatSyncArchiveCrypto.encrypt(exported, sealed, passphrase)
                sealed
            } ?: exported
            val written = target.write(DEVICE_FOLDER, ownName) { output ->
                payload.inputStream().use { it.copyTo(output) }
            }
            if (written) {
                baseline.delete()
                if (!exported.renameTo(baseline)) {
                    exported.copyTo(baseline, overwrite = true)
                }
            }
            return written
        } finally {
            exported.delete()
        }
    }

    private suspend fun uploadTombstone(target: ChatSyncTarget, id: String): Boolean {
        val record: ChatSyncTombstone = tombstones.read(id) ?: return true
        val payload = tombstones.serialized(record)
        val writtenPayload = preferences.passphrase()
            ?.let { ChatSyncArchiveCrypto.encryptBytes(payload, it) }
            ?: payload
        return target.write(DELETED_FOLDER, ChatSyncTombstones.fileName(id)) { output ->
            output.write(writtenPayload)
        }
    }

    // ── Helpers ───────────────────────────────────────────────

    private suspend fun settingsSnapshot(): String {
        val fontFile = settingsManager.customFontPath.first()
            .takeIf(String::isNotBlank)
            ?.let(::File)
            ?.takeIf(File::isFile)
        return json.encodeToString(
            PortableSettingsArchive.toJsonObject(
                sm = settingsManager,
                customFontIncluded = fontFile != null,
            ),
        )
    }

    private fun parseIssue(name: String): ChatSyncIssue =
        if (name.isBlank()) ChatSyncIssue.NONE
        else runCatching { ChatSyncIssue.valueOf(name) }.getOrDefault(ChatSyncIssue.NONE)

    private fun ownArchiveName(deviceId: String) = "$deviceId$ARCHIVE_SUFFIX"

    private fun File.prefix(count: Int): ByteArray =
        inputStream().use { input ->
            val bytes = ByteArray(count)
            var read = 0
            while (read < count) {
                val current = input.read(bytes, read, count - read)
                if (current < 0) break
                read += current
            }
            bytes.copyOf(read)
        }

    private class SyncIssueException(val issue: ChatSyncIssue) : Exception(issue.name)

    private companion object {
        const val DEVICE_FOLDER = "devices"
        const val DELETED_FOLDER = "deleted"
        const val ARCHIVE_SUFFIX = ".agora"
        const val CACHE_DIRECTORY = "chat-sync"
        const val BASELINE_PATH = "chat-sync/baseline.agora"
        const val PREFIX_BYTES = 16
        const val MIN_INTERVAL_MS = 10 * 60 * 1000L

        /** Cross-instance so the worker and the settings page never sync at the same time. */
        val syncMutex = Mutex()

        val ARCHIVE_CATEGORIES = setOf(
            DataExporter.ExportCategory.CONVERSATIONS,
            DataExporter.ExportCategory.SETTINGS,
            DataExporter.ExportCategory.SYSTEM_PROMPTS,
        )
    }
}
