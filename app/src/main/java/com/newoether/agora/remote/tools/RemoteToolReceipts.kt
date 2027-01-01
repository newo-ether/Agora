package com.newoether.agora.remote.tools

import com.newoether.agora.remote.*
import com.newoether.agora.util.SecretCrypto
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class RemoteOperation(
    val owner: String,
    val target: RemoteTarget,
    val conversation: String,
    val action: String,
    val invocation: String,
    val turn: String?,
    val fingerprint: String,
    val id: String = newRemoteRef("op"),
    val clientId: String = java.util.UUID.randomUUID().toString(),
    val status: String = "unknown",
    val created: Long,
) {
    fun observe(page: RemoteConversationPage): RemoteOperation {
        if (status in setOf("rejected", "delivered", "stopped", "finished")) return this
        if (action == "stop_turn") {
            val live = page.runtime ?: return this
            return when {
                turn == null || live.completedTurnId != turn -> this
                live.status in setOf("stopped", "interrupted") -> copy(status = "stopped")
                else -> copy(status = "finished")
            }
        }
        val receipt = page.inputReceipts.singleOrNull { it.clientId == clientId }
        val confirmed = receipt?.takeIf { it.kind.isEmpty() || it.state == "observed" }
        val nativeTurn = confirmed?.turnId?.takeIf(String::isNotBlank) ?: turn
        if (turn != null && turn != nativeTurn) return this
        fun matches(role: String, client: String?, rowTurn: String, id: String, nativeId: String?): Boolean {
            if (role != "user" || nativeTurn != null && nativeTurn != rowTurn) return false
            if (!client.isNullOrBlank()) return client == clientId
            val message = confirmed?.messageId?.takeIf(String::isNotBlank) ?: return false
            return message == id || message == nativeId
        }
        val exact = page.nodes.firstOrNull { matches(it.role, it.clientId, it.turnId, it.id, it.nativeId) }?.turnId
            ?: page.messages.firstOrNull { matches(it.role, it.clientId, it.turnId, it.id, it.nativeId) }?.turnId
        return when {
            receipt?.state == "rejected" -> copy(status = "rejected")
            exact != null -> copy(status = "delivered", turn = nativeTurn ?: exact.takeIf(String::isNotBlank))
            page.queued.any { it.clientId == clientId && it.id.isNotBlank() } -> copy(status = "queued")
            else -> copy(turn = nativeTurn)
        }
    }
}

/** The encrypted journal is committed before a mutation. A restart can inspect but never replay it. */
internal class RemoteToolReceipts(
    private val file: File,
    private val seal: (String) -> String = SecretCrypto::encrypt,
    private val open: (String) -> String = SecretCrypto::decrypt,
) {
    private val mutex = Mutex()

    private fun read(): List<RemoteOperation> {
        if (!file.exists()) return emptyList()
        val now = System.currentTimeMillis()
        val saved = Json.decodeFromString<List<RemoteOperation>>(open(file.readText()))
        val current = saved.filter { now - it.created in 0L until 86_400_000L }
        if (current.size != saved.size) save(current)
        return current
    }

    private fun save(operations: List<RemoteOperation>) {
        file.savePrivateRecord(seal(Json.encodeToString(operations)))
    }

    suspend fun sends(owner: String, target: RemoteTarget): List<RemoteOperation> = withContext(Dispatchers.IO) {
        mutex.withLock {
            read().filter { it.owner == owner && it.target == target && it.action == "send_message" && it.status != "rejected" }
        }
    }

    suspend fun lookup(owner: String, id: String): RemoteOperation = withContext(Dispatchers.IO) {
        mutex.withLock {
            read().firstOrNull { it.owner == owner && it.id == id }
                ?: throw RemoteToolFailure("operation_expired", "ask_user")
        }
    }

    suspend fun record(operation: RemoteOperation): RemoteOperation = withContext(Dispatchers.IO) {
        mutex.withLock {
            val prior = read()
            prior.firstOrNull { it.invocation == operation.invocation && it.owner == operation.owner }
                ?.let { return@withLock it }
            if (prior.any { it.target.pairing == operation.target.pairing &&
                    it.target.scope == operation.target.scope && it.target.canonical == operation.target.canonical &&
                    it.action == operation.action && it.fingerprint == operation.fingerprint &&
                    it.status in setOf("unknown", "submitted", "queued", "stop_requested") }) {
                throw RemoteToolFailure("duplicate_pending", "check_operation")
            }
            save((prior + operation).takeLast(256))
            operation
        }
    }

    suspend fun update(operation: RemoteOperation): RemoteOperation = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = read()
            val prior = current.singleOrNull { it.id == operation.id }
                ?: throw RemoteToolFailure("operation_expired")
            if (prior.status in setOf("rejected", "delivered", "finished", "stopped")) return@withLock prior
            if (prior != operation) save(current.map { if (it.id == operation.id) operation else it })
            operation
        }
    }
}
