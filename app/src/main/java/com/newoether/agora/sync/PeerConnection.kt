package com.newoether.agora.sync

import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One exchange owns the socket and the pair's partial files until all its cleanup returns. */
internal class PeerConnection {
    private val exchange = Mutex()
    private var socket: Socket? = null

    suspend fun <T> open(timeoutMillis: Long, work: suspend (Socket) -> T): T = exchange.withLock {
        Socket().use { raw ->
            val context = currentCoroutineContext()
            synchronized(this) {
                // stop cancels the owning job before closing the socket under this monitor.
                context.ensureActive()
                socket = raw
            }
            try {
                coroutineScope {
                    val timeout = launch(Dispatchers.IO) {
                        delay(timeoutMillis)
                        raw.close()
                    }
                    try {
                        work(raw)
                    } finally {
                        timeout.cancel()
                    }
                }
            } finally {
                synchronized(this) { socket = null }
            }
        }
    }

    @Synchronized
    fun close() {
        runCatching { socket?.close() }
    }

    // A cancelled intermediate restart may already have dropped its job reference.
    suspend fun awaitClosed() = exchange.withLock { }
}
