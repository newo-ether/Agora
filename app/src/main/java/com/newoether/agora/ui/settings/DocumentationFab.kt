package com.newoether.agora.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import java.util.Locale

internal fun documentationUrl(locale: Locale, docPath: String): String {
    val prefix = when (val language = locale.language) {
        "zh" -> if (locale.script == "Hant" ||
            (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
        ) "zh-Hant/" else "zh/"
        "es", "fr", "de", "ru", "ja", "ko", "ar", "vi", "pl" -> "$language/"
        "pt" -> "pt-BR/"
        else -> ""
    }
    return "https://newo-ether.github.io/Agora/$prefix${docPath.removeSuffix(".md")}/"
}

@Composable
fun DocumentationFab(docPath: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]

    AnimatedActionFab(
        label = stringResource(R.string.documentation),
        icon = Icons.AutoMirrored.Rounded.MenuBook,
        onClick = {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(documentationUrl(locale, docPath)))
            context.startActivity(intent)
        },
        modifier = modifier,
    )
}
