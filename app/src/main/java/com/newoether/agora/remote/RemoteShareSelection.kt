package com.newoether.agora.remote

import com.newoether.agora.model.isContextCompact
import com.newoether.agora.viewmodel.ConversationShareDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val RemoteState.canRenameCurrent get() = verifiedSessionAccess && !isDraft &&
    controls.messageActions && capabilities.rename && !controlling && !controlPending && !settingsPending && !isStopping

internal val RemoteState.canShareCurrent get() = verifiedSessionAccess && !isDraft &&
    controls.messageActions && capabilities.history && hydrationEnabled && messageGroups.isNotEmpty() &&
    runtime?.status in setOf("idle", "ready") && !controlling && !controlPending && !isStopping

/** Freeze exactly the visible, selected groups. Paging cannot silently extend the selection. */
internal class RemoteShareSelection(source: RemoteState, ids: Set<String>) {
    private val access = requireNotNull(source.accessOwner)
    private val payload = requireNotNull(source.payloadOwner)
    private val title = requireNotNull(source.session).displayTitle("")
    private val originalGroups = source.messageGroups
    private val targets = originalGroups.filter { it.stub.id in ids }.associate { it.stub.id to it.revision }
    init {
        require(source.canShareCurrent && ids.isNotEmpty() && targets.keys == ids)
    }

    fun matches(current: RemoteState): Boolean {
        if (current.accessOwner != access || current.payloadOwner != payload || !current.canShareCurrent) return false
        // The immutable topology normally survives every batch and unrelated status update.
        if (current.messageGroups === originalGroups) return true
        val expected = targets.iterator()
        for (group in current.messageGroups) {
            if (group.stub.id !in targets) continue
            if (!expected.hasNext()) return false
            val (id, revision) = expected.next()
            if (group.stub.id != id || group.revision != revision) return false
        }
        return !expected.hasNext()
    }

    suspend fun text(vm: RemoteViewModel): String {
        check(matches(vm.state.value))
        val document = ConversationShareDocument(title)
        // Use the normal scoped loader, retaining only one batch of message bodies at a time.
        for (group in targets.keys.chunked(32)) {
            val rows = vm.searchMessages(payload, group)
            check(rows.map { it.id } == group && matches(vm.state.value))
            withContext(Dispatchers.Default) {
                for (row in rows) {
                    if (!row.isContextCompact()) {
                        document.append(row.participant, row.text, row.segments, row.attachmentMeta, row.images.size)
                    }
                }
            }
        }
        check(document.hasContent)
        val result = withContext(Dispatchers.Default) { document.render() }
        check(matches(vm.state.value))
        return result
    }
}
