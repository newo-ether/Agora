package com.newoether.agora.sync

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class PeerPacketTest {
    @Test
    fun rejectsNonCanonicalAndMalformedFrames() {
        for (invalid in listOf("811801", "9fff", "810000", "81a0", "81c000", "815affffffff", "811bffffffffffffffff")) {
            assertThrows(IllegalArgumentException::class.java) {
                unpack(invalid.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            }
        }
        assertThrows(IllegalArgumentException::class.java) { unpack(ByteArray(20) { 0x81.toByte() }) }
        assertThrows(IllegalArgumentException::class.java) { unpack(ByteArray(1_048_577)) }
    }

    @Test
    fun validateInvitationDestinationAndExpiry() {
        fun token(host: String, ttl: Int): String {
            val data = pack(listOf(1, nonce(), listOf(nonce(), nonce(), nonce()), nonce(),
                System.currentTimeMillis() / 1000 + ttl, listOf(listOf(host, 39453))))
            return "agora-pair-v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        }
        val invite = token("192.168.1.2", 60)
        assertEquals("192.168.1.2", Invitation.parse(invite).host)
        for (bad in listOf(
            invite + "=", invite.replace("pair", "recovery"), token("localhost", 60), token("127.0.0.1", 60),
            token("0.0.0.0", 60), token("10.0.0.1", -121), token("10.0.0.1", 300), token("169.254.1.1", 60),
        )) assertThrows(IllegalArgumentException::class.java) { Invitation.parse(bad) }
    }

    @Test
    fun signedContentRejectsDifferentKeyAndTampering() {
        val key = org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(nonce(), 0)
        val body = domain("proof", nonce(), 0)
        val signer = org.bouncycastle.crypto.signers.Ed25519Signer()
        signer.init(true, key)
        signer.update(body, 0, body.size)
        val signature = signer.generateSignature()
        val public = key.generatePublicKey().encoded
        verify(public, body, signature)
        assertThrows(IllegalArgumentException::class.java) { verify(public, body + 0, signature) }
        assertThrows(IllegalArgumentException::class.java) { verify(ByteArray(32), body, signature) }
    }
}
