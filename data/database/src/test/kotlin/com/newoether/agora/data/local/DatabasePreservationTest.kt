package com.newoether.agora.data.local

import android.app.Application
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
