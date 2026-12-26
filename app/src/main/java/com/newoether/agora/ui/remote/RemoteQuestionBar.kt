package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.newoether.agora.ui.chat.interaction.ConversationInteractionHost
import com.newoether.agora.ui.chat.interaction.ConversationToolsRow
import com.newoether.agora.ui.chat.interaction.UserInteraction
import com.newoether.agora.viewmodel.AskUserController

@Composable
internal fun RemoteConversationTools(
    state: RemoteState,
    vm: RemoteViewModel,
    modifier: Modifier,
    active: Boolean,
    capsuleDisplayMode: String,
    onHeightChanged: (Float) -> Unit,
    onMessageInsetChanged: (Float) -> Unit,
) {
    val owner = state.accessOwner ?: return
    // Presentation follows the stable conversation. Replies still require the captured access binding.
    val conversation = state.sessionKey(state.session?.id ?: return)
    val runtime = state.runtime.takeIf { state.verifiedSessionAccess }
    val children = remember(state.session, state.sessions) { state.agentRows() }
    val family = state.agentFamily(children)
    val ids = remember(children) { children.map { it.id } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle, owner, ids, state.verifiedSessionAccess) {
        if (active && state.verifiedSessionAccess && ids.isNotEmpty()) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.observeAgentStatuses(owner, ids)
        }
    }
    val prompt = runtime?.question?.takeIf {
        state.canReplyToPrompt && it.questions.isNotEmpty()
    }
    key(family?.familyId) {
        val requests = remember(owner, prompt) {
            if (prompt == null) return@remember emptyList()
            prompt.questions.mapIndexed { index, item ->
                val description = buildList {
                    if (item.header.isNotBlank()) add(item.header)
                    add(item.question)
                    item.options.orEmpty().filter { it.description.isNotBlank() }.forEach {
                        add("${it.label} — ${it.description}")
                    }
                }.joinToString("\n\n")
                AskUserController.Request(
                    id = index + 1L, conversationId = conversation, question = description,
                    options = item.options.orEmpty().map { it.label }, allowMultiple = item.allowMultiple,
                    blocking = !prompt.async, setId = 1L, runId = prompt.turnId,
                )
            }
        }
        val busy = state.controlling || state.controlPending
        fun submit(answers: Map<Long, List<String>>) {
            if (!active || prompt == null || busy) return
            vm.answer(owner, prompt.reply(answers))
        }
        val sourceName = remoteSourceName(state.selectedAdapter)
        val deck = remember(prompt, requests, sourceName) {
            when {
                prompt == null || requests.isEmpty() -> emptyList()
                prompt.approval == null -> listOf(UserInteraction.Question(requests))
                prompt.approval in setOf("commandExecution", "fileChange") && prompt.questions.size == 1 -> listOf(UserInteraction.ShellCommand(
                    com.newoether.agora.viewmodel.ShellConfirmationController.PendingShellCommand(
                        id = 1L, server = prompt.questions.single().header.takeIf {
                            it.isNotBlank() && it != prompt.approval
                        } ?: sourceName, summary = approvalSummary(prompt.questions.single().question),
                        deferred = kotlinx.coroutines.CompletableDeferred(), conversationId = conversation,
                        singleUse = true, cancelTurn = prompt.cancelTurn,
                    )
                ))
                else -> emptyList()
            }
        }
        // Preserve the outgoing deck until its exit finishes. A different request
        // must still get fresh drafts even though Remote reuses numeric page IDs.
        var lastRequest by remember(owner) { mutableStateOf<Pair<String, String>?>(null) }
        val request = prompt?.let { it.turnId to it.id } ?: lastRequest
        SideEffect { lastRequest = request }
        ConversationInteractionHost(
            conversationId = conversation,
            interactions = deck,
            questions = if (prompt?.approval == null) requests else emptyList(),
            autoWrapCodeBlocks = true,
            requestKey = request?.let { com.newoether.agora.remote.remoteIdentity(owner, it.first, it.second) },
            responding = busy,
            onSubmitQuestions = { answers ->
                submit(answers.associate { (id, answer) ->
                    id to if (answer.answered) answer.choices + listOfNotNull(answer.text?.takeIf(String::isNotBlank))
                    else emptyList()
                })
            },
            onSkipQuestion = { if (it == requests.firstOrNull()?.id) submit(emptyMap()) },
            onShellDecision = { _, allow, _ ->
                prompt?.let { submit(mapOf(1L to listOf(it.decision(allow)))) }
            },
        ) { waiting, revealKey, expanded, expansion, interaction ->
            ConversationToolsRow(
                conversationId = conversation,
                items = runtime?.plan.orEmpty(),
                goal = runtime?.goal?.takeIf { it.objective.isNotBlank() }?.asConversationGoal(),
                agents = family?.agents.orEmpty(),
                familyId = family?.familyId,
                subagentCapsuleDisplayMode = capsuleDisplayMode,
                onSelect = { id ->
                    val now = vm.state.value
                    if (active && now.accessOwner == owner && id != conversation) {
                        now.agentRows().firstOrNull { now.sessionKey(it.id) == id }?.let(vm::selectSession)
                    }
                },
                hasInteraction = waiting,
                interactionRevealKey = revealKey,
                interactionExpanded = expanded,
                interactionExpansion = expansion,
                interaction = interaction,
                onHeightChanged = onHeightChanged,
                onMessageInsetChanged = onMessageInsetChanged,
                modifier = modifier,
            )
        }
    }
}

private fun approvalSummary(raw: String): String = runCatching {
    val body = org.json.JSONObject(raw)
    body.remove("itemId")
    val command = body.remove("command") as? String
    listOfNotNull(command, body.takeIf { it.length() > 0 }?.toString(2)).joinToString("\n\n").ifBlank { raw }
}.getOrDefault(raw)
