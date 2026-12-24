package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// New metadata only. Existing history stays local until explicit enrollment.
val MIGRATION_52_53 = object : Migration(52, 53) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sync_roots (
                root TEXT NOT NULL PRIMARY KEY, pair TEXT NOT NULL, conversationId TEXT,
                FOREIGN KEY (conversationId) REFERENCES conversations(id) ON UPDATE NO ACTION ON DELETE SET NULL
            )""",
        )
        db.execSQL("CREATE UNIQUE INDEX index_sync_roots_conversationId ON sync_roots(conversationId)")
        db.execSQL("CREATE INDEX index_sync_roots_pair ON sync_roots(pair)")
        db.execSQL(
            """CREATE TABLE sync_facts (
                root TEXT NOT NULL, kind TEXT NOT NULL, wireId TEXT NOT NULL,
                localId TEXT NOT NULL, digest TEXT NOT NULL, PRIMARY KEY (root, kind, wireId)
            )""",
        )
        db.execSQL("CREATE UNIQUE INDEX index_sync_facts_root_kind_localId ON sync_facts(root, kind, localId)")
    }
}
