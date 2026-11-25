package com.newoether.agora.data.sync

import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional passphrase encryption for the archive a device uploads.
 *
 * The remote file is the ordinary `.agora` ZIP sealed with AES-256-GCM; the passphrase never
 * leaves the device and is only kept in the Keystore envelope. A wrong passphrase or a tampered
 * file fails authentication at the end of the stream and nothing is imported.
 */
internal object ChatSyncArchiveCrypto {
    private val magic = "AGORA-SYNC-1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 200_000
    private const val KEY_BITS = 256

    fun isEncrypted(prefix: ByteArray): Boolean =
        prefix.size >= magic.size && magic.indices.all { prefix[it] == magic[it] }

    fun encrypt(source: File, destination: File, passphrase: String) {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
        }
        destination.delete()
        FileOutputStream(destination).use { fileOutput ->
            fileOutput.write(magic)
            fileOutput.write(salt)
            fileOutput.write(iv)
            CipherOutputStream(fileOutput, cipher).use { encrypted ->
                source.inputStream().use { it.copyTo(encrypted) }
            }
        }
    }

    /** Decrypts [source]; false when the passphrase is wrong or the file is not our envelope. */
    fun decrypt(source: File, destination: File, passphrase: String): Boolean {
        destination.delete()
        return runCatching {
            source.inputStream().use { fileInput ->
                val header = ByteArray(magic.size + SALT_BYTES + IV_BYTES)
                var read = 0
                while (read < header.size) {
                    val count = fileInput.read(header, read, header.size - read)
                    if (count < 0) return false
                    read += count
                }
                val salt = header.copyOfRange(magic.size, magic.size + SALT_BYTES)
                val iv = header.copyOfRange(magic.size + SALT_BYTES, header.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, key(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
                }
                FileOutputStream(destination).use { out ->
                    CipherInputStream(fileInput, cipher).use { it.copyTo(out) }
                }
            }
            true
        }.getOrElse {
            destination.delete()
            false
        }
    }

    private fun key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }
}
