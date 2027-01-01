package com.newoether.agora.sync

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ReopenProofTest {
    @Test
    fun reopenRequiresBothHeadersIdenticalManifestAndUnchangedFamily() = runBlocking {
        val pair = nonce().hex()
        RoomRunner("proof", pair).use { room ->
            val root = room.append("input", "output")
            val other = room.append("other", "independent")
            room.removeProofSchema(upgrade = true)
            check(room.snapshot(root).messages.any { it.text == "output" })
            val scope = nonce()
            val edit = nonce()
            val remoteScope = nonce()
            val remoteEdit = nonce()
            val body = nonce()
            fun proof() = ReopenProof(room.proofs, pair)
            suspend fun confirm(key: String, echo: ByteArray = body) {
                room.snapshot(key)
                val session = proof()
                session.acknowledged(key, hash(body).hex(), scope, edit)
                val fence = session.beginEcho(key, echo) ?: return
                check(session.read(key) == null)
                session.received(key, fence, remoteScope, remoteEdit)
            }
            confirm(root, nonce())
            check(proof().read(root) == null)
            confirm(root)
            confirm(other)
            room.reopen()
            check(proof().read(root) == listOf(scope, edit, remoteScope, remoteEdit).map { it.hex() })
            check(ReopenProof(room.proofs, nonce().hex()).read(root) == null)
            room.removeProofSchema(upgrade = false)
            check(proof().read(root) == null)
            confirm(root)
            confirm(other)
            val dao = room.proofs
            val old = checkNotNull(dao.proof(pair, root))
            dao.arm(old.copy(headers = "0".repeat(320)))
            check(proof().read(root) == null)
            dao.arm(old)
            room.editMessage(root)
            check(dao.seal(pair, root, old.fence, old.headers) == 0)
            check(proof().read(root) == null && proof().read(other) != null)
            val id = room.store.shared(pair).entries.single { it.value == other }.key
            room.store.unshare(pair, id)
            check(proof().read(other) == null)
        }
    }
}
