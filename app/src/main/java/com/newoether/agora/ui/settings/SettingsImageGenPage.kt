package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.ImagesSettings
import com.newoether.agora.data.repository.ModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.model.ModelId
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.util.Constants
import com.newoether.agora.util.noOpBringIntoView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Substrings that identify text-to-image models across the major families/vendors. Aims for ~90%
 * coverage of models commonly exposed by OpenAI-compatible providers and aggregators. Matched
 * case-insensitively against the bare model id (provider prefix stripped). The picker also offers a
 * "show all" escape hatch, so a miss here is recoverable and a rare false positive is harmless.
 */
private val IMAGE_MODEL_KEYWORDS = listOf(
    // OpenAI
    "dall-e", "dalle", "gpt-image",
    // Google
    "imagen", "image-generation", "imagegeneration", "nano-banana", "flash-image", "pro-image",
    // Stability AI
    "stable-diffusion", "stablediffusion", "stable-image", "stable-cascade",
    "sdxl", "sd3", "sd-turbo", "sd1.5", "sd-1", "sd-2", "sd2.",
    // Black Forest Labs (FLUX)
    "flux", "kontext",
    // Midjourney
    "midjourney", "niji",
    // ByteDance
    "seedream", "seededit", "dreamina", "jimeng",
    // Alibaba
    "wanx", "wanxiang", "qwen-image",
    // Baidu
    "ernie-vilg", "irag",
    // Tencent
    "hunyuan-image", "hunyuan-dit", "hunyuandit",
    // Zhipu
    "cogview",
    // MiniMax
    "minimax-h3-image", "h3-image",
    // Kuaishou
    "kolors",
    // Other vendors
    "ideogram", "recraft", "playground-v", "playgroundai",
    "photon", "firefly", "titan-image", "nova-canvas",
    "kandinsky", "pixart", "wuerstchen", "deepfloyd",
    "janus", "hidream", "auraflow", "omnigen", "lumina",
    "step1x", "step-1x", "sana-",
    // popular community SD fine-tunes seen on aggregators
    "dreamshaper", "juggernaut", "epicrealism", "realistic-vision",
    "pony", "animagine", "illustrious", "noobai",
)

