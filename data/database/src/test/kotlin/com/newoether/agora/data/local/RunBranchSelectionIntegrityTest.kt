package com.newoether.agora.data.local

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunBranchSelectionIntegrityTest {
    private class Edges(vararg runs: RunBranchEdge) : RunBranchSelectionDao {
        private val byId = runs.associateBy { it.id }
        val reads = mutableListOf<List<String>>()
        override suspend fun getRunBranchEdges(conversationId: String, ids: List<String>): List<RunBranchEdge> {
            assertEquals("owner", conversationId)
            reads.add(ids)
            return ids.mapNotNull(byId::get)
        }
    }

    @Test
    fun retainsOnlyEdgesThatMatchTheDurableRunTree() = runTest {
        val dao = Edges(
            RunBranchEdge("root", null),
            RunBranchEdge("child", "root"),
            RunBranchEdge("grandchild", "child"),
            RunBranchEdge("orphan", "missing-parent"),
            RunBranchEdge("cycle", "cycle"),
        )
        val repaired = dao.retainValidRunEdges(
            "owner", linkedMapOf(
                null to "root",
                "root" to "child",
                "child" to "grandchild",
                "grandchild" to "grandchild",
                "missing-parent" to "orphan",
                "cycle" to "cycle",
            ),
        )

        assertEquals(linkedMapOf(null to "root", "root" to "child", "child" to "grandchild"), repaired)
    }

    @Test
    fun invalidRootSelectionAndMissingChildAreRemoved() = runTest {
        val dao = Edges(RunBranchEdge("root", null), RunBranchEdge("child", "root"))
        val repaired = dao.retainValidRunEdges("owner", linkedMapOf(null to "child", "root" to "missing"))
        assertTrue(repaired.isEmpty())
        assertTrue(dao.retainValidRunEdges("owner", mapOf(null to "missing")).isEmpty())
    }

    @Test
    fun emptySelectionSkipsReadsAndEachEndpointIsReadOnceAcrossPages() = runTest {
        val runs = List(1_002) { RunBranchEdge("r$it", if (it == 0) null else "r${it - 1}") }
        val dao = Edges(*runs.toTypedArray())
        assertTrue(dao.retainValidRunEdges("owner", emptyMap()).isEmpty())
        assertTrue(dao.reads.isEmpty())
        val selections = runs.associate { it.parentRunId to it.id }
        assertEquals(selections, dao.retainValidRunEdges("owner", selections))
        assertEquals(listOf(500, 500, 2), dao.reads.map { it.size })
        assertEquals(runs.map { it.id }, dao.reads.flatten())
    }
}
