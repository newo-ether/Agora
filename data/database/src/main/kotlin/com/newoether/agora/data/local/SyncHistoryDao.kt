package com.newoether.agora.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant

// A null association is a permanent barrier. Never cascade-delete a root on local deletion.
@Entity(
    tableName = "sync_roots",
    foreignKeys = [ForeignKey(
        entity = ChatEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.SET_NULL,
    )],
    indices = [Index(value = ["conversationId"], unique = true), Index(value = ["pair"])],
)
data class SyncRoot(
    @PrimaryKey val root: String,
    val pair: String,
    val conversationId: String?,
)

// Facts are immutable. In particular a local branch disappearing must not let a replay insert
// it again. Keep the commitment even if the original Run or message has disappeared.
@Entity(
    tableName = "sync_facts",
    primaryKeys = ["root", "kind", "wireId"],
    indices = [Index(value = ["root", "kind", "localId"], unique = true)],
)
data class SyncFact(
    val root: String,
    val kind: String,
    val wireId: String,
    val localId: String,
    val digest: String,
)

// Read only eligible fields. Thoughts, usage details and serialized provider data can be large.
data class SyncMessageRow(
    val id: String,
    val parentId: String?,
    val runId: String,
    val runSequence: Long,
    val participant: Participant,
    val status: MessageStatus,
    val timestamp: Long,
    val text: String,
    val modelName: String?,
    val toolCallJson: String?,
)

@Dao
interface SyncHistoryDao {
    @Query("SELECT * FROM sync_roots WHERE pair = :pair AND conversationId IS NOT NULL ORDER BY root")
    suspend fun active(pair: String): List<SyncRoot>

    @Query("SELECT count(*) FROM sync_roots WHERE pair = :pair AND conversationId IS NOT NULL")
    suspend fun activeCount(pair: String): Int

    @Query("SELECT * FROM sync_roots WHERE root = :root")
    suspend fun binding(root: String): SyncRoot?

    @Query("SELECT * FROM sync_roots WHERE conversationId = :id")
    suspend fun local(id: String): SyncRoot?

    @Insert
    suspend fun bind(row: SyncRoot)

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE pair = :pair AND conversationId = :id")
    suspend fun retire(pair: String, id: String)

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE pair = :pair AND conversationId IS NOT NULL")
    suspend fun retirePair(pair: String)

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE conversationId IS NOT NULL")
    suspend fun retireOrphanedBindings()

    @Query("SELECT * FROM sync_facts WHERE root = :root")
    suspend fun facts(root: String): List<SyncFact>

    @Insert
    suspend fun remember(facts: List<SyncFact>)

    @Query("SELECT count(*) FROM runs WHERE conversationId = :id")
    suspend fun runCount(id: String): Int

    @Query("SELECT count(*) FROM messages WHERE conversationId = :id")
    suspend fun messageCount(id: String): Int

    @Query("""
        SELECT coalesce(sum(length(cast(text AS BLOB)) + coalesce(length(cast(modelName AS BLOB)), 0)), 0)
        FROM messages WHERE conversationId = :id
    """)
    suspend fun payloadSize(id: String): Long

    @Query("""
        SELECT count(*) FROM messages WHERE conversationId = :id AND
        (images NOT IN ('', '[]') OR attachmentMeta IS NOT NULL OR sourceJson IS NOT NULL)
    """)
    suspend fun unsupportedCount(id: String): Int

    @Query("SELECT coalesce(sum(length(cast(toolCallJson AS BLOB))), 0) FROM messages WHERE conversationId = :id")
    suspend fun segmentBytes(id: String): Long

    @Query("""
        SELECT id, parentId, runId, runSequence, participant, status, timestamp, text, modelName, toolCallJson
        FROM messages WHERE conversationId = :id ORDER BY id
    """)
    suspend fun messages(id: String): List<SyncMessageRow>
}
