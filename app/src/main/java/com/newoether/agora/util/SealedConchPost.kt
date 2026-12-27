package com.newoether.agora.util

import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.util.Base64
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Never log or reuse this request. A peer receives only one ephemeral response key. */
internal class SealedConchPost(path: String, payload: String, pubKey: X25519PublicKeyParameters, apiKey: String) {
    private val ephemeralKP = ShellCrypto.generateEphemeralKeyPair()
    val aesKey = ShellCrypto.deriveAesKey(ephemeralKP.privateKey, pubKey)
    val encryptedBody = ShellCrypto.encrypt(aesKey, payload.toByteArray(Charsets.UTF_8))
    private val bodyBytes = encryptedBody.toByteArray(Charsets.UTF_8)
    private val bodySha256 = ShellCrypto.sha256Hex(bodyBytes)
    private val timestamp = System.currentTimeMillis() / 1000
    private val nonce = ShellCrypto.generateNonce()
    private val clientPubKey = ShellCrypto.encodePublicKey(ephemeralKP.public)
    private val signature = ShellCrypto.sign(apiKey, timestamp, "POST", path, bodySha256, nonce, clientPubKey)

    val headers = mapOf(
        "Content-Type" to "application/octet-stream",
        "X-Timestamp" to timestamp.toString(),
        "X-Signature" to signature,
        "X-Nonce" to nonce,
        "X-Encryption" to "v2",
        "X-Client-Public-Key" to clientPubKey
    )

    fun peer(origin: String) = buildJsonObject {
        put("origin", origin)
        put("body", encryptedBody)
        put("session", Base64.getEncoder().encodeToString(aesKey))
        put("signature", signature)
        put("timestamp", timestamp.toString())
        put("nonce", nonce)
        put("client_key", clientPubKey)
    }
}
