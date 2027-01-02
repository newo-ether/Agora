package com.newoether.agora.sync

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

private const val PREFIX = "agora-pair-v1."
private val random = SecureRandom()
internal fun nonce() = ByteArray(32).also(random::nextBytes)
internal fun device(keys: Fields) = hash(domain("device", keys))

internal data class Invitation(val fields: Fields, val host: String, val expires: Long) {
    override fun toString() = "Invitation(redacted)"
    val owner = bytes(fields[1])
    val desktop = fields(fields[2], 3)
    val digest = hash(pack(fields))

    // The issuer burns the offer after 120 seconds on its own clock. Allow limited peer skew.
    fun valid() = expires - System.currentTimeMillis() / 1000 in -120L..240L

    companion object {
        fun parse(token: String): Invitation {
            val tunnel = token.startsWith("agora-pair-v2.")
            val prefix = if (tunnel) "agora-pair-v2." else PREFIX
            require(token.startsWith(prefix) && token.length <= 2048)
            val body = Base64.getUrlDecoder().decode(token.removePrefix(prefix))
            require(prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(body) == token)
            val invite = fields(unpack(body), 6)
            expect(invite[0], if (tunnel) 2 else 1)
            bytes(invite[3])
            val hostPort = fields(fields(invite[5], 1).single(), 2)
            expect(hostPort[1], 39453)
            val host = hostPort[0] as String
            if (tunnel) require(com.newoether.agora.util.Tailcat.valid(host))
            else {
                val octets = host.split(".")
                require(octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 && it.toInt().toString() == it })
                require(octets[0].toInt() in 1..223 && octets[0] != "127" && !host.startsWith("169.254."))
            }
            return Invitation(invite, host, invite[4] as Long).also {
                require(it.valid())
                it.desktop.forEach { key -> bytes(key) }
            }
        }
    }
}

internal data class PhoneKeys(val signing: ByteArray, val receiving: ByteArray, val certificate: ByteArray) {
    val store = KeyStore.getInstance("PKCS12").apply {
        load(certificate.inputStream(), CharArray(0))
    }
    val descriptor = listOf(
        Ed25519PrivateKeyParameters(signing, 0).generatePublicKey().encoded,
        X25519PrivateKeyParameters(receiving, 0).generatePublicKey().encoded,
        hash(store.getCertificate("peer").publicKey.encoded),
    )
    val id = device(descriptor)

    fun sign(data: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, Ed25519PrivateKeyParameters(signing, 0))
        update(data, 0, data.size)
        generateSignature()
    }

    companion object {
        fun create(): PhoneKeys {
            val pair = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"), random)
            }.generateKeyPair()
            val now = System.currentTimeMillis()
            val name = X500Name("CN=Agora Sync")
            val leaf = JcaX509v3CertificateBuilder(
                name, BigInteger(128, random).add(BigInteger.ONE), Date(now - 120000),
                Date(now + 1095L * 86400000L), name, pair.public,
            )
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
            val cert = JcaX509CertificateConverter().getCertificate(leaf)
            val output = java.io.ByteArrayOutputStream()
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("peer", pair.private, CharArray(0), arrayOf(cert))
                store(output, CharArray(0))
            }
            return PhoneKeys(nonce(), nonce(), output.toByteArray())
        }
    }
}

internal fun verify(key: ByteArray, data: ByteArray, signature: ByteArray) {
    require(Ed25519.validatePublicKeyFull(key, 0))
    val verifier = Ed25519Signer()
    verifier.init(false, Ed25519PublicKeyParameters(key, 0))
    verifier.update(data, 0, data.size)
    require(verifier.verifySignature(signature))
}

private fun verified(record: Fields, owner: ByteArray, signer: ByteArray, key: ByteArray): Fields {
    fields(record, 2)
    val data = bytes(record[0], -1)
    require(data.size <= 768 * 1024)
    verify(key, domain("record", data), bytes(record[1], 64))
    val statement = fields(unpack(data), 4)
    expect(statement[0], 1)
    expect(statement[1], owner)
    expect(statement[2], signer)
    return fields(statement[3])
}

internal class PhoneProfile(
    val keys: PhoneKeys, val host: String, val owner: ByteArray, val desktop: Fields,
    val genesis: Fields, val roster: Fields,
) {
    val remoteId = device(desktop)
    val rosterId = hash(pack(roster))
    val pair = rosterId.hex()

    fun record(vararg content: Any?): Fields {
        val data = pack(listOf(1, owner, keys.id, content.toList()))
        return listOf(data, keys.sign(domain("record", data)))
    }

    fun read(record: Fields) = verified(record, owner, remoteId, bytes(desktop[0]))

    fun serialize() = pack(listOf(keys.signing, keys.receiving, keys.certificate, host, owner, desktop, genesis, roster))

    companion object {
        fun load(data: ByteArray): PhoneProfile {
            val row = fields(unpack(data), 8)
            val keys = PhoneKeys(bytes(row[0]), bytes(row[1]), bytes(row[2], -1))
            return PhoneProfile(keys, row[3] as String, bytes(row[4]), fields(row[5], 3), fields(row[6]), fields(row[7]))
        }
    }
}

internal class Enrollment(val invite: Invitation, private val keys: PhoneKeys) {
    private val challenge = nonce()
    private val proof = keys.sign(domain("join", invite.digest, keys.descriptor, challenge))
    val join = listOf(3, invite.fields[3], keys.descriptor, challenge, proof)
    private val digest = hash(pack(join))
    val comparison = hash(domain("compare", invite.digest, digest)).hex().take(32).chunked(4).joinToString(" ")

    fun accept(transfer: Fields, grant: Fields): PhoneProfile {
        require(invite.valid())
        fields(transfer, 2)
        expect(transfer[0], 7)
        val genesis = fields(transfer[1], 2)
        val owner = invite.owner
        val original = fields(verified(genesis, owner, owner, owner), 6)
        val admin = fields(fields(original[3], 1).single(), 4)
        val adminEnrollment = bytes(admin[1], 16)
        val backup = bytes(original[5])
        val empty = emptyList<Any>()
        expect(original, listOf(1, 0, empty, listOf(listOf(invite.desktop, adminEnrollment, 0, 1)), empty, backup))
        fields(grant, 4)
        val roster = fields(grant[3], 2)
        expect(grant, listOf(4, invite.fields[3], digest, roster))
        val member = listOf(keys.descriptor, digest.copyOf(16), 0, 0)
        val sorted = listOf(admin, member).sortedBy { device(fields(it[0])).hex() }
        val result = PhoneProfile(keys, invite.host, owner, invite.desktop, genesis, roster)
        expect(result.read(roster), listOf(1, 1, listOf(hash(pack(genesis))), sorted, empty, backup))
        return result
    }
}
