package com.newoether.agora.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.updateGenerationRetries
import com.newoether.agora.util.Constants
import com.newoether.agora.ui.common.OpenAiServiceTierControlPanel
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.ui.common.ThinkingControlPanel
import com.newoether.agora.ui.common.openAiServiceTierShortLabel
import com.newoether.agora.ui.common.thinkingControlShortLabel
import com.newoether.agora.viewmodel.ChatViewModel
import kotlin.math.roundToInt
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsGenerationPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val defaultTemperature by viewModel.settings.generation.defaultTemperature.state.collectAsState()
    val defaultMaxTokens by viewModel.settings.generation.defaultMaxTokens.state.collectAsState()
    val defaultTopP by viewModel.settings.generation.defaultTopP.state.collectAsState()
    val defaultFrequencyPenalty by viewModel.settings.generation.defaultFrequencyPenalty.state.collectAsState()
    val defaultPresencePenalty by viewModel.settings.generation.defaultPresencePenalty.state.collectAsState()
    val thinkingEnabled by viewModel.settings.generation.thinkingEnabled.state.collectAsState()
    val thinkingLevel by viewModel.settings.generation.thinkingLevel.state.collectAsState()
    val thinkingBudgetEnabled by viewModel.settings.generation.thinkingBudgetEnabled.state.collectAsState()
    val thinkingBudgetTokens by viewModel.settings.generation.thinkingBudgetTokens.state.collectAsState()
    val replayReasoningInHistory by viewModel.settings.generation.replayReasoningInHistory.state.collectAsState()
    val openAiServiceTierEnabled by
        viewModel.settings.generation.openAiServiceTierEnabled.state.collectAsState()
    val openAiServiceTier by viewModel.settings.generation.openAiServiceTier.state.collectAsState()
    val imageQuality by viewModel.settings.imageQuality.collectAsState()
    val modes by viewModel.settings.attachmentModes.collectAsState()
    val sandboxEnabled by viewModel.settings.tools.sandboxEnabled.state.collectAsState()
    val installing = viewModel.sandboxManager?.isInstallingRootfs?.collectAsState()?.value
    val available by produceState(false, sandboxEnabled, installing) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.sandboxAttachmentReady }
    }
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()

    CollapsingSettingsScaffold(
        title = stringResource(R.string.generation_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("generation.md") }
    ) {
            SettingsGroupColumn {
                // Default Thinking
                SettingsGroup(
                    title = stringResource(R.string.default_thinking),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.gen_thinking_enabled)) },
                                supportingContent = {
                                    Text(thinkingControlShortLabel(thinkingEnabled, thinkingLevel, thinkingBudgetEnabled, thinkingBudgetTokens))
                                },
                                leadingContent = {
                                    Icon(painterResource(id = R.drawable.neurology_24), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                },
                                trailingContent = {
                                    Switch(checked = thinkingEnabled, onCheckedChange = { viewModel.settings.generation.thinkingEnabled.set(it) })
                                },
                                modifier = Modifier.clickable { viewModel.settings.generation.thinkingEnabled.set(!thinkingEnabled) }
                            )
                        },
                        {
                            ThinkingControlPanel(
                                enabled = thinkingEnabled,
                                level = thinkingLevel,
                                budgetEnabled = thinkingBudgetEnabled,
                                budgetTokens = thinkingBudgetTokens,
                                onEnabledChange = { viewModel.settings.generation.thinkingEnabled.set(it) },
                                onLevelChange = { viewModel.settings.generation.thinkingLevel.set(it) },
                                onBudgetEnabledChange = { viewModel.settings.generation.thinkingBudgetEnabled.set(it) },
                                onBudgetTokensChange = { viewModel.settings.generation.thinkingBudgetTokens.set(it) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                                showHeader = false,
                                animateSections = true
                            )
                        }
                    )
                )

                // ── Section 3: Default OpenAI service tier ──
                SettingsGroup(
                    title = stringResource(R.string.default_service_tier),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.openai_service_tier_title))
                                },
                                supportingContent = {
                                    Text(
                                        openAiServiceTierShortLabel(
                                            openAiServiceTierEnabled,
                                            openAiServiceTier,
                                        )
                                    )
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.Speed,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = openAiServiceTierEnabled,
                                        onCheckedChange =
                                            viewModel.settings.generation.openAiServiceTierEnabled::set,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.generation.openAiServiceTierEnabled.set(
                                        !openAiServiceTierEnabled,
                                    )
                                },
                            )
                        },
                        {
                            OpenAiServiceTierControlPanel(
                                enabled = openAiServiceTierEnabled,
                                tier = openAiServiceTier,
                                onEnabledChange =
                                    viewModel.settings.generation.openAiServiceTierEnabled::set,
                                onTierChange = viewModel.settings.generation.openAiServiceTier::set,
                                modifier = Modifier.padding(
                                    horizontal = 16.dp,
                                    vertical = 16.dp,
                                ),
                                showHeader = false,
                            )
                        },
                    ),
                )

                // ── Section 4: Generation Parameters ──
                SettingsGroup(
                    title = stringResource(R.string.generation_params),
                    items = listOf(
                        {
                            GenParamSlider(
                                label = stringResource(R.string.gen_temperature),
                                desc = stringResource(R.string.gen_temperature_desc),
                                value = defaultTemperature,
                                valueRange = 0f..2f,
                                format = { v -> String.format(Locale.US, "%.2f", v) },
                                onValueChange = { viewModel.settings.generation.defaultTemperature.set(it) },
                                onReset = { viewModel.settings.generation.defaultTemperature.set(null) }
                            )
                        },
                        {
                            val maxTokensPresets =
                                intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072)
                            GenParamSlider(
                                label = stringResource(R.string.gen_max_tokens),
                                desc = stringResource(R.string.gen_max_tokens_desc),
                                value = defaultMaxTokens,
                                presets = maxTokensPresets,
                                format = { it.toString() },
                                onValueChange = { viewModel.settings.generation.defaultMaxTokens.set(it) },
                                onReset = { viewModel.settings.generation.defaultMaxTokens.set(null) }
                            )
                        },
                        {
                            GenParamSlider(
                                label = stringResource(R.string.gen_top_p),
                                desc = stringResource(R.string.gen_top_p_desc),
                                value = defaultTopP,
                                valueRange = 0f..1f,
                                format = { v -> String.format(Locale.US, "%.2f", v) },
                                onValueChange = { viewModel.settings.generation.defaultTopP.set(it) },
                                onReset = { viewModel.settings.generation.defaultTopP.set(null) }
                            )
                        },
                        {
                            GenParamSlider(
                                label = stringResource(R.string.gen_frequency_penalty),
                                desc = stringResource(R.string.gen_frequency_penalty_desc),
                                value = defaultFrequencyPenalty,
                                valueRange = -2f..2f,
                                format = { v -> String.format(Locale.US, "%.2f", v) },
                                onValueChange = { viewModel.settings.generation.defaultFrequencyPenalty.set(it) },
                                onReset = { viewModel.settings.generation.defaultFrequencyPenalty.set(null) }
                            )
                        },
                        {
                            GenParamSlider(
                                label = stringResource(R.string.gen_presence_penalty),
                                desc = stringResource(R.string.gen_presence_penalty_desc),
                                value = defaultPresencePenalty,
                                valueRange = -2f..2f,
                                format = { v -> String.format(Locale.US, "%.2f", v) },
                                onValueChange = { viewModel.settings.generation.defaultPresencePenalty.set(it) },
                                onReset = { viewModel.settings.generation.defaultPresencePenalty.set(null) }
                            )
                        }
                    )
                )

                val retries by viewModel.settings.generationRetries.collectAsState()
                GenerationRetryGroup(retries) { change -> viewModel.settings.updateGenerationRetries(change) }

                AttachmentDefaultsGroup(
                    modes, sandboxEnabled, sandboxEnabled && available,
                ) { type, link -> viewModel.settings.setAttachmentMode(type, link) }

                SettingsImageQualityGroup(
                    quality = imageQuality,
                    onModeChange = { viewModel.settings.updateImageQuality(mode = it) },
                    onMaxLongEdgeChange = { viewModel.settings.updateImageQuality(customMaxLongEdge = it) },
                    onJpegQualityChange = { viewModel.settings.updateImageQuality(customJpegQuality = it) },
                )

                SettingsGroup(
                    title = stringResource(R.string.generation_api_compatibility),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.replay_reasoning_in_history))
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.replay_reasoning_in_history_desc))
                                },
                                leadingContent = {
                                    Icon(
                                        painterResource(id = R.drawable.neurology_24),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = replayReasoningInHistory,
                                        onCheckedChange = { viewModel.settings.generation.replayReasoningInHistory.set(it) }
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.generation.replayReasoningInHistory.set(!replayReasoningInHistory)
                                }
                            )
                        }
                    )
                )
            }

            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

