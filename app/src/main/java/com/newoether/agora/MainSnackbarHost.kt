package com.newoether.agora

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.common.AgoraSnackbar
import com.newoether.agora.ui.chat.safeSnackbarInset
import com.newoether.agora.util.snackbarTimeoutMillis
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.*
import androidx.compose.ui.unit.Dp

@Composable
internal fun MainSnackbarEffects(
    viewModel: ChatViewModel,
    snackbarHostState: SnackbarHostState,
    snackbarVersionState: MutableIntState,
) {
    var snackbarVersion by snackbarVersionState
    // Sandbox outcomes are buffered by their manager and consumed in production order, but display
    // is interrupting: a newer outcome dismisses the one on screen instead of waiting it out.
    LaunchedEffect(Unit) {
        var sandboxSnackbarJob: Job? = null
        viewModel.sandboxManager?.snackbarMessage?.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            sandboxSnackbarJob?.cancel()
            sandboxSnackbarJob = launch {
                try {
                    snackbarHostState.showSnackbar(
                        viewModel.displayText(msg),
                    )
                } finally {
                    snackbarVersion++
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        var snackbarJob: Job? = null
        viewModel.snackbarMessage.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarJob?.cancel()
            snackbarJob = launch {
                try {
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        event.onAction?.invoke()
                    }
                } finally {
                    snackbarVersion++
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.MainSnackbarHost(
    snackbarHostState: SnackbarHostState,
    snackbarVersion: Int,
    showRemote: Boolean,
    aboveNavigationBar: Boolean,
    chatSnackbarOffset: State<Dp>,
    remoteSnackbarOffset: State<Dp?>,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val accessibilityManager = LocalAccessibilityManager.current
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Full-screen viewers, Settings and Tasks sit at the bottom (nav-bar inset only);
    // chat and the Remote conversation float the snackbar above their bottom bar.
    val targetSnackbarPadding = when {
        aboveNavigationBar -> navBarPadding
        showRemote -> remoteSnackbarOffset.value ?: navBarPadding
        else -> chatSnackbarOffset.value
    }
    val snackbarBottomPadding by animateDpAsState(
        targetValue = targetSnackbarPadding.safeSnackbarInset(),
        animationSpec = if (motionPolicy.allowSpatialTransitions) {
            spring(dampingRatio = 1.0f, stiffness = 1000f)
        } else {
            snap()
        },
        label = "snackbarPadding"
    )
    val current = snackbarHostState.currentSnackbarData
    var showing by remember { mutableStateOf(false) }
    var content by remember { mutableStateOf<SnackbarData?>(null) }

    LaunchedEffect(current, snackbarVersion) {
        if (current != null) {
            if (showing) { showing = false; delay(200) }
            content = current
            showing = true
        } else {
            showing = false
            delay(400)
            content = null
        }
    }

    LaunchedEffect(content, accessibilityManager) {
        val data = content ?: return@LaunchedEffect
        val timeoutMillis = snackbarTimeoutMillis(data.visuals, accessibilityManager)
        if (timeoutMillis != Long.MAX_VALUE) {
            delay(timeoutMillis)
            if (snackbarHostState.currentSnackbarData === data) {
                data.dismiss()
            }
        }
    }

    AnimatedVisibility(
        visible = showing,
        enter = if (motionPolicy.allowSpatialTransitions) {
            fadeIn(tween(400)) + scaleIn(tween(400), initialScale = 0.8f)
        } else {
            fadeIn(tween(400))
        },
        exit = if (motionPolicy.allowSpatialTransitions) {
            fadeOut(tween(400)) + scaleOut(tween(400), targetScale = 0.8f)
        } else {
            fadeOut(tween(400))
        },
        // A spring can retain downward velocity when its target changes mid-flight.
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = snackbarBottomPadding.safeSnackbarInset() + 2.dp)
    ) {
        content?.let { data -> AgoraSnackbar(data) }
    }
}
