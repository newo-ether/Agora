package com.newoether.agora.sync

import android.app.Application
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RoomSyncStoreTest {
    private inline fun <T> ChatDatabase.use(block: (ChatDatabase) -> T): T =
        try { block(this) } finally { close() }

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val pair = "1".repeat(64)
    private val other = "2".repeat(64)
    private fun database() = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).build()
    private val root = "3".repeat(64)
    private val run = "4".repeat(64)
    private val user = "5".repeat(64)
    private val answer = "6".repeat(64)

    private fun history() = SyncChat(
        root, "Chat", listOf(SyncRun(run, null, 2, 1, 4)),
        listOf(
            SyncMessage(user, null, run, 0, 0, 4, 1, "Hi", null),
            SyncMessage(answer, user, run, 1, 1, 4, 3, "你好", "GPT 6.3 Astra"),
        ),
    )

    @Test fun switchAndStopKeepOneConversationAcrossBothDevices() = runBlocking {
        database().use { left -> database().use { right ->
            val a = RoomSyncStore(left)
            val b = RoomSyncStore(right)
            val first = history().copy(full = true)
            a.apply(pair, first)
            b.apply(pair, first)
            val x = a.shared(pair).keys.single()
            val y = b.shared(pair).keys.single()
            val life = PeerLifecycle(left)
            repeat(2) {
                assertEquals(root, life.setChatSync(pair, x, false))
                assertNull(a.exportRoot(pair, root))
                assertFalse(a.isShared(pair, root))
                assertEquals(root, life.setChatSync(pair, x, true))
                assertTrue(a.isShared(pair, root))
                b.apply(pair, a.export(pair).single())
            }
            a.unshare(pair, x)
            assertTrue(a.shared(pair).isEmpty())
            val next = life.setChatSync(pair, x, true)
            assertNotEquals(root, next)
            assertFalse(a.isShared(pair, root))
            assertTrue(a.isShared(pair, next))
            val once = a.export(pair).single()
            a.unshare(pair, x)
            val later = a.share(pair, x)
            val incoming = a.export(pair).single()
            assertFalse(a.isShared(pair, next))
            assertTrue(a.isShared(pair, later))
            PeerLifecycle(right).setChatSync(pair, y, false)
            assertFalse(b.canReceiveFull(pair, later))
            assertTrue(runCatching { b.apply(pair, incoming) }.isFailure)
            PeerLifecycle(right).setChatSync(pair, y, true)
            repeat(2) { b.apply(pair, incoming) }
            assertEquals(later, b.shared(pair).getValue(y))
            assertTrue(runCatching { b.apply(pair, once) }.isFailure)
            assertTrue(runCatching { b.apply(pair, first) }.isFailure)
            a.unshare(pair, x)
            b.unshare(pair, y)
            val reverse = b.share(pair, y)
            assertFalse(a.canReceiveFull(pair, reverse))
            assertTrue(runCatching { a.apply(pair, b.export(pair).single()) }.isFailure)
            assertTrue(a.shared(pair).isEmpty())
            assertEquals(reverse, a.share(pair, x))
            a.apply(pair, b.export(pair).single())
            assertEquals(listOf(x), left.chatDao().getAllConversationIds().toList())
            assertEquals(listOf(y), right.chatDao().getAllConversationIds().toList())
            assertEquals(first.messages.map { it.id }.toSet(), a.export(pair).single().messages.map { it.id }.toSet())
        } }
    }

    @Test fun chunkAuthorizationRequiresOneBoundPairAndTheCurrentLifecycleMode() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            assertFalse(store.isShared(pair, root))
            assertTrue(store.canReceiveFull(pair, root))
            store.apply(pair, history().copy(full = true))
            val dao = db.syncHistoryDao()
            val state = requireNotNull(dao.state(root))
            for (mode in listOf("active", "paused", "empty", "reopening", "removed", "trash", "recovery", "purged")) {
                dao.saveState(state.copy(mode = mode))
                assertEquals(mode, mode in listOf("active", "reopening"), store.isShared(pair, root))
                assertFalse(store.isShared(other, root))
            }
            dao.saveState(state.copy(pair = other))
            assertFalse(store.isShared(pair, root))
            assertFalse(store.isShared(other, root))
            dao.clearState(root)
            assertTrue(store.isShared(pair, root))
            assertFalse(store.isShared(other, root))
        }
    }

    @Test fun pairAgainRecognizesOldCopyEvenOnReplay() = runBlocking {
        for (both in listOf(false, true)) database().use { left -> database().use { right ->
            val a = RoomSyncStore(left)
            val b = RoomSyncStore(right)
            val original = history().copy(full = true)
            a.apply(pair, original)
            b.apply(pair, original)
            val source = a.shared(pair).keys.single()
            val target = b.shared(pair).keys.single()
            a.forget(pair)
            b.forget(pair)
            assertTrue(b.shared(pair).isEmpty())
            assertTrue(runCatching { b.apply(pair, original) }.isFailure)
            val newRoot = a.share(other, source)
            assertFalse(newRoot == root)
            if (both) assertEquals(newRoot, b.share(other, target))
            repeat(2) { b.apply(other, a.export(other).single()) }
            assertEquals(listOf(target), right.chatDao().getAllConversationIds().toList())
            assertEquals(target, b.shared(other).keys.single())
            assertEquals(2, b.export(other).single().messages.size)
            a.forget(other)
            b.forget(other)
            val third = "a".repeat(64)
            b.share(third, target)
            a.apply(third, b.export(third).single())
            assertEquals(source, a.shared(third).keys.single())
            // Even identical Run IDs, title and bytes are not evidence of the same owner.
            a.apply(third, original.copy(root = "e".repeat(64)))
            assertEquals(2, left.chatDao().getAllConversationIds().size)
        } }
    }

    @Test fun migrationAndLocalOptInSurviveReopen() = runBlocking {
        var project = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        while (!File(project, "app/schemas").isDirectory) project = requireNotNull(project.parentFile)
        val path = "app/schemas/com.newoether.agora.data.local.ChatDatabase/52.json"
        val schema = Json.parseToJsonElement(File(project, path).readText()).jsonObject.getValue("database").jsonObject
        context.deleteDatabase(ChatDatabase.DB_NAME)
        val callback = object : SupportSQLiteOpenHelper.Callback(52) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                schema.getValue("entities").jsonArray.forEach { entry ->
                    val table = entry.jsonObject
                    val name = table.getValue("tableName").jsonPrimitive.content
                    fun execute(row: kotlinx.serialization.json.JsonObject) {
                        db.execSQL(row.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", name))
                    }
                    execute(table)
                    table["indices"]?.jsonArray?.forEach { execute(it.jsonObject) }
                }
                db.execSQL("""INSERT INTO conversations
                    (id,title,lastUpdated,dataChangedAt,isPinned,origin,graduated,draftText,hasUnreadGeneration,createdAt)
                    VALUES ('old','Chat',1,1,0,'user',0,'private draft',0,1)""")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("unexpected")
        }
        FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(ChatDatabase.DB_NAME).callback(callback).build()).use { it.writableDatabase }
        try {
            val snapshot = ChatDatabase.build(context).use { db ->
                val store = RoomSyncStore(db)
                assertEquals(ChatDatabase.CURRENT_VERSION, db.openHelper.writableDatabase.version)
                assertEquals("private draft", db.chatDao().getConversation("old")!!.draftText)
                assertTrue(store.export(pair).isEmpty())
                append(db, "old", "r", null, null)
                assertTrue(store.export(pair).isEmpty())
                store.share(pair, "old")
                store.export(pair).single()
            }
            ChatDatabase.build(context).use { db ->
                val store = RoomSyncStore(db)
                assertEquals(snapshot, store.export(pair).single())
                assertFalse(store.apply(pair, snapshot))
                assertTrue(store.export(other).isEmpty())
                assertTrue(runCatching { store.apply(other, snapshot) }.isFailure)
                db.chatDao().deleteConversation("old")
                assertTrue(store.shared(pair).isEmpty())
                assertTrue(runCatching { store.apply(pair, snapshot) }.isFailure)
                assertTrue(db.chatDao().getAllConversationIds().isEmpty())
            }
        } finally {
            context.deleteDatabase(ChatDatabase.DB_NAME)
        }
    }

    @Test fun twoStoresConvergeAfterConcurrentSendsAndPreserveLocalSelection() = runBlocking {
        database().use { left ->
            database().use { right ->
                val a = RoomSyncStore(left)
                val b = RoomSyncStore(right)
                assertTrue(a.apply(pair, history()))
                assertTrue(b.apply(pair, history().copy(messages = history().messages.reversed())))
                val aid = a.shared(pair).keys.single()
                val bid = b.shared(pair).keys.single()
                assertNotEquals(aid, bid)
                for ((db, id) in listOf(left to aid, right to bid)) {
                    val leaf = db.chatDao().getRunsForConversationSnapshot(id).single()
                    assertNull(leaf.activeSlot)
                    val message = db.syncHistoryDao().messages(id).single { it.participant == Participant.MODEL }
                    append(db, id, "r", leaf.id, message.id)
                }
                val local = left.chatDao().getConversation(aid)!!.selectedBranchesJson
                val x = a.export(pair).single()
                val y = b.export(pair).single()
                assertTrue(a.apply(pair, y))
                assertTrue(b.apply(pair, x))
                assertFalse(a.apply(pair, y))
                val merged = a.export(pair).single()
                assertEquals(merged, b.export(pair).single())
                assertEquals(4, merged.messages.size)
                assertEquals(local, left.chatDao().getConversation(aid)!!.selectedBranchesJson)
                a.unshare(pair, aid)
                assertTrue(runCatching { a.apply(pair, merged) }.isFailure)
                assertNotNull(left.chatDao().getConversation(aid))
            }
        }
    }

    @Test fun malformedSnapshotsAndLocalChangesFailClosedWithoutMutatingHistory() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val original = history()
            val input = original.messages.first()
            val reply = original.messages.last()
            listOf(
                original.copy(messages = listOf(input.copy(parentId = answer), reply)),
                original.copy(runs = listOf(original.runs.single().copy(status = 0))),
                original.copy(messages = listOf(input, reply.copy(sequence = 0))),
                original.copy(messages = listOf(input, reply.copy(text = "a".repeat(MAX_BYTES)))),
            ).forEach { assertTrue(runCatching { store.apply(pair, it) }.isFailure) }
            assertTrue(db.chatDao().getAllConversationIds().isEmpty())
            store.apply(pair, original)
            val conflict = original.copy(messages = listOf(input, reply.copy(text = "changed")))
            assertTrue(runCatching { store.apply(pair, conflict) }.isFailure)
            val id = store.shared(pair).keys.single()
            val local = db.chatDao().getMessage(db.syncHistoryDao().messages(id).first().id)!!
            db.chatDao().upsertMessage(local.copy(images = listOf("private.jpg")))
            assertTrue(store.export(pair).isEmpty())
            db.chatDao().upsertMessage(local.copy(text = "local change"))
            assertTrue(runCatching { store.apply(pair, original) }.isFailure)
            assertEquals("local change", db.chatDao().getMessage(local.id)!!.text)
        }
    }

    @Test fun forgetRetiresOnlyTheSelectedPairAndAllowsExplicitFreshShare() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            store.apply(pair, history())
            store.apply(pair, history().copy(root = "7".repeat(64)))
            val unrelated = history().copy(root = "8".repeat(64))
            store.apply(other, unrelated)
            val active = store.shared(pair)
            store.forget(pair)
            assertTrue(store.shared(pair).isEmpty())
            assertTrue(runCatching { store.apply(pair, history()) }.isFailure)
            assertEquals(unrelated, store.export(other).single())
            val newRoot = store.share(other, active.keys.first())
            assertFalse(newRoot in active.values)
            assertEquals(2, store.shared(other).size)
            assertEquals(3, db.chatDao().getAllConversationIds().size)
        }
    }

    @Test fun lostIdentityRetiresGrantsWithoutLosingLocalHistory() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val source = history()
            assertTrue(store.apply(pair, source))
            val id = store.shared(pair).keys.single()
            assertEquals(source, store.exportRoot(pair, source.root))
            assertNull(store.exportRoot(other, source.root))
            store.forgetLostIdentity()
            assertNull(store.exportRoot(pair, source.root))
            assertTrue(runCatching { store.apply(pair, source) }.isFailure)
            val replacement = store.share(other, id)
            assertNotEquals(source.root, replacement)
            assertEquals(1, db.chatDao().getAllConversationIds().size)
            assertEquals(source.messages.size, store.exportRoot(other, replacement)?.messages?.size)
        }
    }

    @Test fun explicitForgetAfterKeyLossReleasesTrashAndRecoveryOnlyToLocalHistory() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val life = PeerLifecycle(db)
            val source = history()
            store.apply(pair, source)
            val originalId = store.shared(pair).keys.single()
            // The peer never saw the reply. It belongs in a separate local recovery.
            val tombstone = PeerMetadata(root, null, null, System.currentTimeMillis(), false, listOf(user), emptyList())
            assertTrue(life.apply(pair, root, tombstone.encode()))
            val recoveryId = checkNotNull(life.list(pair).single { it.recovery }.conversationId)
            assertNull(db.chatDao().getConversation(originalId))
            assertNull(db.chatDao().getConversation(recoveryId))
            assertTrue(runCatching { store.forget(pair) }.isFailure)

            repeat(2) { store.forgetLostIdentity() }
            assertNotNull(db.chatDao().getConversation(originalId))
            assertNotNull(db.chatDao().getConversation(recoveryId))
            assertEquals(setOf(originalId, recoveryId), db.chatDao().getAllConversationIds().toSet())
            assertEquals(2, db.syncHistoryDao().messageCount(originalId))
            assertEquals(1, db.syncHistoryDao().messageCount(recoveryId))
            assertTrue(life.export(pair).isEmpty())
            assertTrue(store.export(other).isEmpty())
            assertFalse(life.canSyncRoot(pair, root))
            assertTrue(runCatching { store.apply(other, source) }.isFailure)
            assertNotEquals(root, store.share(other, originalId))
            assertEquals(setOf(originalId), store.shared(other).keys)
        }
    }

    @Test fun cannotBindOverlappingIdsOrImpossibleTimestamps() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val source = history()
            val wrong = listOf(
                source.copy(root = source.runs.first().id),
                source.copy(root = source.messages.first().id),
                source.copy(messages = source.messages.map { it.copy(timestamp = Long.MAX_VALUE) }),
                source.copy(runs = source.runs.map { it.copy(endedAt = Long.MAX_VALUE) }),
            )
            for (candidate in wrong) assertTrue(runCatching { store.apply(pair, candidate) }.isFailure)
            assertTrue(db.chatDao().getAllConversationIds().isEmpty())
        }
    }

    @Test fun failedCommitRollsBackGraphAndBindingsAndRetryAppliesOnce() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val sql = db.openHelper.writableDatabase
            sql.execSQL("""
                CREATE TRIGGER reject_sync BEFORE INSERT ON sync_facts
                BEGIN SELECT RAISE(ABORT, 'simulated failure'); END
            """)
            assertTrue(runCatching { store.apply(pair, history()) }.isFailure)
            assertTrue(store.shared(pair).isEmpty())
            assertTrue(db.chatDao().getAllConversationIds().isEmpty())
            sql.execSQL("DROP TRIGGER reject_sync")
            assertTrue(store.apply(pair, history()))
            assertFalse(store.apply(pair, history()))
            val id = store.shared(pair).keys.single()
            db.chatDao().insertRun(RunEntity("busy", id, null, RunStatus.ACTIVE, 1, 1, 1))
            assertTrue(store.export(pair).isEmpty())
            assertTrue(runCatching { store.apply(pair, history()) }.isFailure)
            assertEquals("busy", db.chatDao().getLiveRun(id)!!.id)
            val second = history().copy(root = "7".repeat(64))
            assertTrue(store.apply(pair, second))
            assertEquals(second, store.export(pair).single())
        }
    }

    @Test fun activeGrantsSpanPagesWithoutReopeningRetiredBindings() = runBlocking {
        database().use { db ->
            val store = RoomSyncStore(db)
            val keys = (1..129).map { it.toString(16).padStart(64, '0') }
            for (key in keys) {
                assertTrue(store.canReceiveFull(pair, key))
                assertTrue(store.apply(pair, history().copy(root = key, full = true)))
            }
            val active = store.shared(pair)
            assertEquals(129, active.size)
            val last = keys.last()
            assertTrue(store.isShared(pair, last))
            assertFalse(store.isShared(other, last))
            val id = active.entries.single { it.value == last }.key
            store.unshare(pair, id)
            assertFalse(store.isShared(pair, last))
            assertFalse(store.canReceiveFull(pair, last))
            assertNotEquals(last, store.share(pair, id))
            assertEquals(129, store.shared(pair).size)
        }
    }

    private suspend fun append(db: ChatDatabase, id: String, rid: String, parent: String?, message: String?) {
        db.chatDao().insertRun(RunEntity(
            rid, id, parent, RunStatus.COMPLETED, null, 6, 7, endedAt = 7, endReason = RunEndReason.MODEL_COMPLETED,
        ))
        db.chatDao().insertMessage(MessageEntity(
            "same-local-id", id, message, "Same text", participant = Participant.USER, timestamp = 6,
            runId = rid, runSequence = 0, consumedAtPass = 0,
        ))
    }
}
