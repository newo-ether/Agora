package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.newoether.agora.ui.chat.interaction.ConversationInteractionHost
import com.newoether.agora.ui.chat.interaction.ConversationToolsRow
import com.newoether.agora.ui.chat.interaction.QuestionSubmission
import com.newoether.agora.ui.chat.interaction.UserInteraction
import com.newoether.agora.viewmodel.AskUserController

@Composable
internal fun RemoteConversationTools(
    state: RemoteState,
    vm: RemoteViewModel,
    modifier: Modifier,
    onHeightChanged: (Float) -> Unit,
    onMessageInsetChanged: (Float) -> Unit,
) {
    val owner = state.accessOwner ?: return
    val runtime = state.runtime ?: return
    if (!state.verifiedSessionAccess) return
    val prompt = runtime.question?.takeIf {
        state.canSend && runtime.isRunning && runtime.activeTurnId == it.turnId && it.questions.isNotEmpty()
    }
    key(owner) {
        val requests = remember(prompt) {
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
                    id = index + 1L, conversationId = owner, question = description,
                    options = item.options.orEmpty().map { it.label }, allowMultiple = false,
                    blocking = true, setId = 1L, runId = prompt.turnId,
                )
            }
        }
        val busy = state.controlling || state.controlPending
        var submission by remember(prompt?.turnId, prompt?.id) { mutableStateOf<QuestionSubmission?>(null) }
        LaunchedEffect(busy, submission) {
            if (!busy) submission = null
        }
        fun submit(action: QuestionSubmission, answers: Map<Long, List<String>>) {
            if (prompt == null || busy || submission != null) return
            submission = action
            vm.answer(owner, prompt.reply(answers))
        }
        ConversationInteractionHost(
            conversationId = owner,
            interactions = if (requests.isEmpty()) emptyList() else listOf(UserInteraction.Question(requests)),
            questions = requests,
            autoWrapCodeBlocks = true,
            requestKey = prompt?.id,
            submission = submission,
            onSubmitQuestions = { answers ->
                submit(QuestionSubmission.SEND, answers.associate { (id, answer) ->
                    id to if (answer.answered) answer.choices + listOfNotNull(answer.text?.takeIf(String::isNotBlank))
                    else emptyList()
                })
            },
            onSkipQuestion = { if (it == requests.firstOrNull()?.id) submit(QuestionSubmission.SKIP, emptyMap()) },
            onShellDecision = { _, _, _ -> },
        ) { waiting, revealKey, expanded, expansion, interaction ->
            ConversationToolsRow(
                conversationId = owner,
                items = runtime.plan,
                goal = runtime.goal?.takeIf { it.objective.isNotBlank() }?.asConversationGoal(),
                agents = emptyList(),
                onSelect = {},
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
