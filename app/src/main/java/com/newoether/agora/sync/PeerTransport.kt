package com.newoether.agora.sync

import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

private class PinnedDesktop(private val pin: ByteArray) : X509TrustManager {
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("Unexpected client")
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val leaf = chain.singleOrNull() ?: throw CertificateException("Expected a pinned leaf")
        val key = leaf.publicKey as? ECPublicKey ?: throw CertificateException("Expected EC key")
        if (key.params.curve.field.fieldSize != 256 || leaf.sigAlgOID != "1.2.840.10045.4.3.2" ||
            !MessageDigest.isEqual(hash(key.encoded), pin) || leaf.basicConstraints != -1 ||
            leaf.keyUsage?.firstOrNull() != true || leaf.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.1") != true
        ) throw CertificateException("Untrusted desktop")
        leaf.checkValidity()
        leaf.verify(key)
    }
}

internal object PeerTransport {
    // Each dial has its own TLS context. No shared ticket cache, fallback or global trust change.
    @Suppress("NewApi")
    fun connect(raw: Socket, host: String, pin: ByteArray, keys: PhoneKeys?, answers: Boolean = false): SSLSocket {
        val pairing = keys == null
        val alpn = if (pairing) "agora-pair/1" else "agora-peer/1"
        val managers = keys?.let {
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(it.store, CharArray(0))
            }.keyManagers
        }
        val context = SSLContext.getInstance("TLSv1.3").apply {
            init(managers, arrayOf(PinnedDesktop(pin)), null)
        }
        val tunnel = host.startsWith("tc")
        if (tunnel) com.newoether.agora.util.Tailcat.connect(raw, host, 39453) { raw.connect(it, 3000) }
        else raw.connect(InetSocketAddress(host, 39453), 5000)
        raw.tcpNoDelay = true
        raw.soTimeout = 12000
        val socket = context.socketFactory.createSocket(raw, if (tunnel) "peer.invalid" else host, 39453, true) as SSLSocket
        val offered = if (!pairing && answers) arrayOf("agora-peer/1+media", alpn) else arrayOf(alpn)
        socket.sslParameters = socket.sslParameters.apply {
            protocols = arrayOf("TLSv1.3")
            applicationProtocols = offered
        }
        socket.startHandshake()
        require(socket.session.protocol == "TLSv1.3" && socket.applicationProtocol in offered) {
            "Protocol mismatch on ${context.provider.name}: ${socket.session.protocol} with ${socket.applicationProtocol}"
        }
        if (pairing) socket.soTimeout = 120000
        return socket
    }

    fun enroll(raw: Socket, invite: Invitation, display: (String) -> Unit): PhoneProfile {
        val enrollment = Enrollment(invite, PhoneKeys.create())
        return connect(raw, invite.host, bytes(invite.desktop[2]), null).use { tls ->
            require(invite.valid())
            tls.outputStream.packet(enrollment.join)
            display(enrollment.comparison)
            val input = tls.inputStream
            enrollment.accept(input.packet(), input.packet())
        }
    }
}
