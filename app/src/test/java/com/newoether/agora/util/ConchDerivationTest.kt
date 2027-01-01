package com.newoether.agora.util

import android.app.Application
import android.util.Base64
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 27, 28, 35], application = Application::class)
class ConchDerivationTest {
    @Test fun independentHandshakesRoundTripRawKeysWithNoProviderRegistration() {
        val request = ShellCrypto.generateEphemeralKeyPair()
        val server = ShellCrypto.generateEphemeralKeyPair()
        val clientKey = ShellCrypto.encodePublicKey(request.public)
        val serverKey = ShellCrypto.encodePublicKey(server.public)
        assertNotEquals(clientKey, serverKey)
        assertEquals(43, clientKey.length)
        assertEquals(serverKey, ShellCrypto.encodePublicKey(ShellCrypto.decodePublicKey(serverKey)))
        assertArrayEquals(
            ShellCrypto.deriveAesKey(request.privateKey, ShellCrypto.decodePublicKey(serverKey)),
            ShellCrypto.deriveAesKey(server.privateKey, ShellCrypto.decodePublicKey(clientKey)),
        )
        assertThrows(IllegalArgumentException::class.java) { ShellCrypto.decodePublicKey("AA") }
        val invalid = ShellCrypto.decodePublicKey(Base64.encodeToString(ByteArray(32), Base64.URL_SAFE))
        assertThrows(IllegalStateException::class.java) { ShellCrypto.deriveAesKey(server.privateKey, invalid) }
    }

    @Test fun v2X25519HkdfMatchesGoAndIndependentHmacVector() {
        fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val private = X25519PrivateKeyParameters(bytes(
            "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a",
        ), 0)
        val public = ShellCrypto.decodePublicKey(Base64.encodeToString(bytes(
            "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f",
        ), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        val actual = ShellCrypto.deriveAesKey(private, public).joinToString("") { "%02x".format(it) }
        assertEquals("d551f7913184eaeb096dd8fe635ebf6017d7ca3159f721aa2fa43f54e4edc4d8", actual)
    }
}
