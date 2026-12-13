package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.RemoteViewModel
import com.newoether.agora.ui.chat.interaction.QuestionDrafts
import com.newoether.agora.ui.chat.interaction.UserInteraction
import com.newoether.agora.ui.chat.interaction.UserInteractionBar
import com.newoether.agora.viewmodel.AskUserController

@Composable
internal fun RemoteQuestionBar(state: RemoteState, vm: RemoteViewModel) {
    val owner = state.accessOwner ?: return
    val runtime = state.runtime ?: return
    val prompt = runtime.question ?: return
    if (!state.verifiedSessionAccess || !state.canSend || !runtime.isRunning ||
        runtime.activeTurnId != prompt.turnId || prompt.questions.isEmpty()) return

    key(owner, prompt.id) {
        val requests = remember(prompt) {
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
        var minimized by remember { mutableStateOf(emptySet<String>()) }
        var pages by remember { mutableStateOf(emptyMap<String, String>()) }
        UserInteractionBar(
            conversationId = owner,
            interactions = listOf(UserInteraction.Question(requests)),
            autoWrapCodeBlocks = true,
            onSubmitQuestions = { answers ->
                vm.answer(owner, prompt.reply(answers.associate { (id, answer) ->
                    id to if (answer.answered) answer.choices + listOfNotNull(answer.text?.takeIf(String::isNotBlank))
                    else emptyList()
                }))
            },
            onSkipQuestion = { if (it == requests.first().id) vm.answer(owner, prompt.reply(emptyMap())) },
            onShellDecision = { _, _, _ -> },
            onHeightChanged = {},
            minimizedIn = minimized,
            onMinimizedChange = { id, value -> minimized = if (value) minimized + id else minimized - id },
            drafts = remember { QuestionDrafts() },
            pageIn = pages,
            onPageChange = { id, value -> pages = pages + (id to value) },
            onCardGone = {},
        )
    }
}
