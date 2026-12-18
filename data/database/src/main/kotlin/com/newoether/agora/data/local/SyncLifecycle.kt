package com.newoether.agora.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

// A closed root outlives its local conversation. Restrict every lookup to the authenticated pair.
// Hidden rows retain the old local ID for observers of a deletion; stale IDs never confer a grant.
@Entity(tableName = "sync_lifecycle", indices = [Index("pair"), Index("conversationId")])
data class SyncLifecycle(
    @PrimaryKey val root: String,
    val pair: String,
    val conversationId: String?,
    val mode: String,
    val wire: String?,
    val manualTitle: String? = null,
    val pinChanged: Boolean = false,
    val trashTicks: Long? = null,
    val trashElapsed: Long? = null,
)

@Entity(tableName = "sync_removed", primaryKeys = ["root", "wireId"])
data class SyncRemoval(val root: String, val wireId: String)

data class SyncLabels(val title: String, val isPinned: Boolean)

private const val HIDDEN_MODES = "('trash','recovery','removed','reopening','empty')"
internal const val VISIBLE_CONVERSATION =
    "NOT EXISTS (SELECT 1 FROM sync_lifecycle s WHERE s.conversationId = conversations.id AND s.mode IN $HIDDEN_MODES)"
internal const val VISIBLE_ALIASED_CONVERSATION =
    "NOT EXISTS (SELECT 1 FROM sync_lifecycle hidden WHERE hidden.conversationId = c.id AND hidden.mode IN $HIDDEN_MODES)"

interface SyncLifecycleDao {
    @Query("""SELECT EXISTS(SELECT 1 FROM sync_lifecycle s JOIN conversations c ON c.id = s.conversationId
        WHERE s.pair = :pair AND s.mode IN ('trash','recovery'))""")
    suspend fun hasRetainedTrash(pair: String): Boolean

    @Query("DELETE FROM sync_lifecycle WHERE pair = :pair AND mode NOT IN ('trash','recovery','purged')")
    suspend fun forgetState(pair: String)

    @Query("SELECT * FROM sync_lifecycle WHERE root = :root")
    suspend fun state(root: String): SyncLifecycle?

    @Query("SELECT root FROM sync_lifecycle WHERE pair = :pair AND mode = :mode ORDER BY root")
    suspend fun roots(pair: String, mode: String): List<String>

    @Query("SELECT root FROM sync_lifecycle WHERE pair = :pair AND mode NOT IN ('active','paused') ORDER BY root")
    suspend fun detachedRoots(pair: String): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM sync_lifecycle WHERE conversationId = :id AND mode NOT IN ('active','paused'))")
    suspend fun isHidden(id: String): Boolean

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun retained(id: String): ChatEntity?

    @Query("SELECT title, isPinned FROM conversations WHERE id = :id")
    suspend fun labels(id: String): SyncLabels?

    @Query("SELECT EXISTS(SELECT 1 FROM loops WHERE conversationId = :id AND active = 1)")
    suspend fun hasLiveLoop(id: String): Boolean

    @Query("SELECT substr(text,1,500) FROM messages WHERE conversationId = :id AND text != '' ORDER BY timestamp LIMIT 4")
    suspend fun preview(id: String): List<String>

    @Query("SELECT s.conversationId, s.root, s.full, c.dataChangedAt FROM sync_roots s " +
        "JOIN conversations c ON c.id = s.conversationId WHERE s.root = :root")
    suspend fun stamp(root: String): ShareStamp?

    @Upsert
    suspend fun saveState(row: SyncLifecycle)

    @Query("DELETE FROM sync_lifecycle WHERE root = :root")
    suspend fun clearState(root: String)

    @Query("DELETE FROM sync_facts WHERE root = :root")
    suspend fun clearFacts(root: String)

    @Query("DELETE FROM sync_roots WHERE root = :root AND conversationId IS NULL")
    suspend fun resetEviction(root: String): Int

    @Query("SELECT wireId FROM sync_removed WHERE root = :root ORDER BY wireId")
    suspend fun removed(root: String): List<String>

    @Query("DELETE FROM sync_removed WHERE root = :root")
    suspend fun clearRemoved(root: String)

    @Query("UPDATE conversations SET title = :title, isPinned = :pin, dataChangedAt = MAX(dataChangedAt+1,:at) WHERE id = :id")
    suspend fun applyLabels(id: String, title: String, pin: Boolean, at: Long)

    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY timestamp, runSequence, id")
    suspend fun graphMessages(id: String): List<MessageEntity>
}

interface SyncEditDao {
    @Query("""UPDATE sync_lifecycle SET mode = 'empty' WHERE conversationId = :id AND mode = 'active'
        AND NOT EXISTS(SELECT 1 FROM messages WHERE conversationId = :id)""")
    suspend fun hideEmptyShare(id: String)

    @Query("""INSERT OR IGNORE INTO sync_lifecycle(root,pair,conversationId,mode,wire,manualTitle,pinChanged)
        SELECT root,pair,conversationId,'active',NULL,NULL,0 FROM sync_roots WHERE conversationId = :id""")
    suspend fun ensureSharedState(id: String)

    @Query("UPDATE sync_lifecycle SET manualTitle = :title WHERE conversationId = :id AND mode IN ('active','paused')")
    suspend fun markManualTitle(id: String, title: String)

    @Query("UPDATE sync_lifecycle SET pinChanged = 1 WHERE conversationId = :id AND mode IN ('active','paused')")
    suspend fun markPinChanged(id: String)

    // Capture only explicit branch deletions. Editing a generation also retires its IDs but
    // must never tell the peer to remove the original branch.
    @Query("""INSERT OR IGNORE INTO sync_removed(root,wireId)
        SELECT f.root,f.wireId FROM sync_facts f JOIN sync_roots s ON f.root = s.root
        WHERE s.conversationId = :id AND f.kind = 'message' AND f.localId IN (:ids)""")
    suspend fun markRemoved(id: String, ids: List<String>)
}
