package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.ScrollState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.newoether.agora.ui.motion.IdentityLabelCrossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import com.newoether.agora.ui.motion.rememberIdentityClipWidth
import com.newoether.agora.R
import com.newoether.agora.ui.theme.ChatType
import com.newoether.agora.ui.theme.chatCompactWidth
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu
import kotlin.math.roundToInt

internal const val CHAT_DROPDOWN_MENU_ICON_SIZE_DP = 24

// Stays concentric with the controls capsule: radius = capsule radius - 5 dp (38 dp regular, 34 dp compact).
private val MODEL_SELECTOR_HEIGHT
    @Composable get() = COMPOSER_CONTROL_HEIGHT - 10.dp
// Narrow windows (see CHAT_COMPACT_WIDTH_DP) tighten the label padding and size so the capsule narrows.
private val MODEL_SELECTOR_PADDING
    @Composable get() = if (chatCompactWidth) 5.dp else 8.dp
private val COMPOSER_SEND_BUTTON_GAP = 14.dp

/**
 * The same controls capsule is used by ordinary and externally owned conversations. It hugs its
 * contents up to the send button minus a fixed gap; only the model selector inside it is flexible.
 *
 * With [voice], a capture stretches the capsule rightward until it sits under the microphone and the
 * stop button lands inside its rounded end. The microphone itself never moves, so only the capsule
 * and its contents animate.
 */
@Composable
internal fun RowScope.ComposerControlGroup(
    voice: ComposerVoice? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val progress = LocalComposerCapsuleProgress.current
    val shape = RoundedCornerShape(100)
    Box(Modifier.weight(1f).height(COMPOSER_CONTROL_HEIGHT)) {
        // The microphone is not a Row child, so its footprint has to be held back from the idle
        // contents: without it a long model name stretches the capsule underneath the mic.
        val micReserve = if (voice != null) COMPOSER_CONTROL_HEIGHT + COMPOSER_MIC_CAPSULE_GAP else 0.dp
        Layout(
            modifier = Modifier.align(Alignment.CenterStart)
                .height(COMPOSER_CONTROL_HEIGHT)
                .background(MaterialTheme.colorScheme.surfaceColorAtElevation(8.dp), shape)
                .clip(shape),
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxHeight()
                        .graphicsLayer { alpha = 1f - progress }
                        // The overlay only covers its own buttons; block the faded controls underneath.
                        // Initial runs before the children, so the taps never reach the hidden buttons.
                        .pointerInput(progress) {
                            if (progress <= 0.001f) return@pointerInput
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                        .changes.forEach { it.consume() }
                                }
                            }
                        }
                        // The 32 dp end buttons stay concentric with the capsule (radius 16 + 8 = 24); the Row
                        // centers the 38 dp model selector vertically (radius 19 + 5 = 24).
                        .padding(horizontal = COMPOSER_CONTROL_HEIGHT / 2 - 16.dp),
                    content = content,
                )
                if (voice != null) ComposerRecordingOverlay(voice)
            },
        ) { measurables, constraints ->
            // The microphone is pinned to the send button, so the capsule stops short of the
            // group's edge by the difference between the two gaps. Stretching then never moves
            // the microphone, and the capsule end keeps the same gap to send in every phase.
            val inset = (COMPOSER_CAPSULE_SEND_GAP - COMPOSER_MIC_SEND_GAP).roundToPx()
            val maxWidth = (constraints.maxWidth - inset).coerceAtLeast(0)
            val reserved = micReserve.roundToPx()
            val idle = measurables.first().measure(
                constraints.copy(
                    minWidth = 0,
                    minHeight = 0,
                    maxWidth = (constraints.maxWidth - reserved).coerceAtLeast(0),
                ),
            )
            val overlay = measurables.getOrNull(1)?.measure(
                Constraints.fixed(maxWidth, constraints.maxHeight),
            )
            val width = (idle.width + (maxWidth - idle.width) * progress)
                .roundToInt()
                .coerceIn(idle.width, maxOf(idle.width, maxWidth))
            layout(width, constraints.maxHeight) {
                idle.placeRelative(0, 0)
                overlay?.placeRelative(0, 0)
            }
        }
        if (voice != null) {
            val micAlpha by animateFloatAsState(
                targetValue = if (voice.active) 0f else 1f,
                animationSpec = tween(durationMillis = COMPOSER_MIC_FADE_MS),
                label = "composerMicAlpha",
            )
            // Dropped once faded out: an invisible button would still swallow taps that belong to
            // the stop square the capsule now carries.
            if (micAlpha > 0.01f) {
                Box(Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = micAlpha }) {
                    ComposerVoiceButton(voice)
                }
            }
        }
    }
    Spacer(
        modifier = Modifier.width(
            if (voice != null) COMPOSER_MIC_SEND_GAP else COMPOSER_SEND_BUTTON_GAP,
        ),
    )
}

