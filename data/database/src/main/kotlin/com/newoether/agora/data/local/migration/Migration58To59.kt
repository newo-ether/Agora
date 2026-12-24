package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_58_59 = object : Migration(58, 59) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE sync_draft_clock (
            conversationId TEXT NOT NULL PRIMARY KEY, backupAt INTEGER NOT NULL, sharedAt INTEGER NOT NULL,
            FOREIGN KEY(conversationId) REFERENCES conversations(id) ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE sync_run_hints (
            runId TEXT NOT NULL PRIMARY KEY, root TEXT NOT NULL, token TEXT NOT NULL, bodyBytes INTEGER NOT NULL,
            FOREIGN KEY(runId) REFERENCES runs(id) ON DELETE CASCADE)""")
        installSyncInvalidation(db)
    }
}

fun installSyncInvalidation(db: SupportSQLiteDatabase) {
    // The draft transaction reinstates the previous content stamp after its own write.
    db.execSQL("""CREATE TRIGGER sync_clock_clear AFTER UPDATE OF dataChangedAt ON conversations BEGIN
        DELETE FROM sync_draft_clock WHERE conversationId=NEW.id;
    END""")
    db.execSQL("""CREATE TRIGGER sync_hint_run AFTER UPDATE ON runs BEGIN
        DELETE FROM sync_run_hints WHERE runId IN (OLD.id, NEW.id);
    END""")
    for (op in listOf("INSERT", "UPDATE", "DELETE")) {
        val keys = when (op) {
            "INSERT" -> listOf("NEW")
            "DELETE" -> listOf("OLD")
            else -> listOf("OLD", "NEW")
        }
        val runs = keys.joinToString { "$it.runId" }
        val messages = keys.joinToString { "$it.localId" }
        db.execSQL("""CREATE TRIGGER sync_hint_message_$op AFTER $op ON messages BEGIN
            DELETE FROM sync_run_hints WHERE runId IN ($runs);
        END""")
        db.execSQL("""CREATE TRIGGER sync_hint_detail_$op AFTER $op ON sync_details BEGIN
            DELETE FROM sync_run_hints WHERE runId IN (SELECT runId FROM messages WHERE id IN ($messages));
        END""")
    }
    // Reissuing an identity can affect descendants and tool-round references across Runs.
    for (op in listOf("UPDATE", "DELETE")) {
        db.execSQL("""CREATE TRIGGER sync_hint_identity_$op AFTER $op ON sync_facts BEGIN
            DELETE FROM sync_run_hints WHERE root=OLD.root;
        END""")
    }
}
