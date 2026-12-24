package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_57_58 = object : Migration(57, 58) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE sync_members (
            root TEXT NOT NULL, member TEXT NOT NULL, conversationId TEXT NOT NULL, plan TEXT NOT NULL,
            PRIMARY KEY(root, member), FOREIGN KEY(conversationId) REFERENCES conversations(id)
            ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE UNIQUE INDEX index_sync_members_conversationId_root ON sync_members(conversationId, root)")
    }
}
