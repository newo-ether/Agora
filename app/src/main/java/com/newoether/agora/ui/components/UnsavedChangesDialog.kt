package com.newoether.agora.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.R

/**
 * Whether the current transition destination is still the active target. Transition hosts like
 * `GuardedAnimatedContent` set this to `false` for outgoing pages during their exit animation so
 * back handlers and unsaved-changes prompts cannot fire after the page has already started leaving
 * (for example, right after tapping Save).
 */
internal val LocalDestinationActive = compositionLocalOf { true }

/**
 * Wraps a page's back action for pages with an explicit Save button.
 *
 * The returned lambda leaves immediately when nothing changed. When the page
 * holds unsaved edits it shows the "Unsaved changes" dialog instead, and only
 * calls [onBack] after the user picks Discard. Use the returned lambda for the
 * top-bar back button.
 *
 * This also registers the system BackHandler, so call sites must not add their
 * own. Once [onBack] has run or [LocalDestinationActive] turns false (such as
 * leaving via Save while the exit animation is still running), the handler and
 * dialog disable themselves so a back press during the exit transition reaches
 * the parent instead of flashing the dialog.
 * [enabled] gates only the system BackHandler.
 */
@Composable
fun rememberUnsavedChangesBack(
    hasUnsavedChanges: Boolean,
    onBack: () -> Unit,
    enabled: Boolean = true,
): () -> Unit {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var left by remember { mutableStateOf(false) }
    val destinationActive = LocalDestinationActive.current
    val currentHasUnsavedChanges by rememberUpdatedState(hasUnsavedChanges)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentDestinationActive by rememberUpdatedState(destinationActive)

    fun leave() {
        if (left) return
        left = true
        currentOnBack()
    }

    if (showDialog && destinationActive && !left) {
        UnsavedChangesDialog(
            onDiscard = {
                showDialog = false
                leave()
            },
            onKeepEditing = { showDialog = false },
        )
    }

    val guardedBack = remember {
        {
            if (!left && currentDestinationActive) {
                if (currentHasUnsavedChanges) showDialog = true else leave()
            }
        }
    }
    BackHandler(enabled = enabled && destinationActive && !left, onBack = guardedBack)
    return guardedBack
}

@Composable
fun UnsavedChangesDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(R.string.unsaved_changes_title), fontWeight = FontWeight.Bold) },
        text = { Text(stringResource(R.string.unsaved_changes_message)) },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(stringResource(R.string.unsaved_changes_discard))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) {
                Text(stringResource(R.string.unsaved_changes_keep_editing))
            }
        },
    )
}
