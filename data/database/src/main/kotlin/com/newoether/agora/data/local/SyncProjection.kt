package com.newoether.agora.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

// Only the draft writer can carry a prior shared revision across a backup-only write.
@Entity(tableName = "sync_draft_clock", foreignKeys = [ForeignKey(
    entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["conversationId"],
    onDelete = ForeignKey.CASCADE,
)])
data class SyncDraftClock(@PrimaryKey val conversationId: String, val backupAt: Long, val sharedAt: Long)

// Only a matching transaction fence can publish an acknowledged pair of inventory headers.
@Entity(tableName = "sync_proofs")
data class SyncProof(@PrimaryKey val root: String, val pair: String, val fence: String, val headers: String = "")

// A projection token is private to the local DB. It is never a receipt or a wire identity.
@Entity(tableName = "sync_run_hints", foreignKeys = [ForeignKey(
    entity = RunEntity::class, parentColumns = ["id"], childColumns = ["runId"],
    onDelete = ForeignKey.CASCADE,
)])
data class SyncRunHint(@PrimaryKey val runId: String, val root: String, val token: String, val bodyBytes: Long)

internal const val FAMILY_STAMP = """
    WITH RECURSIVE family(grantRoot, ownerId) AS (
        SELECT root, conversationId FROM sync_roots WHERE conversationId IS NOT NULL AND """
internal const val FAMILY_REVISION = """
        UNION
        SELECT family.grantRoot, child.id FROM family JOIN conversations child
            ON child.parentConversationId = family.ownerId WHERE child.origin = 'subagent'
    )
    SELECT c.id AS conversationId, s.root, s.full,
        (SELECT sum(coalesce(clock.sharedAt, owner.dataChangedAt)) FROM family
         JOIN conversations owner ON owner.id = family.ownerId
         LEFT JOIN sync_draft_clock clock ON clock.conversationId = owner.id AND clock.backupAt = owner.dataChangedAt
         WHERE family.grantRoot = s.root) AS dataChangedAt
    FROM sync_roots s JOIN conversations c ON c.id = s.conversationId
    WHERE """
