package com.newoether.agora.ui.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import com.newoether.agora.ui.settings.CollapsingSettingsTitleBar
import com.newoether.agora.ui.settings.SettingsTitleAreaHeight
import com.newoether.agora.ui.settings.settingsTitleTravel
import com.newoether.agora.ui.chat.message.navigationFill
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.ui.chat.message.assistantErrorContent
import com.newoether.agora.ui.chat.message.isVisibleAnswerSegment
import com.newoether.agora.ui.chat.message.withAskUserDisplayText
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlin.math.abs

@Composable
internal fun BoxScope.MessageNavigator(
    nav: MessageNavigation,
    scroll: ChatScrollCoordinator,
    enabled: Boolean,
    blocked: Boolean,
    bottom: Dp,
    observe: (String) -> Flow<ChatMessage?>,
    terminalAnswerIds: Set<String>? = null,
) {
    val list = scroll.listState
    val motion = LocalAgoraMotionPolicy.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val turns = nav.turns
    val rows by remember(turns) {
        lazy(LazyThreadSafetyMode.NONE) { turns.flatMap { it.messages } }
    }
    val presses = remember(nav) { List(4) { MutableInteractionSource() } }
    val down = presses.map { it.collectIsPressedAsState().value }.any { it }
    val dragging by list.interactionSource.collectIsDraggedAsState()
    val ready = !blocked && turns.isNotEmpty()
    val rail = enabled && ready && !nav.indexOpen
    LaunchedEffect(nav, ready, nav.indexOpen, dragging, enabled) {
        if (!ready || nav.indexOpen || dragging) nav.reset()
        if (!ready) nav.indexOpen = false
        if (!rail) {
            nav.phase = RailPhase.Hidden
        } else if (dragging) {
            nav.phase = RailPhase.Drag
        } else if (nav.phase == RailPhase.Drag) {
            nav.phase = RailPhase.Coast
            var previous = list.layoutInfo.visibleItemsInfo.firstOrNull()
            var last = withFrameNanos { it }
            var slow = 0L
            while (nav.phase == RailPhase.Coast && list.isScrollInProgress && slow < 110_000_000L) {
                val now = withFrameNanos { it }
                val current = list.layoutInfo.visibleItemsInfo.firstOrNull()
                val before = previous
                val elapsed = now - last
                val limit = with(density) { 80.dp.toPx() } * elapsed / 1e9f
                slow = if (current != null && before != null && before.key == current.key &&
                    abs(current.offset - before.offset) <= limit
                ) slow + elapsed else 0L
                last = now
                previous = current
            }
            if (nav.phase == RailPhase.Coast) nav.phase = RailPhase.Hold
        }
    }
    LaunchedEffect(nav, nav.phase, down) {
        if (nav.phase == RailPhase.Hold && !down) {
            delay(1150)
            nav.phase = RailPhase.Hidden
        }
    }
    val current by remember(nav, list, turns) {
        derivedStateOf { if (nav.visible || nav.indexOpen) nav.current(list, rows) else -1 }
    }
    fun go(target: ChatMessage?, fromRail: Boolean = true) {
        nav.indexOpen = false
        nav.reset()
        nav.destination = target?.id
        nav.phase = if (fromRail) RailPhase.Seek else RailPhase.Hidden
        nav.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val minimum = with(density) { 2.dp.toPx() }
                if (target == null) {
                    if (motion.allowProgrammaticScrollMotion) {
                        list.animateToAbsoluteTop(with(density) { 96.dp.toPx() }, minimum)
                    } else {
                        list.scrollToItem(0)
                    }
                } else if (nav.seek(list, target.id, motion.allowProgrammaticScrollMotion, minimum)) {
                    nav.focus = target.id
                    nav.settledFlash = target.id
                }
            } finally {
                if (nav.job == coroutineContext.job) {
                    nav.destination = null
                    nav.phase = if (fromRail) RailPhase.Hold else RailPhase.Hidden
                }
            }
            delay(390)
            nav.settledFlash = null
        }
        nav.job?.start()
    }
    DisposableEffect(nav) { onDispose { nav.reset() } }
    if (nav.indexOpen && ready) {
        NavigationIndex(rows, current, observe, terminalAnswerIds, { nav.indexOpen = false }) { go(it, false) }
    }
    val animate = motion.allowSpatialTransitions
    androidx.compose.animation.AnimatedVisibility(
        visible = rail && nav.visible,
        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp, bottom = bottom, top = 96.dp),
        enter = if (animate) slideInHorizontally(tween(245, easing = FastOutSlowInEasing)) { it * 2 }
            else EnterTransition.None,
        exit = if (animate) slideOutHorizontally(tween(195, easing = FastOutSlowInEasing)) { it * 2 }
            else ExitTransition.None,
    ) {
        val previous = rows.adjacentUser(current, -1)
        val next = rows.adjacentUser(current, 1)
        val threshold = with(density) { 24.dp.roundToPx() }
        val sentinel = with(density) { 1.dp.roundToPx() }
        val topEnabled by remember(list, threshold) {
            derivedStateOf { list.canNavigateToTop(threshold) }
        }
        val bottomEnabled by remember(list, threshold, sentinel) {
            derivedStateOf { list.canNavigateToBottom(threshold, sentinel) }
        }
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 5.dp) {
            Column(Modifier.padding(4.dp)) {
                @Composable
                fun button(index: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, active: Boolean, action: () -> Unit) {
                    IconButton(
                        onClick = action, enabled = active,
                        modifier = Modifier.size(48.dp).clip(CircleShape),
                        interactionSource = presses[index],
                    ) {
                        Icon(icon, stringResource(label))
                    }
                }
                button(0, Icons.Rounded.KeyboardDoubleArrowUp, R.string.developer_options_capture_scroll_to_top,
                    topEnabled) { go(null) }
                button(1, Icons.Rounded.KeyboardArrowUp, R.string.previous_user_message, previous != null) {
                    previous?.let { go(it) }
                }
                button(2, Icons.Rounded.KeyboardArrowDown, R.string.next_user_message, next != null) {
                    next?.let { go(it) }
                }
                button(3, Icons.Rounded.KeyboardDoubleArrowDown, R.string.developer_options_capture_scroll_to_bottom,
                    bottomEnabled) {
                    nav.reset()
                    nav.phase = RailPhase.Hold
                    scroll.requestAbsoluteBottomScroll()
                }
            }
        }
    }
}

