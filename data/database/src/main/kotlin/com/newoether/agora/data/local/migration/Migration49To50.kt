package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Optional provider receipt. Leave historical requests unknown without scanning message bodies. */
val MIGRATION_49_50 = object : Migration(49, 50) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Trigger-only upgrades can replay the migration chain on an already current table.
        // Check the schema without reading rows. Room still validates the final column type.
        db.query("PRAGMA table_info(messages)").use { columns ->
            val name = columns.getColumnIndexOrThrow("name")
            while (columns.moveToNext()) {
                if (columns.getString(name) == "responseDetailsJson") return
            }
        }
        db.execSQL("ALTER TABLE messages ADD COLUMN responseDetailsJson TEXT")
    }
}