/**
 * Generation parameter slider row.
 * Always shows the slider value. When at default, value is grey and "Default" text is shown beside it.
 * When set, value is primary-colored with a "Reset" link below the slider.
 */
@Composable
private fun GenParamSlider(
    label: String,
    desc: String,
    value: Float?,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    format: (Float) -> String,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit
) {
    val defaultSliderPos = (valueRange.start + valueRange.endInclusive) / 2f
    val sliderGate = remember(valueRange.start, valueRange.endInclusive) {
        PersistedSliderFeedbackGate(
            initialPersisted = value,
            toDisplay = { persisted -> persisted ?: defaultSliderPos },
        )
    }
    // Reset is reflected synchronously; only the DataStore write is async. justReset
    // flips the label to "not specified" immediately and is cleared once the async
    // [value] catches up (becomes null on reset, or a new value if the user re-sets).
    var justReset by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (sliderGate.reconcile(value)) justReset = false
    }
    val sliderPos = sliderGate.displayed
    val draftChangedFromDefault = kotlin.math.abs(sliderPos - defaultSliderPos) > 0.0001f
    val hasExplicitOrDraftValue = (value != null && !justReset) || draftChangedFromDefault
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                Icons.Rounded.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (!hasExplicitOrDraftValue) {
                        Text(
                            text = stringResource(R.string.gen_not_specified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    } else {
                        Text(
                            text = format(sliderPos),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = stringResource(R.string.gen_reset),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.clickable {
                                if (value == null) {
                                    sliderGate.settleWithoutWrite(null, defaultSliderPos)
                                } else {
                                    sliderGate.expectPersisted(null, defaultSliderPos)
                                }
                                justReset = true
                                onReset()
                            }
                        )
                    }
                }
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Slider(
                    value = sliderPos,
                    onValueChange = sliderGate::updateFromGesture,
                    onValueChangeFinished = {
                        val committed = sliderPos.coerceIn(valueRange.start, valueRange.endInclusive)
                        val shouldCommit = value != null || kotlin.math.abs(committed - defaultSliderPos) > 0.0001f
                        if (shouldCommit) {
                            if (value == null || kotlin.math.abs(value - committed) > 0.0001f) {
                                sliderGate.expectPersisted(committed, committed)
                                onValueChange(committed)
                            } else {
                                sliderGate.settleWithoutWrite(value, committed)
                            }
                        } else {
                            sliderGate.settleWithoutWrite(value, committed)
                        }
                    },
                    valueRange = valueRange,
                    steps = steps,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
    }
}

