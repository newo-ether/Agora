package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Leave old summaries untouched. Reconcile the current plan at the next new user boundary. */
val MIGRATION_51_52 = object : Migration(51, 52) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Trigger-only upgrades can replay the migration chain on an already current table.
        // Check the schema without reading rows. Room still validates the final column type.
        db.query("PRAGMA table_info(messages)").use { columns ->
            val name = columns.getColumnIndexOrThrow("name")
            while (columns.moveToNext()) {
                if (columns.getString(name) == "planSnapshotJson") return
            }
        }
        db.execSQL("ALTER TABLE messages ADD COLUMN planSnapshotJson TEXT")
    }
}
