package com.newoether.agora.remote

import com.newoether.agora.model.ConversationTodoItem

/** Display data only. Never retain a runtime, access grant, prompt or selectable session here. */
internal data class RemoteToolPreview(
    val plan: List<ConversationTodoItem>,
    val goal: RemoteGoal?,
    val agents: List<RemoteChildAgent>?,
)

internal data class RemotePresentation(
    val model: String? = null,
    private val previews: Map<String, RemoteToolPreview> = emptyMap(),
) {
    fun tools(state: RemoteState): RemoteToolPreview? = key(state)?.let(previews::get)

    fun observe(state: RemoteState, runtime: RemoteRuntime?, agents: List<RemoteChildAgent>?): RemotePresentation {
        val next = copy(model = runtime?.model ?: model)
        val key = key(state.copy(failure = null)) ?: return next
        val previous = previews[key]
        val preview = RemoteToolPreview(
            plan = runtime?.plan ?: previous?.plan.orEmpty(),
            goal = if (runtime != null) runtime.goal else previous?.goal,
            agents = agents ?: previous?.agents,
        )
        if (previous == preview) return next
        val updated = LinkedHashMap(previews)
        updated.remove(key)
        if (preview.plan.isNotEmpty() || preview.goal != null || !preview.agents.isNullOrEmpty()) {
            updated[key] = preview
            if (updated.size > 8) updated.remove(updated.keys.first())
        }
        return next.copy(previews = updated)
    }

    private fun key(state: RemoteState): String? {
        val session = state.session ?: return null
        if (state.deviceId == null || state.isDraft || !state.verifiedSessionAccess ||
            state.selectedAdapter.state == "unavailable" || state.failure != null) return null
        return remoteIdentity(state.deviceId, state.selectedAdapter.id, state.selectedAdapter.nativeScopeId,
            session.id, state.canonicalOwner(session))
    }
}