/** Int slider variant with discrete preset values (used for max tokens). */
@Composable
private fun GenParamSlider(
    label: String,
    desc: String,
    value: Int?,
    presets: IntArray,
    format: (Int) -> String,
    onValueChange: (Int) -> Unit,
    onReset: () -> Unit
) {
    fun toIndex(v: Int) = presets.indices.minByOrNull { kotlin.math.abs(presets[it] - v) } ?: 3
    val defaultIndex = 3.coerceIn(0, presets.lastIndex)
    val sliderGate = remember(presets) {
        PersistedSliderFeedbackGate(
            initialPersisted = value,
            toDisplay = { persisted ->
                (persisted?.let(::toIndex) ?: defaultIndex).toFloat()
            },
        )
    }
    // Reset is reflected synchronously; only the DataStore write is async (see float variant).
    var justReset by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (sliderGate.reconcile(value)) justReset = false
    }
    val sliderPos = sliderGate.displayed
    val draftIndex = sliderPos.roundToInt().coerceIn(0, presets.lastIndex)
    val hasExplicitOrDraftValue = (value != null && !justReset) || draftIndex != defaultIndex
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                Icons.Rounded.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (!hasExplicitOrDraftValue) {
                        Text(
                            text = stringResource(R.string.gen_not_specified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    } else {
                        Text(
                            text = format(presets[draftIndex]),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = stringResource(R.string.gen_reset),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.clickable {
                                if (value == null) {
                                    sliderGate.settleWithoutWrite(null, defaultIndex.toFloat())
                                } else {
                                    sliderGate.expectPersisted(null, defaultIndex.toFloat())
                                }
                                justReset = true
                                onReset()
                            }
                        )
                    }
                }
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Slider(
                    value = sliderPos,
                    onValueChange = sliderGate::updateFromGesture,
                    onValueChangeFinished = {
                        val committedIndex = sliderPos.roundToInt().coerceIn(0, presets.lastIndex)
                        val committedValue = presets[committedIndex]
                        val shouldCommit = value != null || committedIndex != defaultIndex
                        if (shouldCommit) {
                            if (value != committedValue) {
                                sliderGate.expectPersisted(
                                    committedValue,
                                    committedIndex.toFloat(),
                                )
                                onValueChange(committedValue)
                            } else {
                                sliderGate.settleWithoutWrite(value, committedIndex.toFloat())
                            }
                        } else {
                            sliderGate.settleWithoutWrite(value, committedIndex.toFloat())
                        }
                    },
                    valueRange = 0f..(presets.size - 1).toFloat(),
                    steps = presets.size - 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
    }
}
