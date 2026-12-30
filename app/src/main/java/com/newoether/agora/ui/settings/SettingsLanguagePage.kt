package com.newoether.agora.ui.settings

import android.app.ActivityOptions
import androidx.compose.foundation.clickable
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.newoether.agora.R
import com.newoether.agora.viewmodel.ChatViewModel

private data class LanguageOption(val code: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsLanguagePage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val appLanguage by viewModel.settings.application.appLanguage.collectAsState()
    val activity = LocalActivity.current
    val lifetime = LocalLifecycleOwner.current.lifecycleScope

    val restartMessage = stringResource(R.string.language_restart_message)
    val restartAction = stringResource(R.string.language_restart_action)

    val languages = listOf(
        LanguageOption("system", stringResource(R.string.language_system_default)),
        LanguageOption("en", "English"),
        LanguageOption("zh", "简体中文"),
        LanguageOption("zh-Hant", "繁體中文"),
        LanguageOption("es", "Español"),
        LanguageOption("fr", "Français"),
        LanguageOption("de", "Deutsch"),
        LanguageOption("ru", "Русский"),
        LanguageOption("pt-BR", "Português (Brasil)"),
        LanguageOption("ja", "日本語"),
        LanguageOption("ko", "한국어"),
        LanguageOption("ar", "العربية"),
        LanguageOption("vi", "Tiếng Việt"),
        LanguageOption("pl", "Polski")
    )

    fun changeLanguage(code: String) {
        val application = viewModel.settings.application
        if (code == application.selectedLanguage()) return
        val write = application.setAppLanguage(code)
        lifetime.launch {
            write.join()
            if (write.isCancelled || application.selectedLanguage() != code) return@launch
            viewModel.emitSnackbar(message = restartMessage, actionLabel = restartAction) {
                if (activity != null && !activity.isFinishing && !activity.isDestroyed &&
                    application.selectedLanguage() == code) {
                    val fade = ActivityOptions.makeCustomAnimation(
                        activity, android.R.anim.fade_in, android.R.anim.fade_out,
                    )
                    activity.finish()
                    activity.startActivity(activity.intent, fade.toBundle())
                }
            }
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.language_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.language_title),
                items = languages.map { lang ->
                    {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { changeLanguage(lang.code) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = appLanguage == lang.code,
                                onClick = { changeLanguage(lang.code) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                lang.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (appLanguage == lang.code) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            )
        }
    }
}
