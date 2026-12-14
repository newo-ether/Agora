package com.newoether.agora.ui.tasks

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.settings.SettingsItem
import com.newoether.agora.ui.settings.ShimmerCapsule

internal const val TASK_HISTORY_PLACEHOLDERS = 3

internal fun LazyItemScope.historyFade(): Modifier = Modifier.animateItem(
    fadeInSpec = tween(200),
    placementSpec = null,
    fadeOutSpec = tween(200),
)

/** Reserve the title, timestamp, preview and action slots of an execution, without fake actions. */
@Composable
internal fun TaskHistorySkeleton(index: Int, modifier: Modifier) {
    val loading = stringResource(R.string.loading_label)
    Surface(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            if (index == 0) contentDescription = loading
        },
        shape = stackedShape(index, TASK_HISTORY_PLACEHOLDERS),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        SettingsItem(
            leadingContent = { Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.primary) },
            headlineContent = {
                Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                    Text("\u00a0")
                    ShimmerCapsule(if (index == 1) 0.52f else 0.68f, 16.dp)
                }
            },
            supportingContent = {
                Column {
                    Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                        Text("\u00a0", style = MaterialTheme.typography.labelMedium)
                        ShimmerCapsule(0.44f, 10.dp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                        Text("\u00a0")
                        ShimmerCapsule(if (index == 1) 0.92f else 0.8f, 12.dp)
                    }
                }
            },
            trailingContent = { Spacer(Modifier.size(48.dp)) },
        )
    }
}
