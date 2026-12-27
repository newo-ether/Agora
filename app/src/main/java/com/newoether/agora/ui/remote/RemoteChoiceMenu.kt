package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.remote.*
import com.newoether.agora.ui.chat.bottombar.CHAT_DROPDOWN_MENU_ICON_SIZE_DP
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.common.openAiServiceTierShortLabel
import com.newoether.agora.ui.common.thinkingControlShortLabel
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

/** Other harnesses and older servers expose discrete effort and service-tier choices only. */
@Composable
internal fun RemoteChoiceMenu(
    state: RemoteState, vm: RemoteViewModel, active: Boolean,
    activeMenuState: MutableState<String?>, panels: RemoteComposerPanels,
) {
    var activeMenu by activeMenuState
    var showThinkingSheet by panels.thinking
    var showOpenAiServiceTierSheet by panels.tier
    val thinkingControlEnabled = active && state.canChooseEffort
    val tierControlEnabled = active && state.canChooseTier
    val tierSupported = state.hasTierMenu
    val tierLabels = remoteTierLabels(state)
    val thinkingEnabled = state.selectedEffort != null && state.selectedEffort != "none"
    val thinkingLevel = state.selectedEffort.orEmpty()
    val openAiServiceTierEnabled = state.selectedServiceTier != null
    val openAiServiceTier = state.selectedServiceTier.orEmpty()
    val serviceTierKnown = state.serviceTierKnown
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.neurology_24), null, modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(stringResource(R.string.thinking))
                    Text(
                        text = if (state.selectedEffort == null) "" else thinkingControlShortLabel(
                            thinkingEnabled,
                            thinkingLevel,
                            normalizeLevel = false,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        onClick = { activeMenu = null; showThinkingSheet = true },
        enabled = thinkingControlEnabled,
    )
    if (tierSupported) AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Speed,
                    contentDescription = null,
                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(stringResource(R.string.openai_service_tier_title))
                    Text(
                        text = if (!serviceTierKnown) "" else openAiServiceTierShortLabel(
                            openAiServiceTierEnabled,
                            openAiServiceTier,
                            nativeLabel = tierLabels[openAiServiceTier]
                                ?: openAiServiceTier,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        enabled = tierControlEnabled,
        onClick = { activeMenu = null; showOpenAiServiceTierSheet = true },
    )
    if (state.controls.compact) {
        AgoraDropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Compress, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.context_compact))
                }
            },
            enabled = state.canCompact && !state.controlling,
            onClick = { activeMenu = null; vm.desktopControl(null) },
        )
    }
}

private val RemoteState.canChooseEffort: Boolean get() =
    canEditSettings && "effort" in capabilities.settings && effortChoices.isNotEmpty()

private val RemoteState.hasTierMenu: Boolean get() =
    "serviceTier" in selectedAdapter.capabilities.settings &&
        (selectedAdapter.id != RemoteSource.AGORA.id || !settingsModel?.serviceTiers.isNullOrEmpty())

private val RemoteState.canChooseTier: Boolean get() =
    canEditSettings && hasTierMenu && "serviceTier" in capabilities.settings && settingsModel?.serviceTiers != null

@Composable
private fun remoteTierLabels(state: RemoteState): Map<String, String> {
    val fast = stringResource(R.string.openai_service_tier_fast)
    val ultraFast = stringResource(R.string.openai_service_tier_ultrafast)
    return state.settingsModel?.serviceTiers.orEmpty().associate { tier ->
        tier.id to when {
            tier.id == "ultrafast" -> ultraFast
            tier.id == "fast" || tier.name.equals("fast", ignoreCase = true) -> fast
            else -> tier.name
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteChoiceSheets(
    state: RemoteState, vm: RemoteViewModel, active: Boolean, panels: RemoteComposerPanels,
) {
    var showThinkingSheet by panels.thinking
    var showOpenAiServiceTierSheet by panels.tier
    val haptics = LocalAgoraHaptics.current
    val tierLabels = remoteTierLabels(state)
    val thinkingControlEnabled = active && state.canChooseEffort
    val tierControlEnabled = active && state.canChooseTier
    LaunchedEffect(state.hasTierMenu) {
        if (!state.hasTierMenu) showOpenAiServiceTierSheet = false
    }
    if (showThinkingSheet) {
        com.newoether.agora.ui.motion.MotionAwareModalBottomSheet(
            onDismissRequest = { showThinkingSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp)) {
                RemoteThinkingControl(state, thinkingControlEnabled) {
                    haptics.selection()
                    vm.setThinkingLevel(it)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (showOpenAiServiceTierSheet) {
        com.newoether.agora.ui.motion.MotionAwareModalBottomSheet(
            onDismissRequest = { showOpenAiServiceTierSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp)) {
                RemoteServiceTierControl(state, tierControlEnabled, tierLabels) {
                    haptics.selection()
                    vm.setServiceTier(it)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