@Composable
private fun NavigationIndex(
    rows: List<ChatMessage>,
    current: Int,
    observe: (String) -> Flow<ChatMessage?>,
    terminalAnswerIds: Set<String>?,
    onBack: () -> Unit,
    onSelect: (ChatMessage) -> Unit,
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogWindowEdgeToEdge()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding()) {
                CollapsingSettingsTitleBar(
                    title = stringResource(R.string.message_navigation),
                    backDescription = stringResource(R.string.back),
                    fraction = 1f,
                    statusBarTop = 0.dp,
                    titleAreaHeight = SettingsTitleAreaHeight,
                    titleTravel = settingsTitleTravel,
                    onBack = onBack,
                )
                NavigationRows(rows, current, observe, terminalAnswerIds, onSelect)
            }
        }
    }
}

private val ChatMessage.isInterruptedReply: Boolean
    get() = participant == Participant.MODEL && (status == MessageStatus.STOPPED || status == MessageStatus.ERROR)

@Composable
internal fun NavigationRows(
    rows: List<ChatMessage>,
    current: Int,
    observe: (String) -> Flow<ChatMessage?>,
    terminalAnswerIds: Set<String>?,
    onSelect: (ChatMessage) -> Unit,
) {
    // Only interrupted local stubs lack the metadata to distinguish a partial reply from
    // a status label. Resolve those once before laying out the list, retaining only IDs.
    val interrupted = remember(rows) { rows.filter { it.isInterruptedReply } }
    val answers = when {
        interrupted.isEmpty() -> emptySet()
        terminalAnswerIds != null -> terminalAnswerIds
        else -> {
            val resolved by produceState<Set<String>?>(null, interrupted, observe) {
                value = buildSet {
                    for (row in interrupted) {
                        val message = if (row.text.isEmpty() && row.segments == null) {
                            observe(row.id).firstOrNull()
                        } else row
                        if (message?.navigationPreview("") != null) add(row.id)
                    }
                }
            }
            resolved ?: return
        }
    }
    val entries = remember(rows, answers) {
        rows.indices.filter { index ->
            val row = rows[index]
            row.participant != Participant.ERROR && (!row.isInterruptedReply || row.id in answers)
        }
    }
    // Use the insertion point when the current message is a hidden status.
    val start = entries.binarySearch(current).let { if (it < 0) it.inv() else it }
    val state = rememberLazyListState((start - 3).coerceAtLeast(0))
    val style = MaterialTheme.typography.bodyLarge
    val lineHeight = with(LocalDensity.current) { maxOf(style.lineHeight.toDp(), 24.sp.toDp()) }
    val unanswered = stringResource(R.string.message_source_unanswered)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val bubbleLimit = minOf(330.dp, maxWidth * 0.86f)
        val bubbleHeight = lineHeight + 20.dp
        val compactWidth = minOf(48.dp, bubbleLimit)
        val shape = RoundedCornerShape(20.dp)
        LazyColumn(Modifier.fillMaxSize(), state = state) {
            items(entries, key = { rows[it].id }) { index ->
                val row = rows[index]
                val user = row.participant == Participant.USER
                val interaction = remember { MutableInteractionSource() }
                val preview by remember(row.id, observe, unanswered) {
                    observe(row.id).mapNotNull { it?.navigationPreview(unanswered) }
                }.collectAsState(initial = null)
                val text = preview ?: remember(row, unanswered) {
                    row.navigationPreview(unanswered)?.takeIf { it.isNotEmpty() }
                }
                val fill = navigationFill(
                    active = index == current,
                    base = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                )
                Box(
                    modifier = Modifier.fillMaxWidth().height(maxOf(48.dp, bubbleHeight + 8.dp))
                        .clickable(interactionSource = interaction, indication = null) { onSelect(row) }
                        .padding(vertical = 4.dp),
                    contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    // Both layers share the same outside edge. The placeholder never stretches
                    // to the measured preview width, even when a whole viewport hydrates at once.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = text == null,
                        enter = EnterTransition.None,
                        exit = fadeOut(tween(180)),
                    ) {
                        Surface(Modifier.size(compactWidth, bubbleHeight), shape, fill.copy(alpha = 0.45f)) {
                            Spacer(Modifier.fillMaxSize().indication(interaction, ripple(bounded = false)))
                        }
                    }
                    if (text != null) {
                        val opacity = remember { Animatable(0f) }
                        LaunchedEffect(Unit) { opacity.animateTo(1f, tween(180)) }
                        Surface(
                            modifier = Modifier.height(bubbleHeight).widthIn(min = compactWidth, max = bubbleLimit)
                                .graphicsLayer { alpha = opacity.value },
                            shape = shape,
                            color = fill,
                            contentColor = if (user) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        ) {
                            Box(
                                Modifier.fillMaxHeight().indication(interaction, ripple(bounded = false))
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text.ifEmpty { stringResource(if (user) R.string.navigation_user else R.string.navigation_assistant) },
                                    style = style, softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Null omits a status-only entry. */
internal fun ChatMessage.navigationPreview(unanswered: String): String? {
    if (participant == Participant.ERROR) return null
    val body = if (isInterruptedReply) {
        val parts = segments.orEmpty()
        val error = assistantErrorContent(this, parts, fallbackErrorText = "")
        val answer = if (error == null) text else error.answerText
        answer?.takeIf { it.isNotBlank() }
            ?: parts.firstOrNull { it.isVisibleAnswerSegment() }?.content
            ?: return null
    } else {
        withAskUserDisplayText(unanswered).text
    }
    return body.take(320).dropLastWhile { it.isHighSurrogate() }
        .replace(Regex("\\s+"), " ").trim()
        .ifBlank { attachmentMeta?.items?.firstOrNull()?.fileName.orEmpty() }
}
