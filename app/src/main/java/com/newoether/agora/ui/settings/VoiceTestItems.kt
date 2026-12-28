package com.newoether.agora.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.speech.LocalTtsModels
import com.newoether.agora.speech.SpeechLanguages
import com.newoether.agora.ui.icons.AgoraMicFilledIcon
import com.newoether.agora.ui.icons.VoiceWaveformIcon
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.SpeechInputState
import com.newoether.agora.viewmodel.SpeechOutputState
import java.util.Locale

/**
 * Interactive settings row for testing a speech-to-text configuration directly inside settings or
 * the recognizer editor. Handles runtime RECORD_AUDIO permission and stops cleanly on disposal.
 */
@Composable
internal fun SttTestSettingsItem(
    viewModel: ChatViewModel,
    config: SpeechRecognitionConfig?,
    ownerId: String,
    enabled: Boolean = config != null,
) {
    val context = LocalContext.current
    val speechState by viewModel.speechInput.state.collectAsState()
    val elapsedMs by viewModel.speechInput.elapsedMs.collectAsState()
    var lastResult by remember(config?.id, config?.type, config?.presetId) { mutableStateOf<String?>(null) }
    var lastError by remember(config?.id, config?.type, config?.presetId) { mutableStateOf<String?>(null) }

    val isRecording = speechState == SpeechInputState.Recording(ownerId)
    val isTranscribing = speechState == SpeechInputState.Transcribing(ownerId)
    val busyElsewhere = speechState != SpeechInputState.Idle && !isRecording && !isTranscribing
    val canStart = enabled && config != null && !busyElsewhere && !isTranscribing
    val noResultText = stringResource(R.string.speech_input_no_result)

    DisposableEffect(ownerId) {
        onDispose { viewModel.speechInput.cancel(ownerId, "settings_test_dispose") }
    }

    fun startRecording() {
        val target = config ?: return
        lastError = null
        viewModel.speechInput.startWithConfig(
            ownerId = ownerId,
            config = target,
            onAutoStop = { _, text ->
                lastResult = text
                lastError = null
            },
            onAutoEmpty = {
                lastResult = null
                lastError = noResultText
            },
            onAutoError = { detail ->
                lastError = detail
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startRecording() else viewModel.speechInput.reportPermissionDenied()
    }

    val onClick: () -> Unit = {
        when {
            isRecording -> viewModel.speechInput.finish(
                ownerId = ownerId,
                onText = { _, text ->
                    lastResult = text
                    lastError = null
                },
                onEmpty = {
                    lastResult = null
                    lastError = noResultText
                },
                onError = { detail ->
                    lastError = detail
                },
            )
            canStart -> {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) startRecording()
                else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val interactive = isRecording || canStart
    val accentTint = when {
        isRecording -> MaterialTheme.colorScheme.error
        interactive || isTranscribing -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    }

    SettingsItem(
        headlineContent = {
            val title = when {
                isRecording -> "${stringResource(R.string.speech_test_recording)} · ${formatTestElapsed(elapsedMs)}"
                isTranscribing -> stringResource(R.string.speech_test_transcribing)
                else -> stringResource(R.string.speech_test_title)
            }
            Text(
                text = title,
                color = if (interactive || isTranscribing) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        supportingContent = {
            when {
                isRecording -> Text(stringResource(R.string.speech_test_tap_to_stop))
                isTranscribing -> Text(stringResource(R.string.speech_test_please_wait))
                lastError != null -> Text(lastError!!, color = MaterialTheme.colorScheme.error)
                lastResult != null -> Text(stringResource(R.string.speech_test_result, lastResult!!))
                config == null -> Text(stringResource(R.string.speech_test_no_config))
                else -> Text(stringResource(R.string.speech_test_desc))
            }
        },
        leadingContent = {
            Icon(
                imageVector = if (isRecording) VoiceWaveformIcon else AgoraMicFilledIcon,
                contentDescription = null,
                tint = accentTint,
            )
        },
        trailingContent = {
            when {
                isTranscribing -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
                isRecording -> Icon(
                    Icons.Rounded.Stop,
                    contentDescription = stringResource(R.string.speech_input_stop),
                    tint = MaterialTheme.colorScheme.error,
                )
                else -> Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.speech_test_title),
                    tint = accentTint,
                )
            }
        },
        modifier = if (interactive) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

/**
 * Interactive settings row for auditioning a text-to-speech configuration directly inside settings
 * or the synthesizer editor. Stops preview playback automatically when leaving the page.
 */
@Composable
internal fun TtsTestSettingsItem(
    viewModel: ChatViewModel,
    config: TextToSpeechConfig?,
    previewId: String,
    enabled: Boolean = config != null,
) {
    val ttsState by viewModel.speechOutput.state.collectAsState()
    val isLoading = ttsState == SpeechOutputState.Loading(previewId)
    val isSpeaking = ttsState == SpeechOutputState.Speaking(previewId)
    val isActive = isLoading || isSpeaking
    val canStart = enabled && config != null
    val interactive = isActive || canStart
    val localizedSample = stringResource(R.string.tts_test_sample)

    DisposableEffect(previewId) {
        onDispose {
            if (viewModel.speechOutput.state.value.activeMessageId == previewId) {
                viewModel.speechOutput.stop()
            }
        }
    }

    val accentTint = if (interactive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    }

    SettingsItem(
        headlineContent = {
            val title = when {
                isLoading -> stringResource(R.string.tts_test_loading)
                isSpeaking -> stringResource(R.string.tts_test_playing)
                else -> stringResource(R.string.tts_test_title)
            }
            Text(
                text = title,
                color = if (interactive) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        supportingContent = {
            val subtitle = when {
                isActive -> stringResource(R.string.tts_test_tap_to_stop)
                config == null -> stringResource(R.string.tts_test_no_config)
                else -> stringResource(R.string.tts_test_desc)
            }
            Text(subtitle)
        },
        leadingContent = {
            Icon(
                imageVector = if (isSpeaking) VoiceWaveformIcon else Icons.Rounded.RecordVoiceOver,
                contentDescription = null,
                tint = accentTint,
            )
        },
        trailingContent = {
            when {
                isLoading -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
                isSpeaking -> Icon(
                    Icons.Rounded.Stop,
                    contentDescription = stringResource(R.string.tts_stop),
                    tint = MaterialTheme.colorScheme.primary,
                )
                else -> Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.tts_test_title),
                    tint = accentTint,
                )
            }
        },
        modifier = if (interactive) {
            Modifier.clickable {
                if (isActive) {
                    viewModel.speechOutput.stop()
                } else if (config != null) {
                    val sample = selectTtsTestSample(config, localizedSample)
                    viewModel.speechOutput.togglePreview(previewId, config, sample)
                }
            }
        } else {
            Modifier
        },
    )
}

private fun formatTestElapsed(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(Locale.US, minutes, seconds)
}

/**
 * Picks a natural two-sentence test clip matching [config]'s configured language or on-device
 * model capability so previewing a non-CJK model under a Chinese UI still speaks intelligibly.
 */
internal fun selectTtsTestSample(config: TextToSpeechConfig, localizedSample: String): String {
    val explicitLang = SpeechLanguages.primary(config.language)
    if (explicitLang.isNotEmpty()) {
        return sampleForLanguage(explicitLang) ?: localizedSample
    }
    if (config.type == SpeechEngineType.LOCAL) {
        val model = LocalTtsModels.byId(config.presetId)
        val deviceLang = SpeechLanguages.primary(Locale.getDefault().language)
        if (model != null && model.languages.isNotEmpty() && deviceLang !in model.languages) {
            val fallbackLang = if ("en" in model.languages) "en" else model.languages.first()
            return sampleForLanguage(fallbackLang) ?: localizedSample
        }
    }
    return localizedSample
}

private fun sampleForLanguage(primaryLang: String): String? = when (primaryLang) {
    "zh" -> "你好，这是 Agora 语音朗读测试。当前语音合成器已就绪，可以流畅朗读回复内容。"
    "en" -> "Hello from Agora. Your text-to-speech voice is ready to read replies aloud."
    "ja" -> "こんにちは、Agora の音声読み上げテストです。設定した音声で回答をスムーズに読み上げます。"
    "ko" -> "안녕하세요, Agora 음성 읽기 테스트입니다. 선택한 음성으로 답변을 자연스럽게 읽어 드립니다."
    "es" -> "Hola desde Agora. Tu voz de lectura ya está lista para leer las respuestas en voz alta."
    "fr" -> "Bonjour depuis Agora. Votre voix de synthèse est prête à lire les réponses à haute voix."
    "de" -> "Hallo von Agora. Deine Sprachausgabe ist bereit, Antworten flüssig vorzulesen."
    "pt" -> "Olá do Agora. Sua voz de leitura está pronta para ler as respostas em voz alta."
    "ru" -> "Привет от Agora. Синтез речи готов плавно озвучивать ответы."
    "ar" -> "مرحبًا من Agora. صوت القراءة جاهز الآن لقراءة الردود بصوت واضح."
    "vi" -> "Xin chào từ Agora. Giọng đọc của bạn đã sẵn sàng đọc to các phản hồi."
    "pl" -> "Cześć, tu Agora. Twój głos syntezy mowy jest gotowy, aby płynnie czytać odpowiedzi na głos."
    else -> null
}
