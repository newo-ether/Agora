package com.newoether.agora.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectedMessageBranchTest {
    private data class Row(val id: String, val parent: String? = null, val order: Long = 1L)

    private fun path(
        rows: List<Row>, selections: Map<String?, String> = emptyMap(),
        order: Comparator<Row> = compareBy(Row::order),
    ) = selectedMessageBranch(rows, selections, order, Row::id, Row::parent)?.map { it.id }

    @Test fun missingSelectionUsesStableLastVisibleChildInTheCallersOrder() {
        val root = Row("root")
        val rows = listOf(root, Row("z", root.id), Row("a", root.id), Row("tool_1", root.id, 2L))
        assertEquals(emptyList<String>(), path(emptyList()))
        assertEquals(listOf("root", "a"), path(rows, mapOf("root" to "removed")))
        assertEquals(listOf("root", "a"), path(rows, mapOf("root" to "tool_1")))
        assertEquals(listOf("root", "z"), path(rows, order = compareBy(Row::order, Row::id)))
        assertEquals(listOf("root", "z"), path(rows, mapOf("root" to "z")))
    }

    @Test fun structuralWalkKeepsProtocolEdgesAndRejectsARepeatedIdentity() {
        val rows = listOf(Row("root"), Row("tool_1", "root"), Row("result_1", "tool_1"), Row("answer", "result_1"))
        assertEquals(rows.map { it.id }, path(rows))
        assertNull(path(rows + Row("root", "answer")))
    }
}
