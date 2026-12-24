package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_53_54 = object : Migration(53, 54) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Legacy consent covers text only, including after a peer updates.
        db.execSQL("ALTER TABLE sync_roots ADD COLUMN full INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """CREATE TABLE sync_details (
                root TEXT NOT NULL, localId TEXT NOT NULL, fingerprint TEXT NOT NULL, wire TEXT NOT NULL,
                PRIMARY KEY (root, localId),
                FOREIGN KEY (localId) REFERENCES messages(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )""",
        )
        db.execSQL("CREATE INDEX index_sync_details_localId ON sync_details(localId)")
    }
}
