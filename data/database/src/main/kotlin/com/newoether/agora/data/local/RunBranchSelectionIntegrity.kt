package com.newoether.agora.data.local

import androidx.room.Query
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class RunBranchEdge(val id: String, val parentRunId: String?)

interface RunBranchSelectionDao {
    // Both owner values are TEXT. Unary + prevents SQLite from scanning the owner index
    // for every page of selected ids, while still excluding foreign rows in SQL.
    @Query("SELECT id, parentRunId FROM runs WHERE id IN (:ids) AND +conversationId = :conversationId")
    suspend fun getRunBranchEdges(conversationId: String, ids: List<String>): List<RunBranchEdge>
}

/** Validate only referenced endpoints inside the caller's recovery or maintenance transaction. */
internal suspend fun RunBranchSelectionDao.retainValidRunEdges(
    conversationId: String,
    selections: Map<String?, String>,
): Map<String?, String> {
    if (selections.isEmpty()) return emptyMap()
    val endpoints = buildSet {
        selections.keys.filterNotNullTo(this)
        addAll(selections.values)
    }
    val parents = HashMap<String, String?>()
    for (ids in endpoints.asSequence().chunked(500)) {
        currentCoroutineContext().ensureActive()
        for (row in getRunBranchEdges(conversationId, ids)) parents[row.id] = row.parentRunId
    }
    return selections.filterTo(linkedMapOf()) { (parent, child) ->
        child in parents && parents[child] == parent &&
            (parent == null || parent != child && parent in parents)
    }
}
