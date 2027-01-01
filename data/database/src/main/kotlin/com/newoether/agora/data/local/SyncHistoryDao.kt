package com.newoether.agora.data.local

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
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
    @ColumnInfo(defaultValue = "0") val full: Boolean = false,
)

// Retain the exact authenticated JSON on re-export across runtimes. Removing the message
// also drops the payload. ID-only barriers remain in sync_facts.
@Entity(
    tableName = "sync_details",
    primaryKeys = ["root", "localId"],
    foreignKeys = [ForeignKey(
        entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["localId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["localId"])],
)
data class SyncDetail(
    val root: String,
    val localId: String,
    val fingerprint: String,
    val wire: String,
    // Lengths for the ordered distinct media references in wire. A missing legacy size is -1.
    @ColumnInfo(defaultValue = "''") val mediaSizes: String = "",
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
    // Earlier verified text commitment only. A retired message must reject unrelated versions.
    val legacyDigest: String? = null,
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
    val images: List<String>,
    val attachmentMeta: String?,
    val thoughts: String?,
    val thoughtTitle: String?,
    val thoughtTimeMs: Long?,
    val tokenCount: Int,
    val consumedAtPass: Int?,
    val inputTokenCount: Int? = null,
    val cachedInputTokenCount: Int? = null,
    val cacheWriteInputTokenCount: Int? = null,
    val uncachedInputTokenCount: Int? = null,
    val outputTokenCount: Int? = null,
    val reasoningTokenCount: Int? = null,
    val generationDurationMs: Long? = null,
    val planSnapshotJson: String? = null,
)

data class SyncFrozenPlan(val id: String, val planSnapshotJson: String?)

data class SyncRunBytes(val runId: String, val payload: Long, val extras: Long, val segments: Long)

data class SyncRowKey(
    val id: String, val runId: String, val parentId: String?, val runSequence: Long,
    val participant: Participant, val status: MessageStatus, val timestamp: Long,
)

data class ShareStamp(val conversationId: String, val root: String, val full: Boolean, val dataChangedAt: Long)

@Entity(
    tableName = "sync_members", primaryKeys = ["root", "member"],
    foreignKeys = [ForeignKey(entity = ChatEntity::class, parentColumns = ["id"],
        childColumns = ["conversationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["conversationId", "root"], unique = true)],
)
data class SyncMembership(val root: String, val member: String, val conversationId: String, val plan: String)

data class AnswerBinding(val root: String, val wireId: String, val localId: String, val runId: String)

private const val ANSWER_BINDING = """
    SELECT f.root,f.wireId,f.localId,m.runId FROM sync_facts f
    JOIN messages m ON m.id=f.localId JOIN sync_roots r ON r.root=f.root
    WHERE f.kind='message' AND r.pair=:pair AND r.full=1 AND r.conversationId IS NOT NULL
    AND NOT EXISTS (
        SELECT 1 FROM sync_removed d WHERE d.root=f.root AND d.wireId=f.wireId)
"""

@Dao
interface SyncHistoryDao : SyncLifecycleDao {
    @Query("SELECT * FROM sync_proofs WHERE pair=:pair AND root=:root")
    suspend fun proof(pair: String, root: String): SyncProof?

    @Upsert
    suspend fun arm(proof: SyncProof)

    @Query("""UPDATE sync_proofs SET headers=:headers WHERE root=:root AND pair=:pair AND fence=:fence
        AND EXISTS (SELECT 1 FROM sync_members WHERE root=:root AND member=:root)""")
    suspend fun seal(pair: String, root: String, fence: String, headers: String): Int

    @Query("SELECT text FROM messages WHERE id=:id AND participant='MODEL'")
    suspend fun answerText(id: String): String?

    @Query("SELECT attachmentMeta FROM messages WHERE id=:id AND participant='USER'")
    suspend fun userVideoMeta(id: String): String?

    @Query(ANSWER_BINDING + " AND m.participant='USER' AND f.root=:root AND f.wireId=:wire")
    suspend fun videoByWire(pair: String, root: String, wire: String): AnswerBinding?

    @Query(ANSWER_BINDING + """ AND m.participant='MODEL' AND f.localId=:id AND f.root IN (
        SELECT root FROM sync_roots WHERE conversationId=(SELECT conversationId FROM messages WHERE id=:id)
        UNION SELECT root FROM sync_members WHERE conversationId=(SELECT conversationId FROM messages WHERE id=:id))""")
    suspend fun answerByLocal(pair: String, id: String): AnswerBinding?

    @Query(ANSWER_BINDING + " AND m.participant='MODEL' AND f.root=:root AND f.wireId=:wire")
    suspend fun answerByWire(pair: String, root: String, wire: String): AnswerBinding?

    @Query("SELECT * FROM sync_members WHERE root = :root")
    suspend fun members(root: String): List<SyncMembership>

    @Upsert
    suspend fun saveMember(value: SyncMembership)

    @Query("UPDATE conversations SET todoJson=:todo, goalJson=:goal, dataChangedAt=max(dataChangedAt+1,:now) WHERE id=:id")
    suspend fun applyPlan(id: String, todo: String?, goal: String?, now: Long): Int

    // A detached full tree keeps an owner link but no active grant. Both foreign keys
    // disappear with the native conversation. The retired root itself remains a barrier.
    @Query("""SELECT m.* FROM sync_members m JOIN sync_roots r USING(root)
        WHERE r.conversationId IS NULL AND m.member=m.root AND r.full=1
        AND (:id IS NULL OR m.conversationId=:id)""")
    suspend fun detached(id: String? = null): List<SyncMembership>

    @Query("""SELECT r.* FROM sync_roots r WHERE r.full=1 AND r.pair=:pair
        AND (r.conversationId IS NOT NULL OR EXISTS
            (SELECT 1 FROM sync_members m WHERE m.root=r.root AND m.member=m.root))""")
    suspend fun renewalCandidates(pair: String): List<SyncRoot>

    @Query("UPDATE sync_members SET root=:next,member=CASE WHEN member=:old THEN :next ELSE member END WHERE root=:old")
    suspend fun moveMembers(old: String, next: String)

    @Query("UPDATE sync_facts SET root=:next WHERE root=:old")
    suspend fun moveFacts(old: String, next: String)

    @Query("UPDATE sync_removed SET root=:next WHERE root=:old")
    suspend fun moveRemoved(old: String, next: String)

    @Query("UPDATE sync_details SET root=:next WHERE root=:old")
    suspend fun moveDetails(old: String, next: String)

    @Query("DELETE FROM sync_members WHERE root IN (SELECT root FROM sync_roots WHERE conversationId IS NULL) AND root NOT IN (SELECT root FROM sync_members WHERE member=root)")
    suspend fun purgeRetiredMembers()

    @Query(FAMILY_STAMP + "pair = :pair" + FAMILY_REVISION +
        "s.pair = :pair AND $VISIBLE_ALIASED_CONVERSATION ORDER BY s.root")
    fun watchShares(pair: String): kotlinx.coroutines.flow.Flow<List<ShareStamp>>

    @Query("SELECT * FROM sync_run_hints WHERE root=:root")
    suspend fun hints(root: String): List<SyncRunHint>

    @Upsert
    suspend fun saveHints(hints: List<SyncRunHint>)

    @Query("SELECT * FROM sync_roots WHERE pair = :pair AND conversationId IS NOT NULL " +
        "AND root NOT IN (SELECT root FROM sync_lifecycle WHERE mode NOT IN ('active','paused')) ORDER BY root")
    suspend fun active(pair: String): List<SyncRoot>

    @Query("UPDATE sync_roots SET full = 1 WHERE pair = :pair AND conversationId IS NOT NULL AND full = 0")
    suspend fun includeSharedHistory(pair: String): Int

    // Single authorization snapshot for outbound inventory and each media chunk.
    // Legacy bindings may have no lifecycle row. Empty roots only accept inbound recovery.
    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM sync_roots r LEFT JOIN sync_lifecycle s ON s.root = r.root
            WHERE r.root = :root AND r.pair = :pair AND r.conversationId IS NOT NULL
                AND (s.root IS NULL OR (s.pair = :pair AND s.mode IN ('active', 'reopening')))
        )
    """)
    suspend fun canSendRoot(pair: String, root: String): Boolean

    @Query("SELECT * FROM sync_roots WHERE root = :root")
    suspend fun binding(root: String): SyncRoot?

    @Query("SELECT * FROM sync_roots WHERE conversationId = :id")
    suspend fun local(id: String): SyncRoot?

    @Insert
    suspend fun bind(row: SyncRoot)

    @Query("UPDATE sync_roots SET full = 1 WHERE root = :root AND conversationId IS NOT NULL")
    suspend fun upgrade(root: String): Int

    @Query("SELECT * FROM sync_details WHERE root = :root")
    suspend fun details(root: String): List<SyncDetail>

    @Upsert
    suspend fun rememberDetails(details: List<SyncDetail>)

    @Query("DELETE FROM sync_details WHERE root IN (SELECT root FROM sync_roots WHERE conversationId IS NULL) AND root NOT IN (SELECT root FROM sync_members WHERE member=root)")
    suspend fun purgeRetiredDetails()

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE pair = :pair AND conversationId = :id")
    suspend fun retire(pair: String, id: String)

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE pair = :pair AND conversationId IS NOT NULL")
    suspend fun retirePair(pair: String)

    @Query("UPDATE sync_roots SET conversationId = NULL WHERE conversationId IS NOT NULL")
    suspend fun retireOrphanedBindings()

    // The sole credential was explicitly forgotten. Keep permanent sync_roots barriers and
    // empty placeholders, but release the retained local graphs from the visibility filter.
    @Query("DELETE FROM sync_lifecycle WHERE mode IN ('active','paused','trash','recovery','removed','reopening')")
    suspend fun detachLostIdentityState()

    @Query("SELECT * FROM sync_facts WHERE root = :root")
    suspend fun facts(root: String): List<SyncFact>

    @Query("SELECT * FROM sync_facts WHERE root=:root AND kind='run'")
    suspend fun runFacts(root: String): List<SyncFact>

    @Query("SELECT * FROM sync_facts WHERE root=:root AND kind='message' AND localId IN (:ids)")
    suspend fun messageFacts(root: String, ids: List<String>): List<SyncFact>

    // Free the local key for a new immutable revision without losing the old wire barrier.
    @Query("UPDATE sync_facts SET localId = 'retired:' || wireId WHERE root = :root AND wireId IN (:ids)")
    suspend fun detachFacts(root: String, ids: List<String>)

    @Query("""UPDATE sync_facts SET localId = :localId
        WHERE root = :root AND wireId = :wireId AND localId = 'retired:' || wireId""")
    suspend fun rebindRevision(root: String, wireId: String, localId: String): Int

    @Query("DELETE FROM sync_details WHERE root = :root AND localId IN (:ids)")
    suspend fun clearDetails(root: String, ids: List<String>)

    @Insert
    suspend fun remember(facts: List<SyncFact>)

    @Query("""
        UPDATE sync_facts SET
            legacyDigest = CASE WHEN digest = :digest THEN legacyDigest ELSE coalesce(legacyDigest, digest) END,
            digest = :digest
        WHERE root = :root AND wireId = :wireId AND kind = 'message'
    """)
    suspend fun upgradeTraceDigest(root: String, wireId: String, digest: String): Int

    @Query("SELECT count(*) FROM runs WHERE conversationId = :id")
    suspend fun runCount(id: String): Int

    @Query("SELECT count(*) FROM messages WHERE conversationId = :id")
    suspend fun messageCount(id: String): Int

    @Query("""
        SELECT runId, sum(length(cast(text AS BLOB)) + coalesce(length(cast(modelName AS BLOB)), 0)) AS payload,
            sum(length(cast(images AS BLOB)) + coalesce(length(cast(attachmentMeta AS BLOB)), 0) +
                coalesce(length(cast(thoughts AS BLOB)), 0) + coalesce(length(cast(thoughtTitle AS BLOB)), 0)) AS extras,
            coalesce(sum(length(cast(toolCallJson AS BLOB))), 0) AS segments
        FROM messages WHERE conversationId = :id AND runId IN (:runs) GROUP BY runId
    """)
    suspend fun runBytes(id: String, runs: List<String>): List<SyncRunBytes>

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
        SELECT coalesce(sum(length(cast(images AS BLOB)) +
            coalesce(length(cast(attachmentMeta AS BLOB)), 0) +
            coalesce(length(cast(thoughts AS BLOB)), 0) +
            coalesce(length(cast(thoughtTitle AS BLOB)), 0)), 0)
        FROM messages WHERE conversationId = :id
    """)
    suspend fun extraBytes(id: String): Long

    // Media discovery needs paths and tool images, never the text or thought payload.
    @Query("""
        SELECT id, parentId, runId, runSequence, participant, status, timestamp, '' AS text, modelName,
            toolCallJson, images, attachmentMeta, NULL AS thoughts, NULL AS thoughtTitle, thoughtTimeMs,
            tokenCount, consumedAtPass, inputTokenCount, cachedInputTokenCount, cacheWriteInputTokenCount,
            uncachedInputTokenCount, outputTokenCount, reasoningTokenCount, generationDurationMs, NULL AS planSnapshotJson
        FROM messages WHERE conversationId = :id AND id IN (:ids)
            AND (images NOT IN ('', '[]') OR attachmentMeta IS NOT NULL OR toolCallJson IS NOT NULL)
    """)
    suspend fun mediaRows(id: String, ids: List<String>): List<SyncMessageRow>

    @Query("""SELECT id, runId, parentId, runSequence, participant, status, timestamp
        FROM messages WHERE conversationId = :id ORDER BY id""")
    suspend fun rowKeys(id: String): List<SyncRowKey>

    @Query("""SELECT id, runId, parentId, runSequence, participant, status, timestamp
        FROM messages WHERE conversationId = :id AND runId IN (:runs) ORDER BY id""")
    suspend fun keysForRuns(id: String, runs: List<String>): List<SyncRowKey>

    @Query("SELECT id, planSnapshotJson FROM messages WHERE id IN (:ids)")
    suspend fun frozenPlans(ids: List<String>): List<SyncFrozenPlan>

    @Query("SELECT * FROM sync_details WHERE root = :root AND localId IN (:ids)")
    suspend fun pageDetails(root: String, ids: List<String>): List<SyncDetail>

    @Query("""
        SELECT id, parentId, runId, runSequence, participant, status, timestamp, text, modelName, toolCallJson,
               images, attachmentMeta, thoughts, thoughtTitle, thoughtTimeMs, tokenCount, consumedAtPass,
               inputTokenCount, cachedInputTokenCount, cacheWriteInputTokenCount, uncachedInputTokenCount,
               outputTokenCount, reasoningTokenCount, generationDurationMs, planSnapshotJson
        FROM messages WHERE conversationId = :id AND id IN (:ids) ORDER BY id
    """)
    suspend fun pageRows(id: String, ids: List<String>): List<SyncMessageRow>

    @Query("""
        SELECT id, parentId, runId, runSequence, participant, status, timestamp, text, modelName, toolCallJson,
               images, attachmentMeta, thoughts, thoughtTitle, thoughtTimeMs, tokenCount, consumedAtPass,
               inputTokenCount, cachedInputTokenCount, cacheWriteInputTokenCount, uncachedInputTokenCount,
               outputTokenCount, reasoningTokenCount, generationDurationMs, planSnapshotJson
        FROM messages WHERE conversationId = :id ORDER BY id
    """)
    suspend fun messages(id: String): List<SyncMessageRow>
}
