package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** A conversation has no goal until the first explicit update. */
val MIGRATION_50_51 = object : Migration(50, 51) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Trigger-only upgrades can replay the migration chain on an already current table.
        // Check the schema without reading rows. Room still validates the final column type.
        db.query("PRAGMA table_info(conversations)").use { columns ->
            val name = columns.getColumnIndexOrThrow("name")
            while (columns.moveToNext()) {
                if (columns.getString(name) == "goalJson") return
            }
        }
        db.execSQL("ALTER TABLE conversations ADD COLUMN goalJson TEXT")
    }
}
