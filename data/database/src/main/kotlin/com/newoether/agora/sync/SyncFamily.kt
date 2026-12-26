package com.newoether.agora.sync

import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.SyncMembership
import com.newoether.agora.model.PlanSnapshot
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMember
import com.newoether.agora.model.sync.SyncRun
import java.util.UUID

internal suspend fun ChatDatabase.family(id: String): List<ChatEntity> {
    val dao = chatDao()
    val result = mutableListOf(checkNotNull(syncHistoryDao().retained(id)))
    val depths = mutableMapOf(id to 0)
    var index = 0
    while (index < result.size) {
        val parent = result[index++]
        for (child in dao.getSubagentIds(parent.id)) {
            val depth = depths.getValue(parent.id) + 1
            require(depth <= 16 && result.size < 256 && depths.put(child, depth) == null)
            val row = checkNotNull(dao.getConversation(child))
            require(row.origin == "subagent" && row.parentConversationId == parent.id && row.taskId == null)
            result.add(row)
        }
    }
    return result
}

internal fun SyncChat.owners(): Map<String, String> {
    if (members.isEmpty()) return runs.associate { it.id to root }
    require(full && members.size <= 256)
    val byId = members.associateBy { it.id }
    require(byId.size == members.size && byId[root]?.parent == null && root in byId)
    val owners = mutableMapOf<String, String>()
    for (m in members) {
        require(validId(m.id) && m.title.toByteArray().size <= 4096)
        var cursor = m
        var hops = 0
        while (cursor.id != root) {
            require(++hops <= 16)
            cursor = requireNotNull(byId[cursor.parent])
        }
        for (id in m.runs) require(owners.put(id, m.id) == null)
        SyncPlan.read(m.plan)
    }
    require(owners.size == runs.size && root in owners.values)
    for (run in runs) {
        require(run.id !in byId && run.id in owners)
        require(run.parentId == null || owners[run.parentId] == owners[run.id])
    }
    val byMessage = messages.associate { it.id to owners.getValue(it.runId) }
    for (row in messages) {
        require(row.id !in byId && (row.parentId == null || byMessage[row.parentId] == byMessage[row.id]))
        row.checkedLinks().calls.forEach { require(byMessage[it] == byMessage[row.id]) }
    }
    return owners
}

internal fun SyncChat.checkSnapshots(verifiedRuns: Set<String> = emptySet()) {
    val byMessage = messages.associateBy { it.id }
    require(full || snapshots.isEmpty())
    for ((key, value) in snapshots) {
        val row = requireNotNull(byMessage[key])
        if (row.runId in verifiedRuns) continue
        val kind = row.checkedLinks().kind
        require(kind == "compact" || row.role == 0 && kind == null)
        require(value.toByteArray().size <= 1_000_000)
        PlanSnapshot.decode(value)
    }
}

internal class SyncFamily(private val db: ChatDatabase) {
    private val sync = db.syncHistoryDao()
    private val dao = db.chatDao()

    suspend fun capture(root: String, family: List<ChatEntity>, parts: List<SyncChat>): List<SyncMember> {
        val saved = sync.members(root).associateBy { it.conversationId }
        val ids = mutableMapOf(family.first().id to root)
        val members = family.zip(parts).map { (chat, part) ->
            val before = saved[chat.id]
            val member = ids.getOrPut(chat.id) { before?.member ?: freshId() }
            val plan = (before?.plan?.let(SyncPlan::read) ?: SyncPlan.empty).observe(chat.todoJson, chat.goalJson)
            val next = SyncMembership(root, member, chat.id, plan.encode())
            if (before != next) sync.saveMember(next)
            SyncMember(member, chat.parentConversationId?.let(ids::getValue), chat.title, part.runs.map(SyncRun::id), next.plan)
        }
        require(saved.keys.all { it in ids })
        return if (members.size == 1 && members.single().plan == SyncPlan.empty.encode()) emptyList()
            else members.sortedBy { it.id }
    }

    // Use local IDs for navigation only. Never create a runnable completion outbox.
    suspend fun merge(chat: SyncChat, before: SyncChat?, id: String, changed: () -> Unit): Map<String, String> {
        val owners = chat.owners()
        val existing = before?.owners().orEmpty()
        require(owners.all { (run, member) -> existing[run]?.let { it == member } != false })
        val saved = sync.members(chat.root).associateBy { it.member }
        val ids = mutableMapOf(chat.root to id)
        for (m in parentFirst(chat.members, SyncMember::id, SyncMember::parent)) {
            val old = saved[m.id]
            val local = ids.getOrPut(m.id) { old?.conversationId ?: UUID.randomUUID().toString() }
            val parent = m.parent?.let(ids::getValue)
            if (old == null && parent != null) {
                require(dao.getConversation(local) == null)
                dao.upsertConversation(ChatEntity(id = local, title = m.title, origin = "subagent",
                    parentConversationId = parent, dataChangedAt = System.currentTimeMillis()))
                changed()
            }
            val current = checkNotNull(dao.getConversation(local))
            require(current.parentConversationId == parent)
            val plan = (old?.plan?.let(SyncPlan::read) ?: SyncPlan.empty).merge(SyncPlan.read(m.plan))
            val next = SyncMembership(chat.root, m.id, local, plan.encode())
            if (old != next) {
                sync.saveMember(next)
                check(sync.applyPlan(local, plan.todo.firstOrNull()?.value, plan.goal.firstOrNull()?.value,
                    System.currentTimeMillis()) == 1)
                changed()
            }
        }
        return owners.mapValues { ids.getValue(it.value) }
    }
}
