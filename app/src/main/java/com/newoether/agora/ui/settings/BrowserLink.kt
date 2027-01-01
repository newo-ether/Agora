package com.newoether.agora.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.newoether.agora.R

/** For public help links only. OAuth and credential-bearing URLs have separate ownership. */
@Composable
internal fun rememberBrowserLink(): (String) -> Unit {
    val context = LocalContext.current
    var unavailable by remember { mutableStateOf<String?>(null) }
    unavailable?.let { url ->
        var failed by remember(url) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { unavailable = null },
            title = { Text(stringResource(R.string.browser_unavailable), fontWeight = FontWeight.Bold) },
            text = {
                val message = if (failed) stringResource(R.string.browser_copy_failed) + "\n\n" else ""
                Text(message + url, Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        if (clipboard == null) failed = true else {
                            clipboard.setPrimaryClip(ClipData.newPlainText(null, url))
                            unavailable = null
                        }
                    } catch (_: SecurityException) {
                        failed = true
                    } catch (_: IllegalStateException) {
                        failed = true
                    }
                }) { Text(stringResource(R.string.browser_copy_link)) }
            },
            dismissButton = {
                TextButton(onClick = { unavailable = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    return remember(context) {
        { url: String ->
            // A resolver check can miss installed browsers or race their removal.
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                unavailable = url
            } catch (_: SecurityException) {
                unavailable = url
            }
        }
    }
}
