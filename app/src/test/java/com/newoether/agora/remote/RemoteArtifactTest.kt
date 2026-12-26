package com.newoether.agora.remote

import com.newoether.agora.model.RemoteFileReference
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteArtifactTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun unknownLengthStreamsUseActualBytesAndDiscardFailedDownloads() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var bytes = ByteArray(709706) { it.toByte() }
        var mime = "text/html"
        var total: Int? = null
        server.createContext("/") { exchange ->
            exchange.responseHeaders.set("Content-Type", mime + (total?.let { "; size=$it" } ?: ""))
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = applicationFixtureClient("http://127.0.0.1:${server.address.port}/", "a".repeat(64))
            val dir = temp.newFolder()
            suspend fun fetch(name: String = "signal-scope.html", expected: String = "text/html") =
                client.artifact("00000000-0000-0000-0000-000000000001",
                    RemoteFileReference("item", "b".repeat(64), 0, name, expected), dir)
            for ((name, type) in listOf("signal-scope.html" to "text/html", "orbit.mp4" to "video/mp4",
                "notes.mp3" to "audio/mpeg")) {
                mime = type
                val downloaded = fetch(name, type)
                assertArrayEquals(bytes, downloaded.readBytes())
                assertTrue(downloaded.delete())
            }
            assertTrue(runCatching { fetch() }.isFailure)
            total = bytes.size
            val updates = mutableListOf<Pair<Long, Long>>()
            val track = client.artifact("00000000-0000-0000-0000-000000000001",
                RemoteFileReference("item", "b".repeat(64), 0, "notes.mp3", mime), dir) { read, size ->
                updates += read to size
            }
            assertEquals(bytes.size.toLong() to bytes.size.toLong(), updates.last())
            assertTrue(updates.any { it.first in 1L until it.second })
            assertTrue(track.delete())
            total = bytes.size + 1
            assertTrue(runCatching { fetch("notes.mp3", mime) }.isFailure)
            total = null
            mime = "text/html"
            for (length in listOf(0, (2 shl 20) + 1)) {
                bytes = ByteArray(length)
                assertTrue(runCatching { fetch() }.isFailure)
                assertTrue(dir.listFiles()!!.isEmpty())
            }
        } finally {
            server.stop(0)
        }
    }
}
