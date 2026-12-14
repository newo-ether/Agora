package com.newoether.agora.data.repository

import com.newoether.agora.model.ConversationTodo
import com.newoether.agora.model.ConversationPlan
import com.newoether.agora.model.PlanGoal
import com.newoether.agora.model.ConversationTodoItem
import com.newoether.agora.model.RunEffectIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

fun ConversationRepository.observeConversationTodo(id: String): Flow<List<ConversationTodoItem>> =
    chatDao.observeConversationTodo(id).distinctUntilChanged().map { ConversationTodo.decode(it) }

suspend fun ConversationRepository.readConversationTodo(id: String): List<ConversationTodoItem> =
    ConversationTodo.decode(chatDao.getConversationTodo(id))

suspend fun ConversationRepository.updateConversationTodo(
    identity: RunEffectIdentity, items: List<ConversationTodoItem>,
): Boolean = chatDao.updateConversationTodo(
    identity.conversationId, ConversationTodo.encode(items), identity.runId, identity.pass,
    System.currentTimeMillis(),
) == 1

fun ConversationRepository.observeConversationPlan(id: String): Flow<ConversationPlan> =
    chatDao.observeConversationPlan(id).distinctUntilChanged().map {
        ConversationPlan(ConversationTodo.decode(it?.todoJson), PlanGoal.decode(it?.goalJson))
    }

suspend fun ConversationRepository.readConversationGoal(id: String): PlanGoal? =
    PlanGoal.decode(chatDao.getConversationGoal(id))

suspend fun ConversationRepository.updateConversationGoal(
    identity: RunEffectIdentity, goal: PlanGoal?,
): Boolean = chatDao.updateConversationGoal(
    identity.conversationId, goal?.encode(), identity.runId, identity.pass,
    System.currentTimeMillis(),
) == 1
