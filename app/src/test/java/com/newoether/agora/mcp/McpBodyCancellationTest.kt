package com.newoether.agora.mcp

import com.newoether.agora.data.McpTransportType
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpBodyCancellationTest {
    @Test
    fun closeCancelsRemainingCallsWhileACallbackRemovesAnother() = runBlocking {
        withContext(Dispatchers.IO) {
            ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5000
                createMcpClientTransport(
                    McpTransportType.STREAMABLE_HTTP, "http://127.0.0.1:${server.localPort}/",
                    emptyMap(), "2025-11-25",
                ).use { transport ->
                    fun start() = async { runCatching { transport.send(buildJsonObject {}, true, 20000) } }
                    val first = start()
                    server.accept().use { one ->
                        val firstReader = one.holdResponse()
                        val second = start()
                        server.accept().use { two ->
                            val secondReader = two.holdResponse()
                            first.cancel()
                            transport.close()
                            transport.close()
                            withTimeout(5000) {
                                first.join()
                                assertTrue(second.await().exceptionOrNull() is IOException)
                            }
                            assertEquals(-1, firstReader.read())
                            assertEquals(-1, secondReader.read())
                        }
                    }
                }
            }
        }
    }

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
                        val reader = socket.holdResponse()
                        // The response is deliberately incomplete. The peer never ends it.
                        withTimeout(5000) { job.cancelAndJoin() }
                        assertEquals(-1, reader.read())
                    }
                }
            }
        }
    }

    private fun Socket.holdResponse() = getInputStream().bufferedReader().also { input ->
        soTimeout = 5000
        while (!input.readLine().isNullOrEmpty()) Unit
        assertEquals('{'.code, input.read())
        assertEquals('}'.code, input.read())
        getOutputStream().apply {
            write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{".toByteArray())
            flush()
        }
    }
}
