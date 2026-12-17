package com.newoether.agora.model.sync

import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HistoryReplicaTest {
    private fun id(n: Int) = n.toString(16).padStart(64, '0')
    private val root = id(900)
    private fun digest(body: String) = MessageDigest.getInstance("SHA-256")
        .digest(body.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun node(row: JsonArray) = HistoryNode(
        id(row[0].jsonPrimitive.int),
        if (row[1] == JsonNull) null else id(row[1].jsonPrimitive.int),
        digest(row[2].jsonPrimitive.content),
    )

    @Test
    fun sharedGraphVectors() {
        val json = checkNotNull(javaClass.getResourceAsStream("/sync-graph-v1.json"))
            .bufferedReader().use { it.readText() }
        val cases = Json.parseToJsonElement(json).jsonArray
        assertEquals(12, cases.size)
        for (item in cases) {
            val case = item.jsonObject
            val name = case.getValue("name").jsonPrimitive.content
            fun ids(key: String) = case.getValue(key).jsonArray.map { id(it.jsonPrimitive.int) }
            val nodes = case.getValue("nodes").jsonArray.map { node(it.jsonArray) }
            val byId = nodes.associateBy { it.id }
            val expected = HistoryProjection(
                ids("visible").map(byId::getValue),
                ids("hidden").map(byId::getValue),
                ids("pending"),
                ids("quarantined"),
            )
            val parts = nodes.map { HistoryReplica(root, listOf(it)) } +
                HistoryReplica(root, removedBranches = ids("removed")) +
                HistoryReplica(root, closed = case.getValue("closed").jsonPrimitive.boolean)
            val empty = HistoryReplica(root)
            repeat(24) { seed ->
                val order = parts.shuffled(Random(seed))
                val left = order.take(order.size / 2).fold(empty, HistoryReplica::merge)
                val right = order.drop(order.size / 2).fold(empty, HistoryReplica::merge)
                val joined = left.merge(right)
                assertEquals(name, expected, joined.project())
                assertEquals(name, expected, right.merge(left).merge(joined).project())
                assertEquals(name, expected, order.foldRight(empty, HistoryReplica::merge).project())
            }
        }
    }

    @Test
    fun pendingChildBecomesVisibleOnlyAfterParentArrives() {
        val child = HistoryNode(id(2), id(1), id(4))
        val parent = HistoryNode(id(1), null, id(3))
        val waiting = HistoryReplica(root, listOf(child))
        val complete = waiting.merge(HistoryReplica(root, listOf(parent)))
        assertEquals(listOf(parent, child), complete.project().visible)
        assertEquals(listOf(child.id), waiting.project().pending)
    }

    @Test
    fun rejectInvalidIdsAndOtherIncarnations() {
        assertThrows(IllegalArgumentException::class.java) { HistoryReplica(root).merge(HistoryReplica(id(0))) }
        assertThrows(IllegalArgumentException::class.java) { HistoryNode("A".repeat(64), null, root) }
        assertThrows(IllegalArgumentException::class.java) { HistoryNode(root, "", root) }
        assertThrows(IllegalArgumentException::class.java) { HistoryNode(root, null, "x") }
        assertThrows(IllegalArgumentException::class.java) { HistoryReplica(root, removedBranches = listOf("")) }
    }

    @Test
    fun deepHistoryIsIterative() {
        val chain = (1..20000).map { HistoryNode(id(it), if (it == 1) null else id(it - 1), id(0)) }
        val view = HistoryReplica(root, chain.reversed(), listOf(id(10001))).project()
        assertEquals(chain.take(10000), view.visible)
        assertEquals(chain.drop(10000), view.hidden)
    }
}
