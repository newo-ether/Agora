package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_56_57 = object : Migration(56, 57) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sync_details ADD COLUMN mediaSizes TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE sync_facts ADD COLUMN legacyDigest TEXT")
    }
}
