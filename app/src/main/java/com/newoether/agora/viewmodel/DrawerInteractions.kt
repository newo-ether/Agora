package com.newoether.agora.viewmodel

import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.observeParentConversationId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal enum class DrawerInteraction { Question, Approval }

/** Pending children surface on their visible parent without loading conversation payloads. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun ConversationRepository.observeDrawerInteractions(
    questions: Flow<List<AskUserController.Request>>,
    shell: Flow<ShellConfirmationController.PendingShellCommand?>,
): Flow<Map<String?, DrawerInteraction>> = combine(questions, shell) { requests, approval ->
    buildMap<String?, DrawerInteraction> {
        requests.forEach { put(it.conversationId, DrawerInteraction.Question) }
        approval?.let { put(it.conversationId, DrawerInteraction.Approval) }
    }
}.distinctUntilChanged().flatMapLatest { kinds ->
    val ids = kinds.keys.filterNotNull()
    if (ids.isEmpty()) flowOf(kinds)
    else combine(ids.map { id -> observeParentConversationId(id).map { id to it } }) { parents ->
        kinds.toMutableMap().apply {
            parents.forEach { (id, parent) ->
                if (parent != null && get(parent) != DrawerInteraction.Approval) put(parent, kinds.getValue(id))
            }
        }.toMap()
    }
}.distinctUntilChanged()

internal fun Map<String?, DrawerInteraction>.drawerInteraction(id: String): DrawerInteraction? =
    if (this[id] == DrawerInteraction.Approval || this[null] == DrawerInteraction.Approval) DrawerInteraction.Approval
    else this[id] ?: this[null]
