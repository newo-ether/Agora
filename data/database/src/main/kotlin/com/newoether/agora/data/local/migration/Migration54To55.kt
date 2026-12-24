package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_54_55 = object : Migration(54, 55) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sync_lifecycle (
                root TEXT NOT NULL PRIMARY KEY, pair TEXT NOT NULL, conversationId TEXT,
                mode TEXT NOT NULL, wire TEXT, manualTitle TEXT, pinChanged INTEGER NOT NULL
            )""",
        )
        db.execSQL("CREATE INDEX index_sync_lifecycle_pair ON sync_lifecycle(pair)")
        db.execSQL("CREATE INDEX index_sync_lifecycle_conversationId ON sync_lifecycle(conversationId)")
        db.execSQL("CREATE TABLE sync_removed(root TEXT NOT NULL,wireId TEXT NOT NULL,PRIMARY KEY(root,wireId))")
    }
}
