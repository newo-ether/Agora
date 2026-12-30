package com.newoether.agora.viewmodel

import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.observeConversationPlan
import com.newoether.agora.data.repository.observeDrawerGeneratingConversationIds
import com.newoether.agora.data.repository.observeParentConversationId
import com.newoether.agora.data.repository.observeSubagents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*

/** Read the same foreground generation and pending requests in the drawer and the open chat. */
internal class PhoneChatActivity(
    val registry: ConversationStateRegistry,
    val shellConfirmation: ShellConfirmationController,
    val askUser: AskUserController,
) {
    fun drawer(conversations: ConversationRepository, executions: ConversationExecutionCoordinator, scope: CoroutineScope) =
        ChatDrawerIndicators(conversations, registry, executions, askUser, shellConfirmation, scope)

    fun selected(
        conversations: ConversationRepository,
        id: StateFlow<String?>,
        loaded: StateFlow<String?>,
        scope: CoroutineScope,
    ) = SelectedChatIndicators(conversations, id, loaded, askUser, shellConfirmation, scope)
}

internal class ChatDrawerIndicators(
    convRepo: ConversationRepository,
    generationRegistry: ConversationStateRegistry,
    conversationExecutionCoordinator: ConversationExecutionCoordinator,
    askUser: AskUserController,
    shellConfirmation: ShellConfirmationController,
    scope: CoroutineScope,
) {
    /** Drawer activity includes each active conversation and the parent of any active Subagent. */
    val generatingConversationIds: StateFlow<Set<String>> = convRepo.observeDrawerGeneratingConversationIds(
        foregroundIds = generationRegistry.activeConversationIds,
        automationIds = conversationExecutionCoordinator.activeAutomationConversationIds,
    ).stateIn(scope, SharingStarted.Eagerly, emptySet())

    internal val drawerInteractions = convRepo.observeDrawerInteractions(
        askUser.requests, shellConfirmation.pendingShellCommand,
    ).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())
}

/** A pending graph alone cannot lift the transition cover until tools agree on the owner. */
internal class SelectedChatIndicators(
    convRepo: ConversationRepository,
    currentConversationId: StateFlow<String?>,
    loaded: StateFlow<String?>,
    askUser: AskUserController,
    shellConfirmation: ShellConfirmationController,
    scope: CoroutineScope,
) {
    internal val currentSubagentFamily = observeSelectedSubagentFamily(
        selectedConversationId = currentConversationId,
        observeParent = convRepo::observeParentConversationId,
        observeSubagents = convRepo::observeSubagents,
    ).stateIn(
        scope,
        SharingStarted.Eagerly,
        SubagentFamilySnapshot(),
    )
    val currentPlan = observeSelectedPlan(
        currentConversationId, convRepo::observeConversationPlan, emptyPlan,
    ).stateIn(scope, SharingStarted.Eagerly, null to emptyPlan)
    // Readiness requires both controllers to have emitted for the selected owner.
    // Grouping questions and building the cards belong to the visible surface.
    private val interactionOwner = combine(
        currentConversationId, askUser.requests, shellConfirmation.pendingShellCommand,
    ) { id, _, _ -> id }.distinctUntilChanged()
    val loadedMessagesConversationId: StateFlow<String?> = observeConversationContentReadiness(
        selectedConversationId = currentConversationId,
        loadedMessagesConversationId = loaded,
        todo = currentPlan.map { (id, plan) -> id to plan.todos },
        family = currentSubagentFamily,
        interactionOwner = interactionOwner,
    ).stateIn(scope, SharingStarted.Eagerly, null)
}
