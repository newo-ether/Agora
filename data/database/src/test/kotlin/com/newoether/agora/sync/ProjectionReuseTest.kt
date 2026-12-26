package com.newoether.agora.sync

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.SyncRun
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ProjectionReuseTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val pair = "1".repeat(64)
    private val run = "2".repeat(64)
    private val root = "3".repeat(64)
    private val input = "4".repeat(64)
    private val tool = "5".repeat(64)
    private val result = "6".repeat(64)
    private val answer = "7".repeat(64)
    private val bytes = "history".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).hexDigest()

    private fun history() = SyncChat(
        root, "Chat", listOf(SyncRun(run, null, 2, 1, 4)),
        listOf(SyncMessage(input, null, run, 0, 0, 4, 1, "Hello", null)),
    )

    private fun historyWithMedia(blob: SyncBlob): SyncChat {
        val ref = MEDIA_PREFIX + blob.hash
        val call = """{"type":"tool","toolCallId":"call_1","toolName":"demo","toolState":"succeeded","toolResult":"OK"}"""
        val image = """{"path":"$ref","mimeType":"image/png","sizeBytes":7}"""
        return history().copy(
            full = true, blobs = listOf(blob),
            messages = listOf(
                history().messages.single().copy(
                    detail = """{"images":["$ref"],"attachmentMeta":{"items":[{"type":"image","image_index":0,"imageArtifacts":[$image]}]}}""",
                ),
                SyncMessage(tool, input, run, 1, 1, 4, 2, "", null, """{"kind":"tool","segments":[$call]}"""),
                SyncMessage(result, tool, run, 2, 0, 4, 3, "OK", null,
                    """{"kind":"result","segments":[{"type":"tool","toolCallId":"call_1","toolImages":[$image]}]}"""),
                SyncMessage(answer, result, run, 3, 1, 4, 4, "Answer", null,
                    """{"thoughts":"Thinking","segments":[{"type":"tool","toolCallId":"call_1","toolRoundId":"$tool"}]}"""),
            ),
        )
    }

    private suspend fun exercise(block: suspend (ChatDatabase, RoomSyncStore) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).build()
        try {
            block(db, RoomSyncStore(db, context))
        } finally {
            db.close()
        }
    }

    @Test fun confirmedMediaAndPlanKeepManifestButRecheckPublishedBytes() = runBlocking {
        exercise { db, store ->
            com.newoether.agora.data.local.migration.installSyncInvalidation(db.openHelper.writableDatabase)
            val folder = File(context.noBackupFilesDir, "peer-incoming/$pair").apply { mkdirs() }
            val path = File(folder, "$hash.part").apply { writeBytes(bytes) }
            val tree = historyWithMedia(SyncBlob(hash, bytes.size.toLong(), path.path))
                .copy(snapshots = mapOf(input to """{"clearGoal":true}"""))
            assertTrue(store.apply(pair, tree, true))
            val first = checkNotNull(store.exportOffer(pair, root, emptySet()))
            val known = first.tokens.values.toSet()
            val again = checkNotNull(store.exportOffer(pair, root, known))
            assertEquals(setOf(run), again.omitted)
            assertTrue(again.chat.messages.isEmpty())
            assertEquals(first.chat.blobs, again.chat.blobs)
            assertEquals(tree.snapshots, again.chat.snapshots)
            assertEquals(first.chat, store.exportRoot(pair, root, true))
            assertFalse(store.apply(pair, tree, true))
            val file = File(first.chat.blobs.single().path)
            file.writeText("changed")
            val missing = checkNotNull(store.exportOffer(pair, root, known)).chat.blobs.single()
            assertEquals("", missing.path)
            assertEquals(hash, missing.hash)
            file.writeBytes(bytes)
            assertEquals(first.chat, store.exportRoot(pair, root, true))
            val reopened = RoomSyncStore(db, context).exportOffer(pair, root, known)!!
            assertTrue(reopened.omitted.isEmpty())
            assertEquals(first.chat, reopened.chat)
        }
    }

    @Test fun acknowledgedHistoryDoesNotFetchOldRowsOrAggregateTheirPayloads() = runBlocking {
        val reads = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .setQueryCallback({ sql, _ -> reads.add(sql.lowercase()) }, java.util.concurrent.Executor { it.run() })
            .build()
        try {
            com.newoether.agora.data.local.migration.installSyncInvalidation(db.openHelper.writableDatabase)
            val store = RoomSyncStore(db, context)
            val runs = (1..96).map { SyncRun(it.toString(16).padStart(64, '0'), null, 2, 1, 2) }
            val rows = runs.mapIndexed { i, owner ->
                SyncMessage((i + 1000).toString(16).padStart(64, '0'), null, owner.id, 0, 0, 4, 1,
                    "x".repeat(16384), null, """{"thoughts":"retained"}""")
            }
            val source = SyncChat(root, "large", runs, rows, full = true)
            store.apply(pair, source, true)
            val first = store.exportOffer(pair, root, emptySet())!!
            reads.clear()
            val offer = store.exportOffer(pair, root, first.tokens.values.toSet())!!
            assertEquals(96, offer.omitted.size)
            assertTrue(offer.chat.messages.isEmpty())
            assertTrue(reads.any { "sync_run_hints" in it })
            assertTrue(reads.none { "from messages" in it && "count(*)" !in it })
            assertTrue(reads.none { "from sync_details" in it })
            assertEquals(source, store.exportRoot(pair, root, true))
        } finally {
            db.close()
        }
    }

    @Test fun warmAppendReturnsOnlyNewRunAndRollbackPreservesOldProjection() = runBlocking {
        exercise { db, store ->
            com.newoether.agora.data.local.migration.installSyncInvalidation(db.openHelper.writableDatabase)
            val original = history().copy(full = true)
            store.apply(pair, original, true)
            val first = store.exportOffer(pair, root, emptySet())!!
            val secondRun = "9".repeat(64)
            val next = original.copy(
                runs = original.runs + SyncRun(secondRun, run, 2, 5, 6),
                messages = original.messages + SyncMessage(answer, input, secondRun, 0, 1, 4, 5, "reply", null),
            )
            assertTrue(store.apply(pair, next, true))
            val delta = store.exportOffer(pair, root, first.tokens.values.toSet())!!
            assertEquals(setOf(run), delta.omitted)
            assertEquals(listOf(next.messages.last()), delta.chat.messages)
            assertEquals(next, store.exportRoot(pair, root, true))
            val owner = store.full(pair).keys.single()
            val dao = db.chatDao()
            val row = dao.getMessage(db.syncHistoryDao().messages(owner).first { it.text == "Hello" }.id)!!
            runCatching { db.withTransaction { dao.upsertMessage(row.copy(text = "lost")); error("rollback") } }
            assertEquals(next, store.exportRoot(pair, root, true))
            dao.upsertMessage(row.copy(text = "edited"))
            val changed = store.exportOffer(pair, root, delta.tokens.values.toSet())!!
            assertTrue(changed.omitted.isEmpty())
            assertTrue(changed.chat.messages.any { it.text == "edited" })
        }
    }
}
