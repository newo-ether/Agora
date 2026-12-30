package com.newoether.agora.ui.chat.bottombar

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.newoether.agora.ui.theme.chatCompactWidth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val CHAT_BOTTOM_BAR_OUTER_RADIUS = 28.dp
internal val CHAT_BOTTOM_BAR_OUTER_SHAPE = RoundedCornerShape(CHAT_BOTTOM_BAR_OUTER_RADIUS)
// Non-expanded bar geometry, measured from the bar's outer edge.
// The controls capsule and the send button share one height and sit 10 dp from the start/end and
// bottom edges. They are not concentric with the outer corners: the owner chose larger controls.
// Narrow windows (see CHAT_COMPACT_WIDTH_DP) shrink both to 44 dp.
internal val COMPOSER_CONTROL_HEIGHT
    @Composable get() = if (chatCompactWidth) 44.dp else 48.dp
internal val COMPOSER_CONTROLS_INSET = 10.dp
// The expand icon sits 18 dp from the top and end edges. The expand button's circle is a fade to
// transparent, so only its 20 dp icon is placed, not the circle.
internal val COMPOSER_CORNER_CONTENT_INSET = 18.dp
// The input text starts 18 dp from the start edge and 16 dp from the top, and ends 22 dp above the
// controls.
internal val COMPOSER_TEXT_START_INSET = 18.dp
// Narrow windows (see CHAT_COMPACT_WIDTH_DP) tighten both to 13 dp and 18 dp.
internal val COMPOSER_TEXT_TOP_INSET
    @Composable get() = if (chatCompactWidth) 13.dp else 16.dp
internal val COMPOSER_TEXT_CONTROLS_GAP
    @Composable get() = if (chatCompactWidth) 18.dp else 22.dp
internal val COMPOSER_EXPAND_BUTTON_SIZE = 40.dp
internal val COMPOSER_EXPAND_ICON_SIZE = 20.dp
// The host padding the status rows, attachment previews and expanded collapse button share.
internal val COMPOSER_HOST_SIDE_PADDING = 4.dp
internal val COMPOSER_HOST_TOP_PADDING = 8.dp

