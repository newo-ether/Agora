package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_55_56 = object : Migration(55, 56) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Old deletion timestamps are untrusted. Start measuring on first observation.
        db.execSQL("ALTER TABLE sync_lifecycle ADD COLUMN trashTicks INTEGER")
        db.execSQL("ALTER TABLE sync_lifecycle ADD COLUMN trashElapsed INTEGER")
    }
}
