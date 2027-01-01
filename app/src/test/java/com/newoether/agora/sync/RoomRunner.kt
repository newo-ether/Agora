package com.newoether.agora.sync

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncChat
import java.util.UUID

// Host with RobolectricTestRunner, Config(sdk=[35],application=Application::class), SQLiteMode.Mode.NATIVE.
class RoomRunner(name: String, val pair: String, private val lab: java.io.File? = null) : AutoCloseable {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    val incoming = java.io.File(lab ?: context.noBackupFilesDir, "peer-incoming/$pair")
    private val file = "sync-test-${UUID.randomUUID()}-${name.filter(Char::isLetterOrDigit)}.db"
    init {
        lab?.resolve("phone.db")?.takeIf { it.exists() }?.copyTo(context.getDatabasePath(file))
    }
    private fun open() = Room.databaseBuilder(context, ChatDatabase::class.java, file)
        .addMigrations(com.newoether.agora.data.local.migration.MIGRATION_59_60)
        .addCallback(object : androidx.room.RoomDatabase.Callback() {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                com.newoether.agora.data.local.migration.installSyncInvalidation(db)
                com.newoether.agora.data.local.migration.installSyncProofs(db)
            }

            override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                com.newoether.agora.data.local.migration.verifySyncProofTriggers(db)
            }
        }).build()
    private var database = open()
    internal fun answerFiles() = AnswerTransfers(context, database.syncHistoryDao(), store) { pair }
    suspend fun answerId(root: String, wire: String) =
        checkNotNull(database.syncHistoryDao().answerByWire(pair, root, wire)).localId

    val proofs get() = database.syncHistoryDao()
    val lifecycle get() = PeerLifecycle(database, context)

    suspend fun evictDelivered(root: String) {
        lifecycle.act(pair, root, "remove", database.syncHistoryDao().stamp(root))
    }
    var store = RoomSyncStore(database, context)
        private set

    fun reopen() {
        database.close()
        database = open()
        store = RoomSyncStore(database, context)
    }

    suspend fun append(text: String, reply: String, root: String? = null, attachment: String? = null): String {
        val dao = database.chatDao()
        val id = root?.let { store.shared(pair).entries.single { it.value == root }.key }
            ?: UUID.randomUUID().toString()
        val at = System.currentTimeMillis()
        database.withTransaction {
            if (root == null) dao.upsertConversation(ChatEntity(id, "Interop", at, at))
            val runs = dao.getRunsForConversationSnapshot(id)
            val base = if (runs.isEmpty()) null else dao.getMessagesForRuns(runs.map { it.id })
                .filter { it.participant == Participant.MODEL }.maxByOrNull { it.timestamp }
            val run = RunEntity(
                UUID.randomUUID().toString(), id, base?.runId, RunStatus.ACTIVE, 1, at, at,
            )
            val input = MessageEntity(
                UUID.randomUUID().toString(), id, base?.id, text, participant = Participant.USER,
                timestamp = at, runId = run.id, runSequence = 0, consumedAtPass = 0, attachmentMeta = attachment,
            )
            val answer = MessageEntity(
                UUID.randomUUID().toString(), id, input.id, reply, participant = Participant.MODEL,
                timestamp = at + 1, modelName = "GPT 6.3 Astra", runId = run.id, runSequence = 1,
            )
            dao.createRunWithMessages(
                run, listOf(input, answer.copy(text = "", status = MessageStatus.SENDING)),
                mapOf(input.parentId to input.id, input.id to answer.id), null, at, true,
            )
            dao.upsertMessage(answer)
            dao.upsertRun(run.copy(
                status = RunStatus.COMPLETED, activeSlot = null, lastCheckpointAt = at + 2,
                endedAt = at + 2, endReason = RunEndReason.MODEL_COMPLETED,
            ))
        }
        return store.share(pair, id)
    }

    suspend fun removeProofSchema(upgrade: Boolean) {
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            if (upgrade) {
                db.query("SELECT name FROM sqlite_master WHERE type='trigger' AND name GLOB 'proof_*'").use {
                    buildList { while (it.moveToNext()) add(it.getString(0)) }
                }.forEach { db.execSQL("DROP TRIGGER $it") }
                db.execSQL("DROP TABLE sync_proofs")
                db.version = 59
            } else db.execSQL("DROP TRIGGER proof_messages_UPDATE")
        }
        reopen()
    }

    suspend fun editMessage(root: String) {
        val id = store.shared(pair).entries.single { it.value == root }.key
        database.withTransaction {
            database.openHelper.writableDatabase.execSQL(
                "UPDATE messages SET text='edited' WHERE conversationId=?", arrayOf(id),
            )
        }
    }

    suspend fun addFamily(root: String) {
        val dao = database.chatDao()
        val id = store.shared(pair).entries.single { it.value == root }.key
        val run = dao.getRunsForConversationSnapshot(id).single()
        val rows = dao.getMessagesForRuns(listOf(run.id))
        val input = rows.single { it.participant == Participant.USER }
        val child = UUID.randomUUID().toString()
        val nestedRun = UUID.randomUUID().toString()
        database.withTransaction {
            dao.upsertMessage(input.copy(planSnapshotJson = """{"todos":[],"clearGoal":true}"""))
            database.syncHistoryDao().applyPlan(id, """[{"content":"phone task"}]""", null, System.currentTimeMillis())
            dao.upsertConversation(ChatEntity(child, "worker", origin = "subagent", parentConversationId = id,
                goalJson = """{"objective":"child goal","status":"active"}"""))
            dao.insertRun(run.copy(id = nestedRun, conversationId = child))
            dao.insertMessage(input.copy(id = UUID.randomUUID().toString(), conversationId = child,
                runId = nestedRun, text = "private worker history"))
        }
    }

    suspend fun mediaFixture(): String {
        val sample = ByteArray(800031) { (it % 179).toByte() }
        val digest = hash(sample).hex()
        incoming.mkdirs()
        val file = java.io.File(incoming, "$digest.part").also { it.writeBytes(sample) }
        val root = nonce().hex()
        val run = nonce().hex()
        val input = nonce().hex()
        val detail = """{"images":["agora-media:$digest"]}"""
        val answer = """{"segments":[{"type":"tool","toolCallId":"tool1","toolName":"demo","toolResult":"  /private/trace/phone  ","toolState":"succeeded","toolTarget":"Phone fixture"}]}"""
        check(store.apply(pair, SyncChat(
            root, "Phone tree", listOf(com.newoether.agora.model.sync.SyncRun(run, null, 2, 1, 6)),
            listOf(
                com.newoether.agora.model.sync.SyncMessage(input, null, run, 0, 0, 4, 1, "input", null, detail),
                com.newoether.agora.model.sync.SyncMessage(nonce().hex(), input, run, 1, 1, 4, 2, "done", null, answer),
            ), full = true,
            blobs = listOf(com.newoether.agora.model.sync.SyncBlob(digest, sample.size.toLong(), file.path)),
        ), allowPendingMedia = true))
        file.delete()
        return root
    }

    suspend fun snapshot(root: String): SyncChat = checkNotNull(store.exportRoot(pair, root, allowPendingMedia = true))

    suspend fun verify(root: String, expected: SyncChat) {
        val graph = snapshot(root)
        check(graph == expected.copy(
            runs = expected.runs.sortedBy { it.id }, messages = expected.messages.sortedBy { it.id },
        )) { "Unexpected stored graph" }
        val id = store.shared(pair).entries.single { it.value == root }.key
        check(database.chatDao().getLiveRun(id) == null)
        check(database.chatDao().getRunsForConversationSnapshot(id).size == expected.runs.size)
    }

    override fun close() {
        database.close()
        if (lab != null) context.getDatabasePath(file).copyTo(lab.resolve("phone.db"), overwrite = true)
        context.deleteDatabase(file)
    }
}
