package com.newoether.agora.sync

import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.data.local.SyncProof

/** One authenticated exchange. Android sends first, then verifies the desktop echo. */
internal class ReopenProof(private val dao: SyncHistoryDao, private val pair: String) {
    private data class Sent(val digest: String, val headers: String)
    private val sent = mutableMapOf<String, Sent>()

    private fun checksum(key: String, value: String) = hash("v1/$pair/$key/$value".encodeToByteArray()).hex()

    suspend fun read(key: String): List<String>? {
        val value = dao.proof(pair, key)?.headers ?: return null
        if (value.length != 320 || value.any { it !in "0123456789abcdef" }) return null
        if (value.takeLast(64) != checksum(key, value.take(256))) return null
        return value.take(256).chunked(64)
    }

    // First projection may install missing portable bindings. Fence the checked echo,
    // after those writes and before the second native projection or merge.
    suspend fun beginEcho(key: String, body: ByteArray): String? {
        val prior = sent[key] ?: return null
        if (hash(body).hex() != prior.digest) return null
        val row = SyncProof(key, pair, nonce().hex())
        dao.arm(row)
        return row.fence
    }

    fun acknowledged(key: String, digest: String, scope: ByteArray, id: ByteArray) {
        sent[key] = Sent(digest, scope.hex() + id.hex())
    }

    suspend fun received(key: String, fence: String, scope: ByteArray, id: ByteArray) {
        val prior = sent.remove(key) ?: return
        val value = prior.headers + scope.hex() + id.hex()
        dao.seal(pair, key, fence, value + checksum(key, value))
    }
}
