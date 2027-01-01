package com.newoether.agora.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_59_60 = object : Migration(59, 60) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE sync_proofs (
            root TEXT NOT NULL PRIMARY KEY, pair TEXT NOT NULL, fence TEXT NOT NULL, headers TEXT NOT NULL)""")
        installSyncProofs(db)
    }
}

private val byRoot = listOf("sync_roots", "sync_members", "sync_details", "sync_facts", "sync_removed", "sync_lifecycle")
private val byOwner = listOf("conversations", "messages", "runs")
private val operations = listOf("INSERT", "UPDATE", "DELETE")

// Room schema validation does not cover triggers. A partial restore must lose its proofs.
fun verifySyncProofTriggers(db: SupportSQLiteDatabase) {
    val installed = db.query("SELECT name FROM sqlite_master WHERE type='trigger' AND name GLOB 'proof_*'").use {
        buildSet { while (it.moveToNext()) add(it.getString(0)) }
    }
    if ((byRoot + byOwner).all { table -> operations.all { "proof_${table}_$it" in installed } }) return
    db.execSQL("DELETE FROM sync_proofs")
    installSyncProofs(db)
}

// A fence covers the complete family, including new children which have no membership row yet.
// Do not scan message history on writes. Membership has an index starting with conversationId.
fun installSyncProofs(db: SupportSQLiteDatabase) {
    for (op in operations) {
        val rows = when (op) {
            "INSERT" -> listOf("NEW")
            "DELETE" -> listOf("OLD")
            else -> listOf("OLD", "NEW")
        }
        fun trigger(table: String, roots: String, changed: String = "") {
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS proof_${table}_$op AFTER $op ON $table $changed BEGIN
                DELETE FROM sync_proofs WHERE root IN ($roots);
            END""")
        }
        for (table in byRoot) {
            val whenChanged = if (op == "UPDATE" && table == "sync_lifecycle")
                "WHEN OLD.root IS NOT NEW.root OR OLD.pair IS NOT NEW.pair OR OLD.conversationId IS NOT NEW.conversationId " +
                    "OR OLD.mode IS NOT NEW.mode OR OLD.wire IS NOT NEW.wire" else ""
            trigger(table, rows.joinToString { "$it.root" }, whenChanged)
        }
        for (table in byOwner) {
            val owners = rows.joinToString {
                if (table == "conversations") "$it.id,$it.parentConversationId" else "$it.conversationId"
            }
            trigger(table, "SELECT root FROM sync_members WHERE conversationId IN ($owners)")
        }
    }
}