private fun isLikelyImageModel(modelId: String): Boolean {
    // Keep the whole id: OpenRouter variants end in `:free`, and taking the text after the first
    // colon reduced `recraft/recraft-v4.1-flash-v2:free` to `free`, hiding the free model (#220).
    val id = modelId.lowercase()
    return IMAGE_MODEL_KEYWORDS.any { id.contains(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsImageGenPage(
    images: ImagesSettings,
    models: ModelSettings,
    providers: ProviderSettings,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val enabled by images.imageGenEnabled.state.collectAsState()
    val selectedModel by images.imageGenModel.state.collectAsState()
    val size by images.imageGenSize.state.collectAsState()
    val availableModels by models.available.collectAsState()
    val customModels by models.custom.collectAsState()
    val modelAliases by models.aliases.collectAsState()
    val customProviders by providers.customProviders.collectAsState()
    var showModelDialog by remember { mutableStateOf(false) }
    var showAllModels by remember { mutableStateOf(false) }
    val showDocFab by documentation.collectAsState()

    // Source from ALL synced models plus the manually added ones (image models needn't be enabled
    // for chat). Default to the image-likely subset so the list stays short; "show all" is the escape
    // hatch for odd names. A manually added model is an explicit choice and skips the name filter.
    val allModels = remember(availableModels, customModels) {
        (availableModels.values.flatten() + customModels).distinct().sorted()
    }
    val imageModels = remember(allModels, customModels) {
        allModels.filter { isLikelyImageModel(it) || it in customModels }
    }
    val pickList = if (showAllModels || imageModels.isEmpty()) allModels else imageModels

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_image_gen),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("image-generation.md") }
    ) {
            SettingsGroupColumn {
                SettingsGroup(title = stringResource(R.string.settings_image_gen), items = listOf({
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.image_gen_enable)) },
                        supportingContent = { Text(stringResource(R.string.image_gen_enable_desc)) },
                        leadingContent = { Icon(Icons.Rounded.AddPhotoAlternate, null, tint = MaterialTheme.colorScheme.primary) },
                        trailingContent = {
                            Switch(checked = enabled, onCheckedChange = { images.imageGenEnabled.set(it) })
                        },
                        modifier = Modifier.clickable { images.imageGenEnabled.set(!enabled) }
                    )
                }))

                if (enabled) {
                    SettingsGroup(title = stringResource(R.string.image_gen_model), items = listOf({
                        // Only a properly prefixed "Provider:modelId" counts as a real selection;
                        // legacy/bare ids (e.g. an old "gpt-image-1") render as "no model selected".
                        val parsed = selectedModel?.takeIf { it.contains(":") }?.let { ModelId.parse(it) }
                        val displayName = selectedModel
                            ?.takeIf { parsed != null }
                            ?.let { modelAliasDisplayName(it, modelAliases, customProviders) }
                            ?: stringResource(R.string.image_gen_no_model)
                        val providerName = parsed?.let {
                            providerDisplayName(it.providerName, customProviders)
                        }
                        val iconRes = providerName?.let { providerIcon(it) } ?: 0
                        SettingsItem(
                            headlineContent = {
                                Text(displayName, color = if (parsed == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                            },
                            supportingContent = if (providerName != null) {
                                { Text(providerLabel(providerName, customProviders), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) }
                            } else null,
                            leadingContent = {
                                when {
                                    parsed == null -> Icon(Icons.Rounded.Layers, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                                    providerName.equals(Constants.PROVIDER_LOCAL, ignoreCase = true) -> Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                    iconRes != 0 -> Icon(painterResource(iconRes), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                    else -> Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                }
                            },
                            modifier = Modifier.heightIn(min = 64.dp).clickable { showModelDialog = true }
                        )
                    }))

                    // Default size — width × height
                    SettingsGroup(title = stringResource(R.string.image_gen_size), items = listOf({
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Icon(Icons.Rounded.AspectRatio, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.image_gen_size), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                                    val parts = remember { size.split("x", "X", limit = 2) }
                                    val wState = remember { TextFieldState(parts.getOrNull(0)?.trim().orEmpty().ifEmpty { "1024" }) }
                                    val hState = remember { TextFieldState(parts.getOrNull(1)?.trim().orEmpty().ifEmpty { "1024" }) }
                                    LaunchedEffect(wState.text, hState.text) {
                                        delay(500)
                                        val w = wState.text.toString().trim()
                                        val h = hState.text.toString().trim()
                                        if (w.isNotEmpty() && h.isNotEmpty()) images.imageGenSize.set("${w}x${h}")
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).noOpBringIntoView(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            state = wState,
                                            placeholder = { Text("1024") },
                                            lineLimits = TextFieldLineLimits.SingleLine,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.weight(1f),
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        )
                                        Text("×", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                                        OutlinedTextField(
                                            state = hState,
                                            placeholder = { Text("1024") },
                                            lineLimits = TextFieldLineLimits.SingleLine,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.weight(1f),
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        )
                                    }
                                }
                            }
                        }
                    }))
                }
            }
    }

    if (showModelDialog) {
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showModelDialog = false },
            title = { Text(stringResource(R.string.image_gen_select_model), fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (imageModels.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().optionClickable { showAllModels = !showAllModels }
                        ) {
                            Checkbox(checked = showAllModels, onCheckedChange = { showAllModels = it })
                            Text(stringResource(R.string.image_gen_show_all), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (pickList.isEmpty()) {
                        Text(stringResource(R.string.transcription_no_models_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            items(pickList, key = { it }) { model ->
                            val parsed = ModelId.parse(model)
                            val displayName = modelAliasDisplayName(
                                model,
                                modelAliases,
                                customProviders,
                            )
                            SettingsItem(
                                headlineContent = { Text(displayName, fontWeight = if (selectedModel == model) FontWeight.Bold else FontWeight.Normal) },
                                supportingContent = { Text(providerLabel(providerDisplayName(parsed.providerName, customProviders), customProviders), style = MaterialTheme.typography.bodySmall) },
                                leadingContent = {
                                    RadioButton(selected = selectedModel == model, onClick = {
                                        images.imageGenModel.set(model); showModelDialog = false
                                    })
                                },
                                modifier = Modifier.optionClickable {
                                    images.imageGenModel.set(model); showModelDialog = false
                                }
                            )
                        }
                    }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showModelDialog = false }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }
}
