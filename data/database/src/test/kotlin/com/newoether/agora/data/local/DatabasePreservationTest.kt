package com.newoether.agora.data.local

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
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
class DatabasePreservationTest {
    @Test
    fun contendingWriterAndFailedExecSqlPreserveCommittedRows() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = ChatDatabase.build(context)
        try {
            val dao = db.chatDao()
            dao.upsertConversation(ChatEntity("target", "before", lastUpdated = 1))
            SQLiteDatabase.openDatabase(
                context.getDatabasePath(ChatDatabase.DB_NAME).path,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
            ).use { second ->
                second.rawQuery("PRAGMA busy_timeout=0", null).use { it.moveToFirst() }
                db.withTransaction {
                    dao.upsertConversation(ChatEntity("target", "committed", lastUpdated = 2))
                    assertThrows(SQLiteDatabaseLockedException::class.java) {
                        second.execSQL("UPDATE conversations SET title='contender' WHERE id='target'")
                    }
                }
            }
            try {
                db.withTransaction {
                    dao.upsertConversation(ChatEntity("target", "uncommitted", lastUpdated = 3))
                    db.openHelper.writableDatabase.execSQL("UPDATE missing_fixture_table SET value=1")
                }
                fail("An invalid SQL statement must abort its transaction")
            } catch (_: SQLiteException) {
                assertEquals("committed", dao.getConversation("target")?.title)
            }
        } finally {
            db.close()
        }
        val reopened = ChatDatabase.build(context)
        try {
            assertEquals("committed", reopened.chatDao().getConversation("target")?.title)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun corruptHeaderSurvivesRepeatedPreflightAndRoomBuild() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val path = context.getDatabasePath(ChatDatabase.DB_NAME)
        path.parentFile!!.mkdirs()
        val bad = ByteArray(8192) { 77 }
        path.writeBytes(bad)
        repeat(2) {
            assertTrue(ChatDatabase.inspectCompatibility(context) is DatabaseCompatibility.Unreadable)
            assertTrue(runCatching { ChatDatabase.build(context).close() }.isFailure)
            assertArrayEquals(bad, path.readBytes())
        }
    }

    @Test
    fun corruptionAtHelperOpenCannotReachTheDefaultDeletionHandler() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val path = context.getDatabasePath(ChatDatabase.DB_NAME)
        path.parentFile!!.mkdirs()
        val bad = ByteArray(8192) { 66 }
        path.writeBytes(bad)
        val helper = androidx.room.Room.databaseBuilder(context, ChatDatabase::class.java, ChatDatabase.DB_NAME)
            .openHelperFactory(PreservingOpenHelperFactory).build()
        try {
            assertTrue(runCatching { helper.openHelper.writableDatabase }.isFailure)
            assertArrayEquals(bad, path.readBytes())
        } finally { helper.close() }
    }

    @Test
    fun healthyDatabaseReopensWithSchemaAndData() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = ChatDatabase.build(context)
        try {
            db.openHelper.writableDatabase.execSQL("CREATE TABLE local_test(value INTEGER)")
            db.openHelper.writableDatabase.execSQL("INSERT INTO local_test VALUES(7)")
        } finally { db.close() }
        val reopened = ChatDatabase.build(context)
        try {
            reopened.openHelper.readableDatabase.query("SELECT value FROM local_test").use {
                assertTrue(it.moveToFirst())
                assertEquals(7, it.getInt(0))
            }
        } finally { reopened.close() }
    }
}