@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ChatBottomBar(
    draft: ComposerDraft,
    previews: ComposerPreviews,
    editor: ComposerEditor,
    run: ComposerRun,
    ingress: ComposerAttachmentIngress,
    voiceChatEntry: ComposerVoiceChatEntry,
    settings: ComposerSettingsEditor,
    canCompact: Boolean,
    isCompacting: Boolean,
    onModelSelect: (String) -> Unit,
    openDialog: (ComposerDialog) -> Unit,
    contextMeter: @Composable (Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    BackHandler(enabled = editor.expanded, onBack = editor::collapse)
    val submission = draft.observeSubmission()
    val scope = rememberCoroutineScope()
    val clipboard = rememberComposerClipboard(draft, ingress)
    val thinkingSheet = rememberSaveable(settings.capability.supportsEffort) { mutableStateOf(false) }
    val tierSheet = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings.serviceTier.available) {
        if (!settings.serviceTier.available) tierSheet.value = false
    }
    val snapshot = draft.snapshot
    val delivery = if (snapshot.attachments.isEmpty()) null else rememberDeliveryOwner(draft.ownerId, draft.controller)
    val ready = delivery == null || delivery.policy?.let { policy ->
        snapshot.attachments.none(policy::conflict)
    } == true
    val modelReady = settings.models.valid && ready
    val voiceCanSend = run.canSubmit(snapshot.loaded, modelReady, submission)
    val voice = rememberComposerVoice(
        draft.ownerId, snapshot.loaded && !run.switching && !submission.isFrozen,
        editor.field, snapshot.attachments, voiceCanSend,
    ) { draft.submit(editor.field) }
    ChatComposerLayout(
        textFieldState = editor.field,
        focusRequester = editor.focus,
        onInputFocusChanged = editor.onFocusChanged,
        isExpanded = editor.expanded,
        isExpandAnimating = editor.animating,
        onExpand = editor::expand,
        onCollapse = editor::collapse,
        inputModifier = Modifier.contentReceiver(clipboard),
        statusContent = {
            ComposerStatusColumn(
                queuedSends = run.queued,
                onRemoveQueuedSend = run.removeQueued,
                modifier = Modifier.zIndex(0f),
            )
        },
        attachmentContent = {
            if (snapshot.attachments.isNotEmpty()) {
                AttachmentPreviewRow(
                    attachments = snapshot.attachments,
                    delivery = delivery,
                    editable = !submission.isFrozen,
                    onRemove = { id -> scope.launch { draft.remove(id) } },
                    onRetry = { id -> scope.launch { draft.retry(id) } },
                    onAllMediaClick = previews.media,
                    onFileContentClick = previews.file,
                    onPdfPagesClick = previews.pdf,
                )
            }
        },
    ) {
        ComposerVoiceControls(voice = voice, controls = {
            ComposerControlGroup(voice = voice) {
                AttachmentAddMenu(
                    enabled = !submission.isFrozen,
                    onCamera = { ingress.onCamera(draft.ownerId) },
                    onPhotos = { ingress.onPhotos(draft.ownerId) },
                    onVideos = { ingress.onVideos(draft.ownerId) },
                    onFiles = { ingress.onFiles(draft.ownerId) },
                )
                val menu = remember { ComposerPopupState() }
                LocalModelSelector(settings.models, menu, onModelSelect)
                contextMeter(
                    menu.showing(ComposerPopup.CONTEXT),
                    { menu.toggle(ComposerPopup.CONTEXT) },
                    { menu.dismiss(ComposerPopup.CONTEXT) },
                )
                LocalToolsMenu(menu, settings, thinkingSheet, tierSheet, canCompact, isCompacting, openDialog)
            }
        }) {
            ComposerSendButton(
                textFieldState = editor.field,
                draft = draft,
                run = run,
                submission = submission,
                modelReady = modelReady,
                onCollapse = editor::collapse,
                voiceAction = voice?.takeIf { it.active }?.let { active ->
                    ComposerVoiceSendAction(
                        isActionable = active.phase == ComposerVoicePhase.RECORDING && voiceCanSend,
                        isBusy = active.sendPending,
                        onClick = active.finishAndSend,
                    )
                },
                voiceChatEntry = voiceChatEntry,
            )
        }
    }
    LocalModelSheets(settings, thinkingSheet, tierSheet)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberComposerClipboard(
    draft: ComposerDraft,
    ingress: ComposerAttachmentIngress,
): ReceiveContentListener {
    val context = LocalContext.current
    val resources = LocalResources.current
    val composerOwnerId = draft.ownerId
    val composer = draft.dialogs
    val activityLaunchScope = rememberCoroutineScope()
    val controller = draft.controller
    val submissions = draft.submissions
    return remember(context, composerOwnerId, composer, controller, submissions, ingress) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                val imageUris = mutableListOf<Uri>()
                val pastedTexts = mutableListOf<String>()
                val sandboxPaste = composer.acceptsLocalSandboxAttachments()
                val advertisesImages = transferableContent.hasMediaType(MediaType.Image)
                val remaining = transferableContent.consume { item ->
                    val text = item.text?.toString()
                    if (sandboxPaste && text != null &&
                        text.length >= com.newoether.agora.util.SANDBOX_PASTE_MIN_CHARS
                    ) {
                        pastedTexts += text
                        return@consume true
                    }
                    val uri = item.uri ?: return@consume false
                    val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                    val isImage = resolvedMime?.startsWith("image/") == true ||
                        (resolvedMime == null && advertisesImages)
                    if (isImage || sandboxPaste) imageUris += uri
                    isImage || sandboxPaste
                }
                ingress.importUris(composerOwnerId, imageUris, if (sandboxPaste) null else "image", false)
                if (pastedTexts.isNotEmpty()) {
                    activityLaunchScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        for (text in pastedTexts) {
                            var admitted = false
                            try {
                                withContext(NonCancellable) {
                                    editComposerAttachments(composerOwnerId, controller, submissions) {
                                        admitted = controller.importAttachment(
                                            composerOwnerId, com.newoether.agora.util.sandboxPastedAttachment(text),
                                        )
                                    }
                                }
                            } finally {
                                if (!admitted) {
                                    // The clipboard still owns the original. Refuse admission visibly;
                                    // inserting it into the field would silently restore inline sending.
                                    composer.rejectedMessage = resources.getString(com.newoether.agora.R.string.attachment_copy_failed_image)
                                }
                            }
                        }
                    }
                }
                return remaining
            }
        }
    }
}
