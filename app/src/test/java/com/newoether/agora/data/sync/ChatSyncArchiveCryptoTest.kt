package com.newoether.agora.data.sync

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSyncArchiveCryptoTest {
    @Test
    fun passphraseRoundTripsTheArchiveBytes() {
        val plain = File.createTempFile("crypto-plain", ".agora")
        val sealed = File.createTempFile("crypto-sealed", ".agora")
        val opened = File.createTempFile("crypto-opened", ".agora")
        try {
            val payload = ByteArray(300_000) { (it % 251).toByte() }
            plain.writeBytes(payload)

            ChatSyncArchiveCrypto.encrypt(plain, sealed, "correct horse")
            assertTrue(ChatSyncArchiveCrypto.isEncrypted(sealed.prefix(16)))
            assertFalse(sealed.readBytes().contentEquals(payload))

            assertTrue(ChatSyncArchiveCrypto.decrypt(sealed, opened, "correct horse"))
            assertArrayEquals(payload, opened.readBytes())
        } finally {
            plain.delete()
            sealed.delete()
            opened.delete()
        }
    }

    @Test
    fun wrongPassphraseFailsClosed() {
        val plain = File.createTempFile("crypto-plain", ".agora")
        val sealed = File.createTempFile("crypto-sealed", ".agora")
        val opened = File.createTempFile("crypto-opened", ".agora")
        try {
            plain.writeText("archive bytes")
            ChatSyncArchiveCrypto.encrypt(plain, sealed, "right")
            assertFalse(ChatSyncArchiveCrypto.decrypt(sealed, opened, "wrong"))
            assertFalse(opened.exists())
        } finally {
            plain.delete()
            sealed.delete()
            opened.delete()
        }
    }

    @Test
    fun tombstoneBytesRoundTripAndRejectTheWrongPassphrase() {
        val payload = """{"id":"conversation","deletedAt":1,"device":"abc"}""".toByteArray()
        val sealed = ChatSyncArchiveCrypto.encryptBytes(payload, "right")
        assertTrue(ChatSyncArchiveCrypto.isEncrypted(sealed))
        assertArrayEquals(payload, ChatSyncArchiveCrypto.decryptBytes(sealed, "right"))
        assertEquals(null, ChatSyncArchiveCrypto.decryptBytes(sealed, "wrong"))
    }

    @Test
    fun aConfiguredPassphraseRefusesPlaintextPeers() {
        assertEquals(ChatSyncPayloadKey.PLAIN, chatSyncPayloadKey(passphraseSet = false, sealed = false))
        assertEquals(ChatSyncPayloadKey.SEALED, chatSyncPayloadKey(passphraseSet = true, sealed = true))
        assertEquals(
            ChatSyncPayloadKey.PASSPHRASE_REQUIRED,
            chatSyncPayloadKey(passphraseSet = false, sealed = true),
        )
        assertEquals(
            ChatSyncPayloadKey.REJECT_UNSEALED,
            chatSyncPayloadKey(passphraseSet = true, sealed = false),
        )
    }

    private fun File.prefix(count: Int): ByteArray =
        inputStream().use { input ->
            val bytes = ByteArray(count)
            val read = input.read(bytes)
            if (read <= 0) ByteArray(0) else bytes.copyOf(read)
        }
}
