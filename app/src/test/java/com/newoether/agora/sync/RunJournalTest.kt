package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import org.junit.Assert.*
import org.junit.Test

class RunJournalTest {
    private fun id(index: Int) = index.toString(16).padStart(64, '0')
    private val root = id(0).binary()
    private fun graph(n: Int): SyncChat {
        val runs = (1..n).map { i ->
            SyncRun(id(i), if (i == 1) null else id(i - 1), 2, i.toLong(), i + 1L)
        }
        val rows = (1..n).map { i ->
            SyncMessage(id(i + 10000), if (i == 1) null else id(i + 9999), id(i), 0, 0, 4, i.toLong(),
                "  trace /private/example  🙂  ", null, """{"thoughts":"  /tmp/example  "}""")
        }
        return SyncChat(id(0), "Journal", runs, rows, true)
    }

    @Test
    fun deltaUsesDurableFactsAndStagesOutOfOrderReplay() {
        val source = graph(260)
        val sent = RunJournal.capture(source)
        val manifest = sent.manifest()
        assertArrayEquals(manifest, RunJournal.capture(source.copy(
            messages = source.messages.reversed(), runs = source.runs.reversed(),
        )).manifest())
        val receiver = RunJournal.open(manifest, root, graph(130))
        assertEquals(130, receiver.missing().size)
        for (need in receiver.missing().reversed()) {
            assertThrows(IllegalArgumentException::class.java) { receiver.materialize() }
            val bytes = sent.record(need.hash)
            receiver.receive(need, bytes)
            receiver.receive(need, bytes)
        }
        val restored = receiver.materialize()
        assertArrayEquals(source.payload(), restored.payload())
        assertTrue(RunJournal.open(manifest, root, restored).missing().isEmpty())
        assertEquals(1, RunJournal.open(RunJournal.capture(graph(261)).manifest(), root, restored).missing().size)
    }

    @Test
    fun interruptedPageReusesOnlyVerifiedRecordsFromThisRoot() {
        val sent = RunJournal.capture(graph(4))
        val dir = java.nio.file.Files.createTempDirectory("journal").toFile()
        val file = java.io.File(dir, ChangeInbox.NAME)
        try {
            fun open() = RunJournal.open(sent.manifest(), root, null)
            val before = open()
            ChangeInbox(dir, root, before).use { inbox ->
                before.missing().take(2).forEach { inbox.append(sent.record(it.hash)) }
                inbox.checkpoint()
            }
            file.appendBytes(byteArrayOf(0, 0, 0, 5, 9))
            val after = open()
            ChangeInbox(dir, root, after).use { assertEquals(2, after.missing().size) }
            java.io.RandomAccessFile(file, "rw").use { it.seek(36); it.write(0) }
            val corrupted = open()
            ChangeInbox(dir, root, corrupted).use { inbox ->
                assertEquals(4, corrupted.missing().size)
                inbox.append(sent.record(open().missing().first().hash))
            }
            val foreign = open()
            ChangeInbox(dir, id(3).binary(), foreign).use {
                assertEquals(4, foreign.missing().size)
                it.complete()
            }
            assertFalse(file.exists())
        } finally {
            file.delete()
            dir.delete()
        }
    }

    @Test
    fun rejectsCorruptOrForeignChangesAndPreservesUnavailableFileIdentities() {
        val chat = graph(2).copy(blobs = listOf(SyncBlob(id(6000), -1, "")))
        val journal = RunJournal.capture(chat)
        val manifest = journal.manifest()
        assertThrows(IllegalArgumentException::class.java) { RunJournal.open(manifest, id(1).binary(), chat) }
        val receiver = RunJournal.open(manifest, root, null)
        val need = receiver.missing().first()
        val damaged = journal.record(need.hash).clone()
        damaged[0] = (damaged[0].toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { receiver.receive(need, damaged) }
        assertEquals(2, receiver.missing().size)
        val cached = RunJournal.open(manifest, root, graph(2))
        assertTrue(cached.available.isEmpty())
        assertEquals(chat.blobs, cached.materialize().blobs)
    }

    @Test
    fun largeBackfillAndOneRunAppendAfterRestart() {
        val dir = java.nio.file.Files.createTempDirectory("sync-ack").toFile()
        try {
            fun checkpoint(sent: Boolean) = RunCheckpoint(dir, id(0), sent)
            val trace = "x".repeat(1024 * 1024)
            val base = graph(128)
            val source = base.copy(messages = base.messages.map { it.copy(text = trace) })
            val sent = RunJournal.capture(source, checkpoint(true))
            val receiver = RunJournal.open(sent.manifest(), root, null)
            assertTrue(receiver.missing().sumOf { it.length } > 128L * 1024 * 1024)
            assertTrue(receiver.pages().all { page -> page.sumOf { it.length } <= 4L * 1024 * 1024 })
            for (need in receiver.missing().reversed()) receiver.receive(need, sent.record(need.hash))
            val restored = receiver.materialize()
            assertEquals(source, restored)
            assertTrue(checkpoint(true).load().isEmpty())
            receiver.confirm(checkpoint(false), id(21).binary())
            assertTrue(checkpoint(true).load().isEmpty())
            sent.confirm(checkpoint(true), id(22).binary())
            val appended = graph(129).let { it.copy(messages = source.messages + it.messages.last()) }
            val delta = RunJournal.capture(appended, checkpoint(true))
            assertEquals(1, delta.encodedCount)
            val next = RunJournal.open(delta.manifest(), root, restored, checkpoint(false))
            val only = next.missing().single()
            assertTrue(only.length < 1024)
            next.receive(only, delta.record(only.hash))
            assertEquals(appended, next.materialize())
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun ackNeverMasksSameTimestampTraceEditOrMissingLocalRun() {
        val dir = java.nio.file.Files.createTempDirectory("sync-ack").toFile()
        try {
            val checkpoint = RunCheckpoint(dir, id(0), true)
            val base = graph(3)
            val sent = RunJournal.capture(base)
            sent.confirm(checkpoint, id(9).binary())
            assertEquals(0, RunJournal.capture(base, checkpoint).encodedCount)
            assertTrue(RunJournal.open(sent.manifest(), root, base, checkpoint, id(9).binary()).confirmedLocal)
            assertFalse(RunJournal.open(sent.manifest(), root, base, checkpoint, id(8).binary()).confirmedLocal)
            assertFalse(RunJournal.open(sent.manifest(), root, graph(2), checkpoint, id(9).binary()).confirmedLocal)
            val edit = base.copy(messages = base.messages.mapIndexed { i, m ->
                if (i == 0) m.copy(detail = "new") else m
            })
            val changed = RunJournal.capture(edit, checkpoint)
            assertEquals(1, changed.encodedCount)
            assertEquals(1, RunJournal.open(changed.manifest(), root, base, checkpoint).missing().size)
            assertEquals(3, RunJournal.open(sent.manifest(), root, null, checkpoint).missing().size)
            dir.listFiles()!!.single().writeBytes(ByteArray(100))
            assertEquals(3, RunJournal.capture(base, checkpoint).encodedCount)
            val old = fields(unpack(sent.manifest(), true)).toMutableList().apply { set(0, 4) }
            assertThrows(IllegalArgumentException::class.java) { RunJournal.open(pack(old, true), root, null) }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
