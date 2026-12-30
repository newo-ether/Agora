package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import com.newoether.agora.viewmodel.ConversationComposerController
import com.newoether.agora.viewmodel.ConversationComposerSnapshot
import com.newoether.agora.viewmodel.ConversationComposerSubmissionController
import com.newoether.agora.viewmodel.ConversationComposerSubmissionSnapshot
import com.newoether.agora.viewmodel.QueuedSend
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One visible draft. Callbacks retain its owner even when the page changes during I/O. */
internal class ComposerDraft(
    val ownerId: String,
    val controller: ConversationComposerController,
    val submissions: ConversationComposerSubmissionController,
    val snapshot: ConversationComposerSnapshot,
    val dialogs: ChatComposerState,
) {
    @Composable
    fun observeSubmission(): ConversationComposerSubmissionSnapshot {
        val owner = ownerId
        val controller = submissions
        val state = remember(controller, owner) { controller.observeState(owner) }
        DisposableEffect(controller, owner) {
            onDispose { controller.releaseState(owner) }
        }
        return state.collectAsState().value
    }

    fun submit(field: TextFieldState) {
        submissions.submit(ownerId, field.text.toString(), snapshot.attachments.map { it.localId })
    }

    suspend fun remove(id: String) = editComposerAttachments(ownerId, controller, submissions) {
        controller.remove(ownerId, id)
    }

    suspend fun retry(id: String) = editComposerAttachments(ownerId, controller, submissions) {
        controller.retry(ownerId, id)
    }
}

/** Picker and clipboard callbacks retain the target and controllers, never a draft snapshot. */
internal suspend fun editComposerAttachments(
    owner: String,
    controller: ConversationComposerController,
    submissions: ConversationComposerSubmissionController,
    action: suspend () -> Unit,
) {
    if (submissions.isFrozen(owner)) return
    controller.load(owner)
    try {
        if (!submissions.isFrozen(owner)) action()
    } finally {
        withContext(NonCancellable) { controller.release(owner) }
    }
}

/** Both the ordinary and live voice attachment rows open the same viewers. */
internal class ComposerPreviews(
    val media: (List<String>, Int) -> Unit,
    val file: (String, String) -> Unit,
    val pdf: (List<String>, Int) -> Unit,
    val pdfSelection: Set<Int>,
    val togglePage: ((Int) -> Unit)?,
    val initializeSelection: ((Set<Int>) -> Unit)?,
    val previewPage: ((List<String>, Int) -> Unit)?,
    val fullScreenUrls: List<String>?,
) {
    fun selectAllPages(totalPages: Int, selected: Boolean) {
        val toggle = togglePage ?: return
        for (index in 0 until totalPages) {
            if ((index in pdfSelection) != selected) toggle(index)
        }
    }
}

internal class ComposerEditor(
    val field: TextFieldState,
    val focus: FocusRequester,
    val onFocusChanged: (Boolean) -> Unit,
    val expanded: Boolean,
    val animating: Boolean,
    private val setExpanded: (Boolean) -> Unit,
) {
    fun expand() = setExpanded(true)
    fun collapse() = setExpanded(false)
}

internal enum class ComposerAction { NONE, CANCEL_WAIT, STOP, SEND, DRAIN, VOICE }

internal class ComposerRun(
    val loading: Boolean,
    val switching: Boolean,
    val stopping: Boolean,
    val queued: List<QueuedSend>,
    val removeQueued: (String) -> Unit,
    val sendQueued: () -> Unit,
    val stop: () -> Unit,
) {
    fun canCompact(conversationId: String?) = conversationId != null && !loading && !switching && !stopping

    fun canSubmit(loaded: Boolean, modelReady: Boolean, submission: ConversationComposerSubmissionSnapshot) =
        loaded && modelReady && !switching && !stopping && !submission.isFrozen

    fun action(
        empty: Boolean,
        loaded: Boolean,
        modelReady: Boolean,
        submission: ConversationComposerSubmissionSnapshot,
        voiceAvailable: Boolean,
        voiceConnecting: Boolean,
    ): ComposerAction = when {
        voiceConnecting || switching || stopping -> ComposerAction.NONE
        submission.isWaiting -> ComposerAction.CANCEL_WAIT
        submission.isFrozen -> ComposerAction.NONE
        empty && loading -> ComposerAction.STOP
        !modelReady -> ComposerAction.NONE
        !empty -> if (loaded) ComposerAction.SEND else ComposerAction.NONE
        queued.isNotEmpty() -> ComposerAction.DRAIN
        loaded && voiceAvailable -> ComposerAction.VOICE
        else -> ComposerAction.NONE
    }
}
