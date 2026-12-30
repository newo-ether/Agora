package com.newoether.agora.ui.chat.interaction

import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.viewmodel.AskUserController

/** Request drafts, fold and page state stay outside the shared scrolling presentation. */
@Composable
internal fun ChatUserInteractionBarHost(
    questionsController: AskUserController,
    confirmation: com.newoether.agora.viewmodel.ShellConfirmationController,
    conversationId: String?,
    autoWrapCodeBlocks: Boolean,
    content: @Composable (Boolean, Any?, Boolean, Float, @Composable (
        Modifier, (Float) -> Unit, (Float) -> Unit, Boolean, Boolean, (String?, Boolean) -> Unit,
    ) -> Unit) -> Unit,
) {
    val questions by questionsController.requests.collectAsState()
    val shellCommand by confirmation.pendingShellCommand.collectAsState()
    val interactions = remember(questions, shellCommand, conversationId) {
        userInteractions(conversationId, questions, shellCommand)
    }
    DisposableEffect(conversationId) {
        AppForegroundTracker.setPresentedConversation(conversationId)
        onDispose { AppForegroundTracker.setPresentedConversation(null) }
    }
    ConversationInteractionHost(
        conversationId, interactions, questions, autoWrapCodeBlocks,
        onSubmitQuestions = { answers -> questionsController.submitAll(answers) },
        onSkipQuestion = { id -> questionsController.dismiss(id) },
        onShellDecision = { id, allow, alwaysAllowServer ->
            confirmation.resolve(id, allow, alwaysAllowServer)
        },
        content = content,
    )
}

@Composable
internal fun ConversationInteractionHost(
    conversationId: String?,
    interactions: List<UserInteraction>,
    questions: List<AskUserController.Request>,
    autoWrapCodeBlocks: Boolean,
    onSubmitQuestions: (List<Pair<Long, AskUserController.Answer>>) -> Unit,
    onSkipQuestion: (Long) -> Unit,
    onShellDecision: (Long, Boolean, Boolean) -> Unit,
    responding: Boolean = false,
    requestKey: String? = null,
    content: @Composable (Boolean, Any?, Boolean, Float, @Composable (
        Modifier, (Float) -> Unit, (Float) -> Unit, Boolean, Boolean, (String?, Boolean) -> Unit,
    ) -> Unit) -> Unit,
) {
    var submission by remember(conversationId, requestKey) { mutableStateOf<InteractionSubmission?>(null) }
    val pending = submission
    // The reply is dispatched immediately. Even a synchronous removal must let the
    // selected label finish crossfading before the bar starts its normal exit.
    LaunchedEffect(pending) {
        if (pending != null) {
            pending.progress.animateTo(1f, tween(150))
            pending.loaded = true
        }
    }
    val displayed = if (pending != null && !pending.loaded) pending.deck else interactions
    LaunchedEffect(pending, pending?.loaded, responding, interactions) {
        if (pending != null && pending.loaded && interactions.isNotEmpty()) {
            if (pending.deck == interactions) {
                if (responding) return@LaunchedEffect
                // The request is still actionable after the reply failed.
                pending.progress.animateTo(0f, tween(150))
            }
            submission = null
        }
    }
    var minimizedIn by rememberSaveable(requestKey, saver = MinimizedSaver) { mutableStateOf(emptySet<String>()) }
    val minimizedKey = conversationId.orEmpty()
    val drafts = rememberSaveable(requestKey, saver = QuestionDrafts.Saver) { QuestionDrafts() }
    drafts.retainOnly(questions)
    var pageIn by rememberSaveable(requestKey, saver = PageSaver) { mutableStateOf(emptyMap<String, String>()) }
    var observedOwner by remember { mutableStateOf(conversationId) }
    var seenRequests by remember { mutableStateOf(emptySet<Pair<String?, String>>()) }
    var revealSerial by remember { mutableLongStateOf(0L) }
    var revealEvent by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val visibleRequests = buildSet {
        interactions.forEach { interaction ->
            when (interaction) {
                is UserInteraction.Question -> interaction.requests.forEach { request ->
                    add(request.conversationId to "question:$requestKey:${request.id}")
                }
                is UserInteraction.ShellCommand -> {
                    add(interaction.pending.conversationId to interaction.key)
                }
            }
        }
    }
    SideEffect {
        if (observedOwner != conversationId) {
            // Reopening pending requests is navigation, not a new arrival.
            observedOwner = conversationId
            revealEvent = null
        } else if (visibleRequests.any { it !in seenRequests }) {
            revealSerial++
            revealEvent = minimizedKey to revealSerial
        }
        seenRequests = visibleRequests
    }
    var expansionProgress by remember { mutableFloatStateOf(0f) }
    val interactionRevealKey = revealEvent.takeIf {
        observedOwner == conversationId && it?.first == minimizedKey
    }
    content(displayed.isNotEmpty(), interactionRevealKey,
        displayed.isNotEmpty() && minimizedKey !in minimizedIn, expansionProgress) {
            modifier, onHeightChanged, onMessageInsetChanged, appearanceReady, animateEntry, onTransitionChanged ->
        UserInteractionBar(
            conversationId = minimizedKey,
            interactions = displayed,
            minimizedIn = minimizedIn,
            onMinimizedChange = { owner, folded ->
                minimizedIn = if (folded) minimizedIn + owner else minimizedIn - owner
                if (!folded) {
                    revealSerial++
                    revealEvent = owner to revealSerial
                }
            },
            autoWrapCodeBlocks = autoWrapCodeBlocks,
            drafts = drafts,
            pageIn = pageIn,
            onPageChange = { owner, key -> pageIn = pageIn + (owner to key) },
            onCardGone = { owner ->
                if (owner == minimizedKey && interactions.isEmpty()) {
                    submission = null
                    minimizedIn = minimizedIn - owner
                    pageIn = pageIn - owner
                }
            },
            onSubmitQuestions = onSubmitQuestions,
            onSkipQuestion = onSkipQuestion,
            onShellDecision = onShellDecision,
            submission = submission,
            beginSubmission = { action ->
                if (responding || submission != null || interactions.isEmpty()) false
                else {
                    submission = InteractionSubmission(action, interactions)
                    true
                }
            },
            onHeightChanged = onHeightChanged,
            onMessageInsetChanged = onMessageInsetChanged,
            modifier = modifier,
            inSharedRow = true,
            appearanceReady = appearanceReady,
            animateEntry = animateEntry,
            onTransitionChanged = onTransitionChanged,
            onExpansionChanged = { expansionProgress = it },
        )
    }
}

private val PageSaver = listSaver<androidx.compose.runtime.MutableState<Map<String, String>>, String>(
    save = { state -> state.value.flatMap { (owner, key) -> listOf(owner, key) } },
    restore = { saved -> mutableStateOf(saved.chunked(2).associate { (owner, key) -> owner to key }) },
)

private val MinimizedSaver = listSaver<androidx.compose.runtime.MutableState<Set<String>>, String>(
    save = { it.value.toList() },
    restore = { mutableStateOf(it.toSet()) },
)
