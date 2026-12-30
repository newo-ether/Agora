package com.newoether.agora.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SandboxHomeArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun streamsLargeBinaryLongNamesAndHiddenFilesWithoutOverwritingOrReadingRootfs() = runBlocking {
        val files = temp.newFolder()
        val home = files.resolve("sandbox-home").apply { mkdir() }
        val project = home.resolve("project").apply { mkdir() }
        val longName = "数据" + "a".repeat(103)
        val bytes = ByteArray(1_048_579) { it.toByte() }
        project.resolve(longName).writeBytes(bytes)
        project.resolve("empty").mkdir()
        home.resolve(".profile").writeText("before")
        files.resolve("ubuntu-rootfs").mkdir()
        val backup = temp.newFile()
        ZipArchiveOutputStream(backup.outputStream()).use { zip ->
            assertEquals(2, SandboxHomeArchive.write(files, zip))
        }
        home.resolve(".profile").writeText("live")
        NativeBackupArchive.open(backup, metadataLimitBytes = 0).use { archive ->
            val size = archive.size(NativeBackupFormat.HOME_ENTRY)
            assertTrue(size > bytes.size)
            assertEquals(0L, archive.preflightImportResources(false, false, 7, files, availableBytes = { 0L }))
            assertThrows(IOException::class.java) {
                archive.preflightImportResources(false, false, 7, files, availableBytes = { size - 1 }, homeSelected = true)
            }
            val path = SandboxHomeArchive.restore(archive, files)
            val restored = home.resolve(path.substringAfterLast('/'))
            assertTrue(path.startsWith("/home/agora/Restored-"))
            assertEquals("live", home.resolve(".profile").readText())
            assertEquals("before", restored.resolve(".profile").readText())
            assertArrayEquals(bytes, restored.resolve("project/$longName").readBytes())
            assertTrue(restored.resolve("project/empty").isDirectory)
            assertFalse(restored.resolve("ubuntu-rootfs").exists())
            assertNotEquals(path, SandboxHomeArchive.restore(archive, files))
        }
    }

    @Test
    fun missingHomeIsAnEmptySnapshotAndDoesNotCreateTheSource() = runBlocking {
        val files = temp.newFolder()
        val backup = temp.newFile()
        ZipArchiveOutputStream(backup.outputStream()).use { zip ->
            assertEquals(0, SandboxHomeArchive.write(files, zip))
        }
        assertFalse(files.resolve("sandbox-home").exists())
        NativeBackupArchive.open(backup).use { archive ->
            assertTrue(SandboxHomeArchive.restore(archive, files).startsWith("/home/agora/Restored-"))
        }
    }

    @Test
    fun rejectsLinksTraversalAndDuplicateEntriesWithoutPublishingEvenTheFirstFile() = runBlocking {
        for ((name, flag) in listOf("../outside" to '0', "link" to '2', "hard" to '1', "good" to '0', "fifo" to '6')) {
            val files = temp.newFolder()
            val archive = temp.newFile()
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(NativeBackupFormat.HOME_ENTRY))
                val tar = TarArchiveOutputStream(zip)
                tar.putArchiveEntry(TarArchiveEntry("good"))
                tar.closeArchiveEntry()
                tar.putArchiveEntry(TarArchiveEntry(name, flag.code.toByte()))
                tar.closeArchiveEntry()
                tar.finish()
                zip.closeEntry()
            }
            NativeBackupArchive.open(archive).use {
                val failure = runCatching { SandboxHomeArchive.restore(it, files) }.exceptionOrNull()
                assertTrue("$name: $failure", failure is IOException)
                assertTrue(files.listFiles()!!.isEmpty())
            }
        }
    }

    @Test
    fun crcFailureLeavesNoPublishedTree() = runBlocking {
        val files = temp.newFolder()
        val archive = temp.newFile()
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(NativeBackupFormat.HOME_ENTRY))
            zip.write(ByteArray(1024))
            zip.closeEntry()
        }
        val raw = archive.readBytes()
        val pos = (0..raw.size - 4).first { raw[it] == 80.toByte() && raw[it+1] == 75.toByte() &&
            raw[it+2] == 1.toByte() && raw[it+3] == 2.toByte() }
        raw[pos + 16] = (raw[pos + 16].toInt() xor 1).toByte()
        archive.writeBytes(raw)
        NativeBackupArchive.open(archive).use {
            val failure = runCatching { SandboxHomeArchive.restore(it, files) }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertTrue(files.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun homeIsOptionalAndEmptyExportsDoNotRetireUsefulHistory() {
        val fresh = SettingsBackupPreferenceStore.defaults
        assertTrue("sandbox_home" in fresh.categories.split(','))
        assertFalse("api_keys" in fresh.categories.split(','))
        assertTrue(shouldInspectBackupHistory(fresh, true))
        val old = fresh.copy(lastBackup = 42)
        assertTrue(shouldInspectBackupHistory(old, false))
        assertFalse(shouldInspectBackupHistory(old, true))
        assertFalse(canPruneBackup(old, false, 1))
        assertFalse(canPruneBackup(old, true, 0))
        assertFalse(canPruneBackup(old.copy(review = "reviewed"), true, 1))
        assertTrue(canPruneBackup(old, true, 1))
    }
}