/** The only flexible child of [ComposerControlGroup]; the space left in the group caps its width. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RowScope.ComposerModelSelector(
    displayText: String,
    isModelValid: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    onDismissRequest: () -> Unit,
    enabled: Boolean = true,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp)
    BoxWithConstraints(modifier = Modifier.weight(1f, fill = false)) {
        val availableWidth = if (constraints.hasBoundedWidth) maxWidth else Dp.Unspecified
        // The capsule may run up to the microphone and not one dp further; the group's measurement
        // already holds the mic's footprint back, so here only the group's leftover space matters.
        val labelMaxWidth = if (availableWidth.isSpecified) {
            (availableWidth - MODEL_SELECTOR_PADDING * 2).coerceAtLeast(0.dp)
        } else {
            Dp.Unspecified
        }
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        fun measureLabelWidth(text: String): Dp = with(density) {
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width.toDp()
        }
        // The final button width, measured on its own so that no animated value ever constrains the
        // button or its label: padding on both sides, the button's minimum width, and the space left
        // in the controls group.
        val targetWidth = with(density) {
            (measureLabelWidth(displayText) + MODEL_SELECTOR_PADDING * 2)
                .coerceAtLeast(ButtonDefaults.MinWidth)
                .let { width -> if (availableWidth.isSpecified) width.coerceAtMost(availableWidth) else width }
        }
        val clipWidth = rememberIdentityClipWidth(
            identity = displayText,
            targetWidth = targetWidth,
            allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions,
        )
        ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = {}) {
            // The slot takes the clip width, so the controls after it follow the visible edge, and one
            // start-anchored rounded clip cuts the whole button, ripple included, at that edge.
            Box(
                modifier = Modifier
                    .height(MODEL_SELECTOR_HEIGHT)
                    .width(clipWidth)
                    .clip(RoundedCornerShape(50)),
            ) {
                TextButton(
                    onClick = onClick,
                    enabled = enabled,
                    modifier = Modifier
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .size(targetWidth, MODEL_SELECTOR_HEIGHT)
                        .menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled),
                    contentPadding = PaddingValues(MODEL_SELECTOR_PADDING),
                ) {
                    IdentityLabelCrossfade(targetState = displayText) { label ->
                        // Each label keeps its own width while it fades, so an outgoing longer name is
                        // cut only by the moving clip; it ellipsizes only past the space left.
                        Text(
                            text = label,
                            style = labelStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isModelValid) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier
                                .wrapContentWidth(Alignment.Start, unbounded = true)
                                .widthIn(max = labelMaxWidth),
                        )
                    }
                }
            }
            AgoraExposedDropdownMenu(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                expanded = expanded && enabled,
                onDismissRequest = onDismissRequest,
                matchAnchorWidth = false,
                content = menuContent,
            )
        }
    }
}

@Composable
internal fun ComposerModelMenuItem(displayText: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    AgoraDropdownMenuItem(
        enabled = enabled,
        text = { Text(displayText) },
        leadingIcon = {
            if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
            else Spacer(Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
        },
        onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposerContextIndicator(
    estimatedTokens: Int?,
    tokenBudget: Int?,
    compactThresholdPercent: Int = 90,
    compactEnabled: Boolean = true,
    systemPromptTokens: Int = 0,
    toolTokens: Int = 0,
    showBreakdown: Boolean = true,
    expanded: Boolean,
    onClick: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    // Interrupted first prompts can have only a limit, older histories only a count.
    // Remote keeps either number readable. Only a complete sample has a percentage.
    val hasCount = estimatedTokens != null && estimatedTokens >= 0
    val hasWindow = tokenBudget != null && tokenBudget > 0
    val complete = hasCount && hasWindow
    val available = complete || (!showBreakdown && (hasCount || hasWindow))
    val overCompactThreshold = showBreakdown && estimatedTokens != null && tokenBudget != null &&
        contextUsageExceedsCompactThreshold(estimatedTokens, tokenBudget, compactThresholdPercent)
    val contextProgressColor = if (overCompactThreshold) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val contextProgressTarget = if (estimatedTokens == null || tokenBudget == null || tokenBudget <= 0) 0f
        else (estimatedTokens.toFloat() / tokenBudget).coerceIn(0f, 1f)
    val contextProgress by animateFloatAsState(
        targetValue = contextProgressTarget,
        animationSpec = if (motionPolicy.allowContinuousMotion) tween(durationMillis = 400) else snap(),
        label = "contextProgress",
    )
    val title = stringResource(R.string.context_title)
    val usage = when {
        !available -> stringResource(R.string.unknown)
        estimatedTokens != null && hasCount -> stringResource(
            R.string.context_usage_messages,
            ContextBudget.compactLabel(estimatedTokens),
            tokenBudget?.takeIf { hasWindow }?.let { ContextBudget.compactLabel(it) } ?: "—",
        )
        tokenBudget != null -> stringResource(R.string.context_capacity_only, ContextBudget.compactLabel(tokenBudget))
        else -> stringResource(R.string.unknown)
    }
    val usagePercent = if (estimatedTokens != null && tokenBudget != null && complete) {
        java.text.NumberFormat.getPercentInstance().format(contextUsagePercent(estimatedTokens, tokenBudget) / 100.0)
    } else {
        null
    }
    ExposedDropdownMenuBox(expanded = expanded && available, onExpandedChange = {}) {
        IconButton(
            onClick = onClick,
            enabled = available,
            modifier = Modifier.size(32.dp)
                .semantics { contentDescription = title; stateDescription = usage }
                .menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = available),
        ) {
            CircularProgressIndicator(
                progress = { if (complete) contextProgress else 0f },
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.5.dp,
                color = contextProgressColor,
            )
            if (available && !complete) {
                Box(Modifier.size(width = 7.dp, height = 2.dp).background(contextProgressColor, CircleShape))
            }
        }
        AgoraExposedDropdownMenu(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            expanded = expanded && available,
            onDismissRequest = onDismissRequest,
            matchAnchorWidth = false,
        ) {
            Column(
                modifier = Modifier.width(CONTEXT_MENU_WIDTH).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // The usage heads the popup; "Context" stays the anchor's accessibility label.
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(text = usage, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    if (usagePercent != null) {
                        Spacer(Modifier.width(12.dp))
                        Text(text = usagePercent, style = MaterialTheme.typography.titleSmall)
                    }
                }
                if (usagePercent != null) ContextCompositionBar(
                    systemPromptTokens = systemPromptTokens,
                    toolTokens = toolTokens,
                    messageTokens = (
                        (estimatedTokens ?: 0) - systemPromptTokens - toolTokens
                        ).coerceAtLeast(0),
                    tokenBudget = tokenBudget ?: 0,
                    compactThresholdPercent = compactThresholdPercent,
                    compactEnabled = compactEnabled,
                    overCompactThreshold = overCompactThreshold,
                    showBreakdown = showBreakdown,
                )
            }
        }
    }
}

fun Modifier.verticalScrollbar(
    scrollState: ScrollState,
    color: Color,
    width: androidx.compose.ui.unit.Dp = 3.dp,
    // The track starts this far below the top edge, e.g. to stay clear of a rounded container corner.
    topInset: androidx.compose.ui.unit.Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    if (scrollState.maxValue > 0) {
        val viewPortHeight = size.height
        val trackTop = topInset.toPx().coerceAtMost(viewPortHeight)
        val trackHeight = viewPortHeight - trackTop
        val totalHeight = scrollState.maxValue + viewPortHeight
        val thumbHeight = (viewPortHeight / totalHeight) * trackHeight
        val thumbOffset = trackTop + (scrollState.value / totalHeight.toFloat()) * trackHeight
        drawRoundRect(color = color, topLeft = Offset(size.width - width.toPx() - 4.dp.toPx(), thumbOffset), size = Size(width.toPx(), thumbHeight), cornerRadius = CornerRadius(width.toPx() / 2))
    }
}

@Composable
internal fun NativeSearchMenuItem(
    checked: Boolean,
    provider: String,
    hint: String? = null,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(if (provider == "DeepSeek") R.drawable.provider_deepseek else R.drawable.provider_openai),
                    contentDescription = null,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    val label = if (provider == "DeepSeek") R.string.deepseek_search else R.string.openai_search
                    Text(stringResource(label))
                    if (hint != null) Text(hint, style = ChatType.micro)
                }
                Spacer(modifier = Modifier.width(10.dp))
                ProviderBadge(provider)
            }
        },
        trailingIcon = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                modifier = Modifier.scale(0.7f),
            )
        },
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
    )
}

@Composable
internal fun ProviderBadge(provider: String) {
    val badgeColor = when (provider.lowercase()) {
        "google", "gemini", "openai", "deepseek" -> MaterialTheme.colorScheme.onPrimaryContainer
        "anthropic" -> Color(0xFFD97757)
        else -> MaterialTheme.colorScheme.primary
    }
    val badgeBackground = when (provider.lowercase()) {
        "google", "gemini", "openai", "deepseek" -> MaterialTheme.colorScheme.primaryContainer
        else -> badgeColor.copy(alpha = 0.15f)
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = badgeBackground
    ) {
        Text(
            provider,
            style = ChatType.micro,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

/**
 * Share of the whole window already used by the system prompt, tools and messages, rounded to a
 * whole percent. The compaction reserve is not usage, so it is not counted.
 */
internal fun contextUsagePercent(estimatedTokens: Int, tokenBudget: Int): Int =
    if (tokenBudget <= 0) 0 else Math.round(estimatedTokens.coerceAtLeast(0) * 100.0 / tokenBudget).toInt()

internal fun contextUsageAtCapacity(estimatedTokens: Int, tokenBudget: Int): Boolean =
    tokenBudget > 0 && estimatedTokens >= tokenBudget
