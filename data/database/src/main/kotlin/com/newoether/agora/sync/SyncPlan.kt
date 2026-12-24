package com.newoether.agora.sync

import com.newoether.agora.model.ConversationTodo
import com.newoether.agora.model.PlanGoal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// a and d count Android and Desktop writes. Retain concurrent heads until
// a subsequent replacement has observed both. Null value is a causal clear.
@Serializable
internal data class SyncPlan(val todo: List<Head>, val goal: List<Head>) {
    @Serializable
    data class Head(val a: Long, val d: Long, val value: String?)

    fun encode() = Json.encodeToString(this)

    fun merge(other: SyncPlan) = SyncPlan(union(todo, other.todo, false), union(goal, other.goal, true))

    private fun union(local: List<Head>, remote: List<Head>, isGoal: Boolean): List<Head> {
        require(remote.size <= 2)
        val heads = (local + remote).distinct()
        for (h in heads) {
            require(h.a in 0..9007199254740991L && h.d in 0..9007199254740991L && h.a + h.d > 0)
            require(heads.none { it != h && it.a == h.a && it.d == h.d })
            if (isGoal) PlanGoal.decode(h.value) else ConversationTodo.decode(h.value)
        }
        return heads.filter { h -> heads.none { it != h && it.a >= h.a && it.d >= h.d } }
            .sortedByDescending { it.d }.also { require(it.size <= 2) }
    }

    private fun observe(heads: List<Head>, value: String?, force: Boolean): List<Head> {
        if (!force && heads.firstOrNull()?.value == value) return heads
        return listOf(Head((heads.maxOfOrNull { it.a } ?: 0) + 1, heads.maxOfOrNull { it.d } ?: 0, value))
    }

    fun observe(todos: String?, objective: String?, writeGoal: Boolean? = null) =
        SyncPlan(observe(todo, todos, writeGoal == false), observe(goal, objective, writeGoal == true))

    companion object {
        val empty = SyncPlan(emptyList(), emptyList())
        fun read(raw: String) = empty.merge(Json.decodeFromString<SyncPlan>(raw))
    }
}
