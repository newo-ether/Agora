package com.newoether.agora.data.sync

import com.newoether.agora.data.NativeBackupFormat
import com.newoether.agora.data.NativeConversationIndex
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream

/**
 * Builds the archive a pull actually imports: only the conversations the remote device knows
 * better than this one, plus the portable settings when this device has nothing newer to push.
 *
 * The filter rewrites bytes; it never parses message graphs, so a conversation that is skipped
 * costs one index comparison. Media is copied only for kept conversations, which is why an older
 * remote conversation cannot pull its attachments back in.
 *
 * A version-5+ archive is required because only that layout is per-conversation. Version 1-4
 * archives are rejected instead of being imported whole: a whole archive would overwrite newer
 * local conversation metadata.
 */
internal object ChatSyncArchiveFilter {
    private val json = Json { ignoreUnknownKeys = true }

    data class Result(
        val keptConversations: Int,
        val skippedConversations: Int,
        val settingsIncluded: Boolean,
    )

    /** Returns null when [source] is not a supported per-conversation archive. */
    fun filter(
        source: File,
        destination: File,
        keep: (id: String, dataChangedAt: Long) -> Boolean,
        includeSettings: Boolean,
    ): Result? {
        val index = readIndex(source) ?: return null
        val kept = index.conversations.filter { keep(it.id, it.dataChangedAt) }
        val keptNames = kept.mapTo(mutableSetOf()) { it.entry }
        val keptMedia = kept.flatMapTo(mutableSetOf()) { it.mediaEntries }
        val keptIndex = NativeConversationIndex(conversations = kept)
        val indexBytes = json.encodeToString(keptIndex).toByteArray()

        destination.delete()
        try {
            ZipArchiveInputStream(source.inputStream().buffered()).use { input ->
                ZipArchiveOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { output ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val name = entry.name
                        val include = when {
                            name == NativeBackupFormat.MANIFEST_ENTRY -> true
                            name == NativeBackupFormat.CONVERSATION_INDEX_ENTRY -> true
                            name == NativeBackupFormat.TASKS_ENTRY -> true
                            name in keptNames -> true
                            name in keptMedia -> true
                            name == NativeBackupFormat.SETTINGS_ENTRY ||
                                name == NativeBackupFormat.SYSTEM_PROMPTS_ENTRY ||
                                name == NativeBackupFormat.CUSTOM_FONT_ENTRY -> includeSettings
                            else -> false
                        }
                        if (!include) continue
                        output.putArchiveEntry(ZipArchiveEntry(name))
                        if (name == NativeBackupFormat.CONVERSATION_INDEX_ENTRY) {
                            output.write(indexBytes)
                        } else {
                            input.copyTo(output)
                        }
                        output.closeArchiveEntry()
                    }
                }
            }
            return Result(
                keptConversations = kept.size,
                skippedConversations = index.conversations.size - kept.size,
                settingsIncluded = includeSettings,
            )
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    /** Reads only the manifest version and the conversation index; null when unusable. */
    private fun readIndex(source: File): NativeConversationIndex? {
        var version = 0
        var indexBytes: ByteArray? = null
        try {
            ZipArchiveInputStream(source.inputStream().buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.isDirectory) continue
                    when (entry.name) {
                        NativeBackupFormat.MANIFEST_ENTRY ->
                            version = manifestVersion(input.readBytes())
                        NativeBackupFormat.CONVERSATION_INDEX_ENTRY ->
                            indexBytes = input.readBytes()
                    }
                    if (version >= 5 && indexBytes != null) break
                }
            }
        } catch (_: IOException) {
            return null
        }
        if (version < 5) return null
        val raw = indexBytes ?: return null
        val index = runCatching { json.decodeFromString<NativeConversationIndex>(raw.decodeToString()) }
            .getOrNull() ?: return null
        if (index.conversations.map { it.id }.distinct().size != index.conversations.size) return null
        return index
    }

    private fun manifestVersion(bytes: ByteArray): Int =
        runCatching {
            json.parseToJsonElement(bytes.decodeToString())
                .let { it as? kotlinx.serialization.json.JsonObject }
                ?.get("agora_export_version")
                ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                ?.content?.toIntOrNull() ?: 0
        }.getOrDefault(0)
}
