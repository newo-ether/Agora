package com.newoether.agora.data.local

import android.app.Application
import android.database.AbstractWindowedCursor
import android.database.CursorWindow
import android.database.sqlite.SQLiteBlobTooBigException
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transactor
import androidx.room.useReaderConnection
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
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
class LoopCursorWindowTest {
    private fun withDatabase(block: suspend (ChatDatabase, ChatDao) -> Unit) = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.databaseBuilder(context, ChatDatabase::class.java, "loop-window-test")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        try {
            val dao = database.chatDao()
            dao.upsertConversation(ChatEntity("target", "test", lastUpdated = 1))
            block(database, dao)
        } finally {
            database.close()
            context.deleteDatabase("loop-window-test")
        }
    }

    @Test fun oversizedLegacyPromptRoundTripsAcrossObserversAndExport() = withDatabase { database, dao ->
        val prompt = "a".repeat(262143) + "\uD83D\uDE42" + "界".repeat(1_000_000)
        val loop = LoopEntity("target", 10, prompt, 20, 3, 4, revision = 5)
        dao.upsertLoop(loop)
        // Reproduce the original projection failure using an explicit native window.
        database.openHelper.readableDatabase.query("SELECT * FROM loops").use { cursor ->
            (cursor as AbstractWindowedCursor).window = CursorWindow("legacy-loop", 2L * 1024 * 1024)
            assertThrows(SQLiteBlobTooBigException::class.java) { cursor.moveToFirst() }
        }
        assertNull(dao.loopRows("target").single().loop.prompt)
        assertEquals(loop, dao.getLoop("target").first())
        assertEquals(loop, dao.getActiveLoops().single())
        assertEquals(loop, dao.observeActiveLoops().first().single())
        assertEquals(loop, dao.getAllLoopsList().single())
        database.useReaderConnection { connection ->
            connection.withTransaction(Transactor.SQLiteTransactionType.DEFERRED) {
                assertEquals(loop, dao.getLoopsForConversationSnapshot("target").single())
            }
        }
        for (value in listOf(null, "", "x".repeat(262144), "y".repeat(262145))) {
            val replacement = loop.copy(prompt = value, active = false)
            dao.upsertLoop(replacement)
            assertEquals(replacement, dao.getLoop("target").first())
            assertTrue(dao.getActiveLoops().isEmpty())
        }
        dao.deleteLoopRow("target")
        assertNull(dao.getLoop("target").first())
    }

    @Test fun activeDirectorySurvivesConcurrentRemovalAndOversizedRecreation() = withDatabase { _, dao ->
        val active = LoopEntity("target", 10, "界".repeat(710_000), 20, revision = 7)
        val paused = active.copy(prompt = "paused", active = false, revision = 8)
        dao.upsertConversation(ChatEntity("stable", "stable", lastUpdated = 1))
        val stable = active.copy(conversationId = "stable", prompt = "stable")
        dao.upsertLoop(stable)
        dao.upsertLoop(active)
        coroutineScope {
            val writer = async {
                repeat(6) {
                    dao.deleteLoopRow("target")
                    dao.upsertLoop(paused)
                    dao.upsertLoop(active)
                }
            }
            repeat(12) {
                val rows = dao.getActiveLoops().toSet()
                assertTrue(rows == setOf(stable) || rows == setOf(stable, active))
                assertTrue(dao.getLoop("target").first() in listOf(null, active, paused))
            }
            writer.await()
        }
        assertEquals(setOf(active, stable), dao.observeActiveLoops().first().toSet())
    }

    @Test fun concurrentReplacementsNeverMixMetadataAndSlices() = withDatabase { _, dao ->
        val first = LoopEntity("target", 10, "a".repeat(530_000), 20, revision = 2)
        val second = first.copy(prompt = "b".repeat(531_000), revision = 3)
        dao.upsertLoop(first)
        coroutineScope {
            val writer = async { repeat(12) { dao.upsertLoop(if (it % 2 == 0) second else first) } }
            repeat(12) {
                val read = dao.getLoop("target").first()
                assertTrue(read == first || read == second)
            }
            writer.await()
        }
        assertEquals(first, dao.getLoop("target").first())
    }
}
