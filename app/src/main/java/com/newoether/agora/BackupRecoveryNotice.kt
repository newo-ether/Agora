package com.newoether.agora

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.newoether.agora.data.AutoBackupManager
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Dismiss leaves automatic backup paused; the user can import first and review on next launch. */
@Composable
internal fun BackupRecoveryNotice(manager: AutoBackupManager) {
    var show by remember(manager) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(manager) {
        try {
            show = manager.recoveryPending()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("AutoBackup", "Could not inspect previous archives", error)
        }
    }
    if (!show) return
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(stringResource(R.string.auto_backup_title)) },
        text = { Text(stringResource(if (failed) R.string.onboarding_save_failed else R.string.backup_recovery_notice)) },
        dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.backup_keep_paused)) } },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        manager.resumeAfterReview()
                        show = false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    }
                }
            }) { Text(stringResource(R.string.backup_resume)) }
        },
    )
}
