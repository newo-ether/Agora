package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Signed in-memory frames with ephemeral keys. No listener, enrolled device or shared files. */
class PeerTransferTest {
    @get:Rule val temp = TemporaryFolder()

    private companion object {
        const val CHUNK = 262144
        val owner = nonce()
        val left = PhoneKeys.create()
        val right = PhoneKeys.create()
        val phone = PhoneProfile(left, "", owner, right.descriptor, emptyList(), emptyList())
        val peer = PhoneProfile(right, "", owner, left.descriptor, emptyList(), emptyList())
    }

    private val edit = nonce()
    private val root = nonce()
    private val run = nonce().hex()
    private val chat = SyncChat(root.hex(), "Synthetic", listOf(SyncRun(run, null, 2, 1, 4)),
        listOf(SyncMessage(nonce().hex(), null, run, 0, 0, 4, 1, "hello", null)), true)
    private val output = ByteArrayOutputStream()
    private fun media(input: InputStream) = PeerMedia(phone, input, output, temp.root, { _, _ -> }, { chat })

    @Test fun revokedBeforeManifestEmitsNeitherHashesNorChunks() = runTest {
        val data = ByteArray(CHUNK + 3) { it.toByte() }
        val file = temp.newFile().apply { writeBytes(data) }
        val blob = SyncBlob(hash(data).hex(), file.length(), file.path)
        val failure = runCatching {
            media(byteArrayOf().inputStream()).serveFile(blob, edit) { false }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(0, output.size())
    }

    @Test fun revokedLastChunkDoesNotAlterVerifiedPrefixAndRetryResumesAtItsBoundary() = runTest {
        val first = ByteArray(CHUNK) { it.toByte() }
        val last = "final".encodeToByteArray()
        val data = first + last
        val digest = hash(data)
        val blob = SyncBlob(digest.hex(), data.size.toLong(), "")
        val offer = chat.copy(blobs = listOf(blob))
        val file = File(temp.root, blob.hash + ".part")
        file.writeBytes(first + "torn".encodeToByteArray())
        val signed = peer.record(4, edit, nonce(), digest, blob.size, listOf(hash(first), hash(last)))
        val manifest = hash(pack(signed))
        val frames = ByteArrayOutputStream().apply {
            packet(listOf(7, signed))
            packet(listOf(13, manifest, 1, last))
        }.toByteArray()
        val input = frames.inputStream()
        val failure = runCatching {
            media(input).fetchFiles(offer, edit) { input.available() > 0 }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertArrayEquals(first, file.readBytes())
        output.reset()
        val result = media(frames.inputStream()).fetchFiles(offer, edit) { true }
        assertEquals(file.absolutePath, result.blobs.single().path)
        assertArrayEquals(data, file.readBytes())
        val requests = output.toByteArray().inputStream()
        expect(requests.packet(), listOf(11, edit, digest))
        expect(requests.packet(), listOf(12, manifest, 1))
        assertEquals(0, requests.available())
        output.reset()
        media(byteArrayOf().inputStream()).fetchFiles(offer, edit) { true }
        assertEquals(0, output.size())
    }

    @Test fun cancelledTreeStopsAtFrameBoundaryEvenWithANonSuspendingAuthorization() = runTest {
        lateinit var sending: Job
        val sink = object : ByteArrayOutputStream() {
            override fun flush() {
                sending.cancel()
            }
        }
        sending = launch {
            PeerMedia(phone, byteArrayOf().inputStream(), sink, temp.root, { _, _ -> }, { null })
                .sendTree(edit, ByteArray(2 * CHUNK + 1)) { true }
        }
        sending.join()
        assertTrue(sending.isCancelled)
        val sent = sink.toByteArray().inputStream()
        expect(sent.packet(), listOf(10, edit, 0, ByteArray(CHUNK)))
        assertEquals(0, sent.available())
    }

    @Test fun revocationAfterCommitCannotPublishReceiptOrBlockAFreshReplay() = runTest {
        val manifest = RunJournal.capture(chat).manifest()
        var authorized = true
        var commits = 0
        val media = media(byteArrayOf().inputStream())
        val failure = runCatching {
            media.receiveChanges(root, edit, manifest, {
                commits++
                authorized = false
            }) { authorized }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(RunCheckpoint(temp.root, chat.root, sent = false).load().isEmpty())
        assertTrue(media.receiveChanges(root, edit, manifest, { commits++ }) { true })
        assertTrue(media.receiveChanges(root, edit, manifest, { error("Confirmed replay reapplied") }) { true })
        assertEquals(2, commits)
        assertEquals(0, output.size())
    }

    @Test fun cachedReceiptCannotAcknowledgeARetiredRoot() = runTest {
        val input = ByteArrayOutputStream().apply {
            packet(listOf(5, 1, root, listOf(nonce())))
            packet(listOf(5, 3, root, listOf(edit)))
            packet(listOf(5, 0, null, listOf(phone.rosterId)))
        }.toByteArray().inputStream()
        var current = root
        val protocol = PeerProtocol(phone, input, output, temp.root, canReceiveFull = { it == current.hex() })
        val failure = runCatching {
            protocol.receiveChats({ error("Cached edit reapplied") }, mutableMapOf(chat.root to edit.hex())) {
                current = nonce()
                true
            }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(0, output.size())
    }
}
