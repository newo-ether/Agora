package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.CODE_BLOCK_FONT_SIZE_PRESETS
import com.newoether.agora.data.FONT_SCALE_PERCENT_PRESETS
import com.newoether.agora.data.normalizeCodeBlockFontSizeSp
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.util.DebugLog
import java.io.IOException
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async

@Composable
internal fun UiFontSizeSlider(settings: SettingsRepository) {
    val value by settings.fontScales.uiFontScalePercent.collectAsState()
    UiFontSizeSlider(value, settings.fontScales::currentUiFontScalePercent, settings.fontScales::setUiFontScalePercent)
}

@Composable
internal fun UiFontSizeSlider(value: Int, readCurrent: suspend () -> Int, onValueChange: (Int) -> Job) {
    FontSizeSlider(
        persistedValue = value,
        readCurrent = readCurrent,
        onValueChange = onValueChange,
        presets = FONT_SCALE_PERCENT_PRESETS,
        icon = Icons.Rounded.TextFields,
        title = stringResource(R.string.ui_font_size),
        description = stringResource(R.string.ui_font_size_desc),
        formatValue = { fontScaleLabel(it) },
    )
}

@Composable
internal fun ChatFontSizeSlider(settings: SettingsRepository) {
    val value by settings.fontScales.chatFontScalePercent.collectAsState()
    FontSizeSlider(
        persistedValue = value,
        readCurrent = settings.fontScales::currentChatFontScalePercent,
        onValueChange = settings.fontScales::setChatFontScalePercent,
        presets = FONT_SCALE_PERCENT_PRESETS,
        icon = Icons.Rounded.Chat,
        title = stringResource(R.string.chat_font_size),
        description = stringResource(R.string.chat_font_size_desc),
        formatValue = { fontScaleLabel(it) },
    )
}

@Composable
internal fun CodeBlockFontSizeSlider(
    value: Int,
    readCurrent: suspend () -> Int,
    onValueChange: (Int) -> Job,
    modifier: Modifier = Modifier,
) {
    FontSizeSlider(
        persistedValue = normalizeCodeBlockFontSizeSp(value),
        readCurrent = readCurrent,
        onValueChange = onValueChange,
        presets = CODE_BLOCK_FONT_SIZE_PRESETS,
        icon = Icons.Rounded.Code,
        title = stringResource(R.string.code_block_font_size),
        description = stringResource(R.string.code_block_font_size_desc),
        formatValue = { stringResource(R.string.code_block_font_size_value, it) },
        modifier = modifier,
    )
}

@Composable
private fun fontScaleLabel(percent: Int): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { NumberFormat.getPercentInstance(locale) }
    return remember(format, percent) { format.format(percent / 100.0) }
}

@Composable
private fun FontSizeSlider(
    persistedValue: Int,
    readCurrent: suspend () -> Int,
    onValueChange: (Int) -> Job,
    presets: List<Int>,
    icon: ImageVector,
    title: String,
    description: String,
    formatValue: @Composable (Int) -> String,
    modifier: Modifier = Modifier,
) {
    val gate = remember {
        PersistedSliderFeedbackGate(initialPersisted = persistedValue, toDisplay = { it })
    }
    val scope = rememberCoroutineScope()
    var savedValue by remember { mutableIntStateOf(persistedValue) }
    var pendingWrite by remember { mutableStateOf<Deferred<Boolean>?>(null) }
    LaunchedEffect(persistedValue, pendingWrite) {
        val write = pendingWrite
        val failed = write?.await() == false
        if (pendingWrite != write) return@LaunchedEffect
        // A completed reversal can still receive the first write's echo. Check unexpected values against DataStore.
        val current = if (failed || (write == null && persistedValue != savedValue)) {
            try {
                readCurrent()
            } catch (error: IOException) {
                DebugLog.w("FontSizeSlider", "Failed to read the saved font size", error)
                savedValue
            }
        } else savedValue
        if (pendingWrite != write) return@LaunchedEffect
        if (failed) gate.cancelPendingWrite()
        savedValue = current
        pendingWrite = null
        gate.reconcile(current)
    }
    val valueText = formatValue(gate.displayed)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp).size(24.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.End).padding(top = 8.dp),
                )
                Slider(
                    value = gate.displayed.toFloat(),
                    onValueChange = { gate.updateFromGesture(it.roundToInt()) },
                    onValueChangeFinished = {
                        val selected = gate.displayed
                        gate.expectPersisted(selected)
                        // Submit every gesture immediately, even a retry while a failed save is being read back.
                        val save = onValueChange(selected)
                        val previous = pendingWrite
                        // Record successes in submission order even when a newer gesture replaces the effect.
                        pendingWrite = scope.async {
                            previous?.join()
                            save.join()
                            if (!save.isCancelled) savedValue = selected
                            !save.isCancelled
                        }
                    },
                    valueRange = presets.first().toFloat()..presets.last().toFloat(),
                    steps = presets.size - 2,
                    modifier = modifier.fillMaxWidth().semantics {
                        contentDescription = title
                        stateDescription = valueText
                    },
                )
            }
        }
    }
}
