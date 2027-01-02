package com.newoether.agora.util

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

internal object TailcatNative {
    init { System.loadLibrary("agoratc") }

    external fun dial(address: String, port: Int, nonce: ByteArray): Int
    external fun path(address: String, port: Int): Int
}

internal object Tailcat {
    private val syntax = Regex("tc[A-Za-z0-9_-]{88,238}")
    private val random = SecureRandom()
    fun valid(value: String) = syntax.matches(value)
    fun label(value: String) = if (value.startsWith("tc")) "Tailcat" else value
    fun endpoint(value: String, port: Int): String {
        if (!value.startsWith("tc")) return value
        require(valid(value))
        return "http://127.0.0.1:$port"
    }

    fun configure(builder: OkHttpClient.Builder, value: String, port: Int) {
        if (!value.startsWith("tc")) return
        require(valid(value))
        builder.proxy(Proxy.NO_PROXY).socketFactory(Factory(value, port))
            .connectionPool(ConnectionPool(3, 40, TimeUnit.SECONDS))
            .followRedirects(false).followSslRedirects(false)
    }

    fun connect(socket: Socket, value: String, port: Int, open: (InetSocketAddress) -> Unit) {
        val nonce = ByteArray(32).also(random::nextBytes)
        val local = try { TailcatNative.dial(value, port, nonce) }
        catch (_: LinkageError) { throw IOException("Tailcat unavailable") }
        if (local !in 1..65535) throw IOException("Invalid Tailcat endpoint")
        open(InetSocketAddress("127.0.0.1", local))
        val previous = socket.soTimeout
        socket.soTimeout = 22_000
        socket.getOutputStream().write(nonce)
        if (socket.getInputStream().read() != 1) throw IOException("Tailcat connection failed")
        socket.soTimeout = previous
    }

    private class Factory(private val value: String, private val port: Int) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket(Proxy.NO_PROXY) {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                if (endpoint !is InetSocketAddress || endpoint.port != this@Factory.port || !endpoint.address.isLoopbackAddress)
                    throw IOException("Unexpected destination")
                Tailcat.connect(this, value, this@Factory.port) { super.connect(it, 3000) }
            }
        }
        private fun unsupported(): Nothing = throw IOException("Unsupported socket")
        override fun createSocket(h: String, p: Int): Socket = unsupported()
        override fun createSocket(h: String, p: Int, l: InetAddress, lp: Int): Socket = unsupported()
        override fun createSocket(h: InetAddress, p: Int): Socket = unsupported()
        override fun createSocket(h: InetAddress, p: Int, l: InetAddress, lp: Int): Socket = unsupported()
    }
}
