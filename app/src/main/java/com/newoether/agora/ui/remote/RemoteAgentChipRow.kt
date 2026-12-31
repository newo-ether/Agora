package com.newoether.agora.ui.remote

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.newoether.agora.ui.chat.DrawerEdgeFadeTolerance
import com.newoether.agora.util.horizontalEdgeFade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.remote.RemoteSource
import com.newoether.agora.remote.RemoteDeviceStatus
import com.newoether.agora.ui.settings.McpStatusDot

/**
 * Same alpha mask as the drawer list, turned sideways. Each edge fades only once the row is
 * scrolled past the drawer's tolerance away from that edge, so a flush row stays crisp.
 */
@Composable
private fun Modifier.chipEdgeFade(scroll: ScrollState): Modifier {
    val tolerancePx = with(LocalDensity.current) { DrawerEdgeFadeTolerance.roundToPx() }
    val awayFromStart by remember(scroll, tolerancePx) { derivedStateOf { scroll.value > tolerancePx } }
    val awayFromEnd by remember(scroll, tolerancePx) {
        derivedStateOf { scroll.maxValue - scroll.value > tolerancePx }
    }
    val start by animateFloatAsState(if (awayFromStart) 1f else 0f,
        tween(200, easing = FastOutSlowInEasing), label = "remote-chip-start-fade")
    val end by animateFloatAsState(if (awayFromEnd) 1f else 0f,
        tween(200, easing = FastOutSlowInEasing), label = "remote-chip-end-fade")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return horizontalEdgeFade(leftWeight = if (rtl) end else start, rightWeight = if (rtl) start else end)
}

/** Configured sources remain selectable when unavailable; selection never dispatches native work. */
@Composable
internal fun RemoteAgentChipRow(
    sources: List<RemoteAdapter>, selectedId: String, onSelect: (String) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val ordered = remember(sources, selectedId) {
        val harnessOnline = sources.any {
            it.family == RemoteSource.DEEPSEEK.family && it.status == RemoteDeviceStatus.CONNECTED
        }
        sources.visibleRemoteSources(selectedId).sortedWith(compareBy<RemoteAdapter> {
            if (it.family == RemoteSource.DEEPSEEK.family) !harnessOnline else it.status != RemoteDeviceStatus.CONNECTED
        }
            .thenBy { adapter ->
                when {
                    adapter.legacy -> 0
                    adapter.sourceTabKey == RemoteSource.DEEPSEEK.family -> RemoteSource.DEEPSEEK.ordinal
                    else -> adapter.source?.ordinal ?: Int.MAX_VALUE
                }
            })
    }
    val instances = remember(sources, selectedId) { sources.visibleRemoteInstances(selectedId) }
    Column(modifier) {
        SourceTabs(ordered, selectedId, onSelect, enabled, instance = false)
        if (instances.isNotEmpty()) SourceTabs(instances, selectedId, onSelect, enabled, instance = true)
    }
}

@Composable
private fun SourceTabs(
    sources: List<RemoteAdapter>, selectedId: String, onSelect: (String) -> Unit, enabled: Boolean, instance: Boolean,
) {
    val scroll = rememberScrollState()
    Row(Modifier.chipEdgeFade(scroll).horizontalScroll(scroll).padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.forEach { source ->
            key(if (instance) source.id else source.sourceTabKey) {
                RemoteSourceChip(source, selectedId, onSelect, enabled, instance)
            }
        }
    }
}

@Composable
private fun RemoteSourceChip(
    source: RemoteAdapter, selectedId: String, onSelect: (String) -> Unit, enabled: Boolean, instance: Boolean,
) {
    val selected = source.id == selectedId
    val name = if (instance) stringResource(remoteInstanceNameRes(source.id)) else remoteSourceName(source)
    val status = stringResource(remoteConnectionStatusLabel(source.status.toMcpConnectionStatus()))
    // Selection cross-fades with the session list below it.
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        tween(200), label = "remoteAgentChipContainer")
    val content by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        tween(200), label = "remoteAgentChipContent")
    Surface(
        modifier = Modifier.clip(CircleShape).selectable(selected, enabled = enabled, role = Role.Tab,
            onClick = { if (!selected) onSelect(source.id) }).testTag(if (instance) "remote-instance-${source.id}" else "remote-agent-chip-${source.id}"),
        shape = CircleShape,
        color = container,
        contentColor = content,
    ) {
        Row(Modifier.height(if (instance) 36.dp else 40.dp).padding(horizontal = 12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$name, $status" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!instance) Icon(painterResource(remoteSourceIcon(source)), null, Modifier.size(18.dp))
            Text(name, style = if (instance) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, maxLines = 1)
            Crossfade(source.status.toMcpConnectionStatus(), animationSpec = tween(200), label = "remoteAgentStatus") { value ->
                Box(Modifier.clearAndSetSemantics { testTag = if (instance) "remote-instance-status-dot" else "remote-agent-status-dot" }) { RemoteStatusDot(value) }
            }
        }
    }
}

/** Legacy discovery has a single informational source with the original press feedback. */
@Composable
internal fun RemoteAgentChipRow(status: RemoteDeviceStatus, modifier: Modifier = Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val name = stringResource(R.string.remote_source_codex_desktop)
    val label = stringResource(remoteConnectionStatusLabel(status.toMcpConnectionStatus()))
    val scroll = rememberScrollState()
    Row(modifier.chipEdgeFade(scroll).horizontalScroll(scroll).padding(bottom = 16.dp)) {
        Surface(
            modifier = Modifier.clip(CircleShape).indication(interactions, ripple())
                .pointerInput(interactions) {
                    detectTapGestures(onPress = { position ->
                        val press = PressInteraction.Press(position)
                        interactions.emit(press)
                        interactions.emit(if (tryAwaitRelease()) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                    })
                }.testTag("remote-agent-chip"),
            shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Row(Modifier.height(40.dp).padding(horizontal = 12.dp)
                .semantics(mergeDescendants = true) { contentDescription = "$name, $label" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.provider_openai), null, Modifier.size(18.dp))
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Crossfade(status.toMcpConnectionStatus(), animationSpec = tween(200), label = "remoteAgentStatus") { value ->
                    Box(Modifier.clearAndSetSemantics { testTag = "remote-agent-status-dot" }) { RemoteStatusDot(value) }
                }
            }
        }
    }
}
