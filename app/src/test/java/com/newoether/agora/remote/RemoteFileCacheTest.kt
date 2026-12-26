package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.newoether.agora.model.ToolImageAttachment
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemoteFileCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val ref = RemoteFileReference("message", "revision", 0, "clip.mp4", "video/mp4")

    @Test fun nativeTextUsesAnInertExtensionEvenWhenTheNameLooksExecutable() {
        assertEquals("txt", ref.copy(name = "build.gradle.kts", mime = "text/plain").downloadExtension())
        assertEquals("txt", ref.copy(name = "page.html", mime = "text/plain").downloadExtension())
        assertEquals("bin", ref.copy(name = "unknown.apk", mime = "application/octet-stream").downloadExtension())
        assertThrows(IllegalArgumentException::class.java) { ref.copy(name = "page.html").downloadExtension() }
        assertThrows(IllegalArgumentException::class.java) { ref.copy(name = "unknown.apk").downloadExtension() }
    }

    @Test fun repeatedReadersShareOneTransferAcrossDisposalAndLaterDiskHits() = runBlocking {
        val dir = temp.newFolder()
        val cache = RemoteFileCache(this)
        var reads = 0
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        suspend fun load() = cache.load(dir, "phone", ref, { _, _ -> }) { update ->
            reads++
            update(2, 4)
            started.complete(Unit)
            finish.await()
            File.createTempFile("tmp", ".mp4", dir).apply { writeText("data") }
        }
        val first = async { load() }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { load() }
        first.cancelAndJoin()
        finish.complete(Unit)
        val result = second.await()
        assertEquals(1, reads)
        assertEquals("data", result.readText())
        val reopened = RemoteFileCache(this)
        assertEquals(result, reopened.load(dir, "phone", ref.copy(inlineLink = "changed"), { _, _ -> }) { error("duplicate") })
        assertNull(cache.peek(dir, "other", ref))
        assertNull(cache.peek(dir, "phone", ref.copy(revision = "next")))
        assertNull(cache.peek(dir, "phone", ref.copy(index = 1)))
        assertTrue(result.delete())
        load()
        assertEquals(2, reads)
    }

    @Test fun failuresNeverBecomeHitsAndEvictionIsBounded() = runBlocking {
        val dir = temp.newFolder()
        val cache = RemoteFileCache(this, budget = 5)
        supervisorScope {
            val failed = RemoteFileCache(this)
            assertTrue(runCatching { failed.load(dir, "scope", ref, { _, _ -> }) { error("incomplete") } }.isFailure)
        }
        assertNull(cache.peek(dir, "scope", ref))
        for (i in 0..2) cache.load(dir, "scope", ref.copy(index = i), { _, _ -> }) {
            File.createTempFile("tmp", ".mp4", dir).apply { writeText("data") }
        }
        assertEquals(1, dir.listFiles()!!.size)
        assertNotNull(cache.peek(dir, "scope", ref.copy(index = 2)))
    }

    @Test fun remoteImagesReopenWithoutRefetch() = runBlocking {
        val dir = temp.newFolder()
        val image = RemoteImageCache(dir).loadShared(this, "scope") {
            val file = File(dir, "file.png").apply { writeText("fixture") }
            ToolImageAttachment(file.path, "image/png", file.length(), 80, 60)
        }
        assertEquals(image, RemoteImageCache(dir).loadShared(this, "scope") { error("duplicate") })
    }
}
