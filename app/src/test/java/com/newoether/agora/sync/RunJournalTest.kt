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
            val bytes = sent.records.getValue(need.hash)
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
                before.missing().take(2).forEach { inbox.append(sent.records.getValue(it.hash)) }
                inbox.checkpoint()
            }
            file.appendBytes(byteArrayOf(0, 0, 0, 5, 9))
            val after = open()
            ChangeInbox(dir, root, after).use { assertEquals(2, after.missing().size) }
            java.io.RandomAccessFile(file, "rw").use { it.seek(36); it.write(0) }
            val corrupted = open()
            ChangeInbox(dir, root, corrupted).use { inbox ->
                assertEquals(4, corrupted.missing().size)
                inbox.append(sent.records.values.first())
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
        val damaged = journal.records.getValue(need.hash).clone()
        damaged[0] = (damaged[0].toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { receiver.receive(need, damaged) }
        assertEquals(2, receiver.missing().size)
        val cached = RunJournal.open(manifest, root, graph(2))
        assertTrue(cached.available.isEmpty())
        assertEquals(chat.blobs, cached.materialize().blobs)
    }
}
