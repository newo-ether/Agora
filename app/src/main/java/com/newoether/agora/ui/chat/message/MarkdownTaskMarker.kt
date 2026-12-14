package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp

@Composable
internal fun MarkdownTaskMarker(checked: Boolean) {
    Checkbox(
        checked = checked,
        onCheckedChange = null,
        // Match the first line's optical center without shifting wraps or list spacing.
        modifier = Modifier.offset(y = (-2).dp).padding(end = 4.dp).semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
    )
}
