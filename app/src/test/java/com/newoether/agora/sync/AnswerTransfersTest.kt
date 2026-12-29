package com.newoether.agora.sync

import android.content.Context
import com.newoether.agora.data.local.AnswerBinding
import com.newoether.agora.data.local.SyncHistoryDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnswerTransfersTest {
    @get:Rule val temp = TemporaryFolder()
    private val pair = "1".repeat(64)
    private val old = AnswerBinding("2".repeat(64), "3".repeat(64), "row", "peer_run")
    private val current = AtomicReference(old)
    private val store = mockk<RoomSyncStore>()
    private val dao = mockk<SyncHistoryDao>()

    private fun transfers(): AnswerTransfers {
        val context = mockk<Context>()
        every { context.filesDir } returns temp.root
        every { context.cacheDir } returns temp.root
        every { context.noBackupFilesDir } returns temp.root
        coEvery { dao.answerByLocal(pair, old.localId) } answers { current.get() }
        coEvery { store.isShared(pair, any()) } answers { current.get().root == secondArg<String>() }
        coEvery { dao.answerByWire(pair, any(), old.wireId) } answers { current.get() }
        return AnswerTransfers(context, dao, store) { pair }
    }

    @Test fun sharingARequestPreservesTheOtherWaiterButRegrantGetsItsOwnResult() = runBlocking {
        val files = transfers()
        fun request() = async { files.pull(old.localId, "picture", AnswerTransfers.PICTURE, 0) }
        suspend fun pending(owner: AnswerBinding, count: Int): AnswerTransfers.Pending = withTimeout(10_000) {
            var found: AnswerTransfers.Pending? = null
            while (found == null) {
                found = files.page().singleOrNull { it.owner == owner && it.waiters == count }
                if (found == null) delay(5)
            }
            found
        }
        val first = request()
        val second = request()
        try {
            val original = pending(old, 2)
            first.cancelAndJoin()
            assertSame(original, pending(old, 1))
            assertTrue(files.allowed(pair, original))
            val replacement = old.copy(root = "4".repeat(64))
            current.set(replacement)
            val next = request()
            try {
                val fresh = pending(replacement, 1)
                assertNotSame(original, fresh)
                assertFalse(files.allowed(pair, original))
                assertTrue(files.allowed(pair, fresh))
                original.done.complete(null)
                assertNull(second.await())
                assertFalse(next.isCompleted)
                val result = temp.newFile()
                fresh.done.complete(result)
                assertEquals(result, next.await())
                assertTrue(files.page().isEmpty())
            } finally {
                next.cancelAndJoin()
            }
        } finally {
            first.cancelAndJoin()
            second.cancelAndJoin()
        }
    }

    @Test fun revokedOrCorruptLocalReuseDoesNotPublishOrLeakATemporaryCopy() = runBlocking {
        val files = transfers()
        val media = temp.newFolder("images")
        val source = File(media, "local.img").apply { writeText("verified") }
        val digest = hash(source.readBytes()).hex()
        every { store.recentMedia(old.root, digest) } returns source.canonicalPath
        val item = AnswerTransfers.Pending(old, AnswerTransfers.PICTURE, "slot")
        val failure = runCatching {
            files.reuse(item, digest, source.length()) { false }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("verified", source.readText())
        source.writeText("replaced")
        assertNull(files.reuse(item, digest, source.length()) { true })
        assertTrue(File(temp.root, "markdown-media").listFiles().orEmpty().isEmpty())
        assertFalse(File(temp.root, "answer-bindings").exists())
    }
}
