package com.newoether.agora.ui.remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.newoether.agora.remote.RemoteRuntime
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.remote.breakdown
import com.newoether.agora.ui.chat.bottombar.ComposerContextIndicator
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy

/** Keep only the last complete display sample while the same session is reattaching.
 * Never retain runtime permissions, combine measurements or fill an incomplete native page. */
@Composable
internal fun rememberRemoteContext(state: RemoteState, draft: RemoteRuntime?): RemoteRuntime? {
    val sample = (if (state.isDraft) draft else state.runtime)?.takeIf {
        it.contextTokens != null && it.contextTokens >= 0 && it.contextWindow != null && it.contextWindow > 0
    }
    var previous by remember(state.accessOwner, state.selectedModel, state.isDraft) {
        mutableStateOf<RemoteRuntime?>(null)
    }
    if (!state.isDraft && state.verifiedSessionAccess && !state.error && state.runtime == null &&
        (state.loading || !state.hydrationEnabled)) return previous
    SideEffect { previous = sample }
    return sample
}

@Composable
internal fun RemoteContextIndicator(
    owner: String?, usage: RemoteRuntime?, expanded: Boolean, onClick: () -> Unit, onDismissRequest: () -> Unit,
) = key(owner) {
    val motion = LocalAgoraMotionPolicy.current
    val enter = fadeIn(tween(160))
    val exit = fadeOut(tween(120))
    AnimatedVisibility(
        visible = usage != null,
        modifier = if (usage == null) Modifier.clearAndSetSemantics {} else Modifier,
        enter = if (motion.allowSpatialTransitions) enter + expandHorizontally(tween(160)) else enter,
        exit = if (motion.allowSpatialTransitions) exit + shrinkHorizontally(tween(120)) else exit,
    ) {
        // Only paint the outgoing sample for the exit animation. Close its menu immediately.
        var last by remember { mutableStateOf(usage) }
        if (usage != null) SideEffect { last = usage }
        val visible = usage ?: last ?: return@AnimatedVisibility
        val breakdown = visible.breakdown()
        ComposerContextIndicator(
            estimatedTokens = visible.contextTokens, tokenBudget = visible.contextWindow,
            systemPromptTokens = breakdown?.systemTokens ?: 0,
            toolTokens = breakdown?.toolTokens ?: 0,
            compactEnabled = breakdown?.compactEnabled ?: true,
            compactThresholdPercent = breakdown?.compactThresholdPercent ?: 90,
            showBreakdown = breakdown != null,
            expanded = usage != null && expanded,
            onClick = { if (usage != null) onClick() },
            onDismissRequest = onDismissRequest,
        )
    }
}
