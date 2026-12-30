package com.newoether.agora.data

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile

/** A reused baseline entry no longer matches the checksum recorded when it was written. */
internal class BaselineDamagedException(entry: String) :
    IOException("Incremental baseline entry is damaged: $entry")

internal class NativeBackupV5Baseline private constructor(
    private val zip: ZipFile,
    val index: NativeConversationIndex,
    private val rawChecksums: Map<String, Long>,
) : Closeable {
    private val byId = index.conversations.associateBy { it.id }

    /** Metadata-only check during the Room snapshot. Untrusted legacy bytes are checked at open. */
    fun canReuse(id: String, dataChangedAt: Long, settingsDigest: String? = null): Boolean {
        val item = byId[id]?.takeIf { it.dataChangedAt == dataChangedAt } ?: return false
        if (item.missingMedia || item.settingsDigest != settingsDigest) return false
        return item.entry in rawChecksums && item.mediaEntries.all(rawChecksums::containsKey)
    }

    /**
     * Copies [name]'s stored bytes unchanged and records their CRC in [checksums]. When the
     * baseline recorded a checksum for the entry, a mismatch throws [BaselineDamagedException]
     * after the copy; the caller then rebuilds the whole backup without a baseline.
     */
    fun copyRaw(name: String, output: ZipArchiveOutputStream, checksums: MutableMap<String, Long>) {
        val expected = rawChecksums[name] ?: throw BaselineDamagedException(name)
        val entry = zip.getEntry(name) ?: throw BaselineDamagedException(name)
        val crc = CRC32()
        zip.getRawInputStream(entry).use { raw ->
            CheckedInputStream(BufferedInputStream(raw, COPY_BUFFER_BYTES), crc).use { checked ->
                output.addRawArchiveEntry(ZipArchiveEntry(entry), checked)
            }
        }
        if (expected != crc.value) throw BaselineDamagedException(name)
        checksums[name] = crc.value
    }

    fun indexEntry(id: String): NativeConversationIndexEntry? = byId[id]

    override fun close() = zip.close()

    companion object {
        private const val MAX_METADATA_BYTES = 16L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES = 256 * 1024
        // Manifests carry fields such as app_version and exported_at that are not read here.
        private val baselineJson = Json { ignoreUnknownKeys = true }

        fun openOrNull(file: File?, checkActive: () -> Unit = {}): NativeBackupV5Baseline? {
            if (file?.isFile != true) return null
            return try {
                val zip = ZipFile.builder().setFile(file).get()
                try {
                    val manifest = zip.readJson<BaselineManifest>(NativeBackupFormat.MANIFEST_ENTRY)
                    require(manifest.version in NativeBackupFormat.CONVERSATION_VERSION..NativeBackupFormat.CURRENT_VERSION)
                    require(
                        manifest.incrementalBaseline ==
                            NativeBackupFormat.INCREMENTAL_BASELINE_REVISION,
                    )
                    require("conversations" in manifest.categories)
                    val index = zip.readJson<NativeConversationIndex>(
                        NativeBackupFormat.CONVERSATION_INDEX_ENTRY,
                    )
                    require(index.conversations.map { it.id }.toSet().size == index.conversations.size)
                    index.conversations.forEach { item ->
                        require(item.entry == NativeBackupFormat.conversationEntry(item.id))
                        require(zip.getEntry(item.entry) != null)
                        item.mediaEntries.forEach { require(zip.getEntry(it) != null) }
                    }
                    // Unreadable checksums only cost speed: every entry is then inflate-checked.
                    val rawChecksums = zip.getEntry(NativeBackupFormat.RAW_CHECKSUMS_ENTRY)
                        ?.let {
                            runCatching {
                                zip.readJson<NativeBackupRawChecksums>(
                                    NativeBackupFormat.RAW_CHECKSUMS_ENTRY,
                                ).entries
                            }.getOrNull()
                        }
                        .orEmpty().toMutableMap()
                    // Before opening a Room snapshot, validate only entries missing raw CRCs.
                    // Shared media is checked once. A bad legacy entry invalidates just its users.
                    val rejected = hashSetOf<String>()
                    val buffer by lazy { ByteArray(COPY_BUFFER_BYTES) }
                    fun trusted(name: String): Boolean {
                        if (name in rawChecksums) return true
                        if (name in rejected) return false
                        val crc = try {
                            zip.checkLegacyEntry(name, buffer, checkActive)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            rejected += name
                            return false
                        }
                        rawChecksums[name] = crc
                        return true
                    }
                    for (item in index.conversations) {
                        if (!item.missingMedia && trusted(item.entry)) item.mediaEntries.all(::trusted)
                    }
                    NativeBackupV5Baseline(zip, index, rawChecksums)
                } catch (error: Throwable) {
                    zip.close()
                    throw error
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

        /** Pin the compressed checksum as well so a change before raw copying still fails closed. */
        private fun ZipFile.checkLegacyEntry(name: String, buffer: ByteArray, checkActive: () -> Unit): Long {
            val entry = requireNotNull(getEntry(name))
            fun checksum(input: InputStream, length: Long): Long = input.use {
                val crc = CRC32()
                var total = 0L
                while (true) {
                    checkActive()
                    val count = it.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= length)
                    crc.update(buffer, 0, count)
                }
                require(total == length)
                crc.value
            }
            val raw = if (entry.method == ZipEntry.STORED) entry.crc
                else checksum(getRawInputStream(entry), entry.compressedSize)
            require(checksum(getInputStream(entry), entry.size) == entry.crc)
            return raw
        }

        private inline fun <reified T> ZipFile.readJson(name: String): T {
            val entry = getEntry(name) ?: throw IOException("Missing baseline entry: $name")
            require(entry.size in 0..MAX_METADATA_BYTES)
            val text = getInputStream(entry).bufferedReader().use { it.readText() }
            require(text.encodeToByteArray().size <= MAX_METADATA_BYTES)
            return baselineJson.decodeFromString(text)
        }
    }
}

@Serializable
private data class BaselineManifest(
    @SerialName("agora_export_version") val version: Int,
    val categories: List<String>,
    @SerialName("incremental_baseline") val incrementalBaseline: Int = 0,
)
