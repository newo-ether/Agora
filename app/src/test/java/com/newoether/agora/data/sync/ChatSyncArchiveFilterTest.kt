package com.newoether.agora.data.sync

import com.newoether.agora.data.NativeConversationIndex
import com.newoether.agora.data.NativeConversationIndexEntry
import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSyncArchiveFilterTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val newest = 2_000L

    @Test
    fun filterKeepsOnlyNewerConversationsAndTheirMedia() {
        val source = File.createTempFile("sync-source", ".agora")
        val destination = File.createTempFile("sync-import", ".agora")
        try {
            writeArchive(source, includeSettings = true)

            val result = ChatSyncArchiveFilter.filter(
                source = source,
                destination = destination,
                keep = { id, _ -> id == "newer" },
                includeSettings = false,
            )

            assertTrue(result != null)
            assertEquals(1, result!!.keptConversations)
            assertEquals(1, result.skippedConversations)
            assertFalse(result.settingsIncluded)
            val entries = names(destination)
            assertTrue("conv/items/6e65776572.json" in entries)
            assertTrue("media/images/newer.jpg" in entries)
            assertFalse("conv/items/6f6c646572.json" in entries)
            assertFalse("media/images/older.jpg" in entries)
            assertFalse("settings.json" in entries)
            assertFalse("system_prompts.json" in entries)
            assertTrue("conv/tasks.json" in entries)
            assertTrue("manifest.json" in entries)
            assertEquals(listOf("newer"), indexConversationIds(destination))
        } finally {
            source.delete()
            destination.delete()
        }
    }

    @Test
    fun filterIncludesSettingsWhenTheLocalSideHasNothingNewer() {
        val source = File.createTempFile("sync-source", ".agora")
        val destination = File.createTempFile("sync-import", ".agora")
        try {
            writeArchive(source, includeSettings = true)
            val result = ChatSyncArchiveFilter.filter(
                source = source,
                destination = destination,
                keep = { _, _ -> false },
                includeSettings = true,
            )
            assertTrue(result != null)
            assertEquals(0, result!!.keptConversations)
            assertTrue(result.settingsIncluded)
            val entries = names(destination)
            assertTrue("settings.json" in entries)
            assertTrue("system_prompts.json" in entries)
        } finally {
            source.delete()
            destination.delete()
        }
    }

    @Test
    fun legacyArchiveIsRejectedInsteadOfImportedWhole() {
        val source = File.createTempFile("sync-source", ".agora")
        val destination = File.createTempFile("sync-import", ".agora")
        try {
            writeArchive(source, includeSettings = true, version = 4)
            assertNull(
                ChatSyncArchiveFilter.filter(
                    source = source,
                    destination = destination,
                    keep = { _, _ -> true },
                    includeSettings = true,
                ),
            )
        } finally {
            source.delete()
            destination.delete()
        }
    }

    @Test
    fun everyRemoteConversationIsSkippedWhenLocalIsNewer() {
        val source = File.createTempFile("sync-source", ".agora")
        val destination = File.createTempFile("sync-import", ".agora")
        try {
            writeArchive(source, includeSettings = false)
            val result = ChatSyncArchiveFilter.filter(
                source = source,
                destination = destination,
                keep = { _, dataChangedAt -> dataChangedAt > newest },
                includeSettings = false,
            )
            assertEquals(0, result!!.keptConversations)
            assertEquals(emptyList<String>(), indexConversationIds(destination))
        } finally {
            source.delete()
            destination.delete()
        }
    }

    private fun writeArchive(source: File, includeSettings: Boolean, version: Int = 6) {
        val index = NativeConversationIndex(
            conversations = listOf(
                NativeConversationIndexEntry(
                    id = "newer",
                    dataChangedAt = newest,
                    entry = "conv/items/6e65776572.json",
                    mediaEntries = listOf("media/images/newer.jpg"),
                ),
                NativeConversationIndexEntry(
                    id = "older",
                    dataChangedAt = newest - 1,
                    entry = "conv/items/6f6c646572.json",
                    mediaEntries = listOf("media/images/older.jpg"),
                ),
            ),
        )
        ZipArchiveOutputStream(source.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putArchiveEntry(ZipArchiveEntry(name))
                zip.write(bytes)
                zip.closeArchiveEntry()
            }
            put(
                "manifest.json",
                """
                {"agora_export_version":$version,"app_version":"test","exported_at":"",
                 "categories":["conversations","settings"]}
                """.trimIndent().toByteArray(),
            )
            put("conv/index.json", json.encodeToString(index).toByteArray())
            put("conv/items/6e65776572.json", """{"conversations":[],"runs":[],"messages":[],"loops":[]}""".toByteArray())
            put("conv/items/6f6c646572.json", """{"conversations":[],"runs":[],"messages":[],"loops":[]}""".toByteArray())
            put("conv/tasks.json", """{"tasks":[]}""".toByteArray())
            put("media/images/newer.jpg", byteArrayOf(1, 2, 3))
            put("media/images/older.jpg", byteArrayOf(4, 5, 6))
            if (includeSettings) {
                put("settings.json", """{"selectedModel":"x"}""".toByteArray())
                put("system_prompts.json", "[]".toByteArray())
            }
        }
    }

    private fun names(archive: File): Set<String> {
        val result = mutableSetOf<String>()
        ZipArchiveInputStream(archive.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (!entry.isDirectory) result += entry.name
            }
        }
        return result
    }

    private fun indexConversationIds(archive: File): List<String> {
        var raw: String? = null
        ZipArchiveInputStream(archive.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.name == "conv/index.json") raw = input.readBytes().decodeToString()
            }
        }
        return json.decodeFromString<NativeConversationIndex>(raw!!).conversations.map { it.id }
    }
}
