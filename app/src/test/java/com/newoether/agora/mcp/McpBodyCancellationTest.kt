package com.newoether.agora.mcp

import com.newoether.agora.data.McpTransportType
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class McpBodyCancellationTest {
    @Test
    fun cancellationClosesTheSocketWhileWaitingForJson() = runBlocking {
        withContext(Dispatchers.IO) {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5000
                createMcpClientTransport(
                    McpTransportType.STREAMABLE_HTTP, "http://127.0.0.1:${server.localPort}/",
                    emptyMap(), "2025-11-25",
                ).use { transport ->
                    val job = async { transport.send(buildJsonObject {}, true, 20000) }
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        assertEquals('{'.code, reader.read())
                        assertEquals('}'.code, reader.read())
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{".toByteArray())
                            flush()
                        }
                        // The response is deliberately incomplete. The peer never ends it.
                        withTimeout(5000) { job.cancelAndJoin() }
                        assertEquals(-1, reader.read())
                    }
                }
            }
        }
    }
}
