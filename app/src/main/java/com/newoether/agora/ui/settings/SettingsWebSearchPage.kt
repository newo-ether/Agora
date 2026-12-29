package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.newoether.agora.data.WebSearchKeyEditor
import com.newoether.agora.util.Constants
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.delay
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.ui.components.SecretVisibilityToggle
import com.newoether.agora.ui.components.rememberSecretVisible
import com.newoether.agora.ui.components.secretVisualTransformation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsWebSearchPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val webSearchEnabled by viewModel.settings.webSearch.webSearchEnabled.state.collectAsState()
    val webSearchProvider by viewModel.settings.webSearch.webSearchProvider.state.collectAsState()
    val keys by viewModel.settings.webSearch.keyEditor.collectAsState(WebSearchKeyEditor())
    val webSearchNumResults by viewModel.settings.webSearch.webSearchNumResults.state.collectAsState()
    val webSearchBaseUrl by viewModel.settings.webSearch.baseUrl.collectAsState()
    var showProviderDialog by remember { mutableStateOf(false) }
    var editedKey by remember(webSearchProvider) { mutableStateOf<String?>(null) }
    val apiKeyText = editedKey ?: keys.separate[webSearchProvider].orEmpty()
    val resultCountGate = remember {
        PersistedSliderFeedbackGate(
            initialPersisted = webSearchNumResults,
            toDisplay = Int::toFloat,
        )
    }
    LaunchedEffect(webSearchNumResults) { resultCountGate.reconcile(webSearchNumResults) }

    // No-op bring-into-view to prevent auto-scrolling on text field focus
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()

    CollapsingSettingsScaffold(
        title = stringResource(R.string.web_search_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("web-search.md") }
    ) {
            SettingsGroupColumn {
                SettingsGroup(title = stringResource(R.string.web_search_title), items = buildList {
                    add {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.web_search_enable)) },
                            supportingContent = { Text(stringResource(R.string.web_search_enable_desc)) },
                            leadingContent = { Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                Switch(checked = webSearchEnabled, onCheckedChange = { viewModel.settings.webSearch.webSearchEnabled.set(it) })
                            },
                            modifier = Modifier.clickable { viewModel.settings.webSearch.webSearchEnabled.set(!webSearchEnabled) }
                        )
                    }

                    if (webSearchEnabled) {
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.web_search_provider_label)) },
                                supportingContent = {
                                    Text(
                                        when (webSearchProvider) {
                                            "searxng" -> stringResource(R.string.web_search_searxng)
                                            "kagi" -> stringResource(R.string.web_search_kagi)
                                            "serper" -> stringResource(R.string.web_search_serper)
                                            "tavily" -> stringResource(R.string.web_search_tavily)
                                            "exa" -> stringResource(R.string.web_search_exa)
                                            "deepseek" -> stringResource(R.string.web_search_deepseek)
                                            "duckduckgo" -> stringResource(R.string.web_search_duckduckgo)
                                            else -> stringResource(R.string.web_search_brave)
                                        }
                                    )
                                },
                                leadingContent = { Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.primary) },
                                modifier = Modifier.clickable { showProviderDialog = true }
                            )
                        }

                        if (webSearchProvider == "deepseek") {
                            add {
                                DeepSeekSearchKeyRow(keys.useDeepSeek, keys.hasDeepSeek) {
                                    viewModel.settings.webSearch.setUseDeepSeekSearchKey(it)
                                }
                            }
                        }
                        if (webSearchProvider != "searxng" && webSearchProvider != "duckduckgo" &&
                            !(webSearchProvider == "deepseek" && keys.useDeepSeek)) {
                            add {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                stringResource(
                                                    when (webSearchProvider) {
                                                        "kagi" -> R.string.web_search_kagi_key
                                                        "serper" -> R.string.web_search_serper_key
                                                        "tavily" -> R.string.web_search_tavily_key
                                                        "exa" -> R.string.web_search_exa_key
                                                        "deepseek" -> R.string.web_search_deepseek_key
                                                        else -> R.string.web_search_brave_key
                                                    }
                                                ),
                                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface
                                            )
                                            var keyVisible by key(webSearchProvider) { rememberSecretVisible() }
                                            Box(modifier = Modifier.noOpBringIntoView().padding(top = 8.dp)) {
                                                OutlinedTextField(
                                                    value = apiKeyText,
                                                    enabled = keys.readable,
                                                    onValueChange = { editedKey = it; viewModel.settings.webSearch.setWebSearchApiKey(webSearchProvider, it) },
                                                    placeholder = {
                                                        Text(
                                                            stringResource(
                                                                when (webSearchProvider) {
                                                                    "kagi" -> R.string.web_search_kagi_key_hint
                                                                    "serper" -> R.string.web_search_serper_key_hint
                                                                    "tavily" -> R.string.web_search_tavily_key_hint
                                                                    "exa" -> R.string.web_search_exa_key_hint
                                                                    "deepseek" -> R.string.web_search_deepseek_key_hint
                                                                    else -> R.string.web_search_brave_key_hint
                                                                }
                                                            )
                                                        )
                                                    },
                                                    visualTransformation = secretVisualTransformation(keyVisible),
                                                    trailingIcon = { SecretVisibilityToggle(keyVisible) { keyVisible = !keyVisible } },
                                                    shape = RoundedCornerShape(16.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (webSearchProvider == "searxng") {
                            add {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Icon(painter = painterResource(id = com.newoether.agora.R.drawable.link_24), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(stringResource(R.string.web_search_searxng_url), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                                            val search = viewModel.settings.webSearch
                                            val address = remember(search) { WebSearchAddressDraft(webSearchBaseUrl) }
                                            LaunchedEffect(webSearchBaseUrl) { address.accept(webSearchBaseUrl) }
                                            LaunchedEffect(address.input.text) {
                                                delay(500)
                                                address.save(search::setAddress)
                                            }
                                            DisposableEffect(address) {
                                                onDispose { address.save(search::setAddress) }
                                            }
                                            Box(modifier = Modifier.noOpBringIntoView().padding(top = 8.dp)) {
                                                OutlinedTextField(
                                                    state = address.input,
                                                    placeholder = { Text(stringResource(R.string.web_search_searxng_url_hint)) },
                                                    shape = RoundedCornerShape(16.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                )
                                            }
                                            Text(
                                                stringResource(R.string.web_search_searxng_fallback_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                modifier = Modifier.padding(top = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                })

                if (webSearchEnabled) {
                    SettingsGroup(title = stringResource(R.string.web_search_advanced), items = buildList {
                        add {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(Icons.Rounded.Tune, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            stringResource(R.string.web_search_num_results),
                                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            stringResource(
                                                R.string.web_search_num_results_desc,
                                                resultCountGate.displayed.toInt(),
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                        Slider(
                                            value = resultCountGate.displayed,
                                            onValueChange = resultCountGate::updateFromGesture,
                                            onValueChangeFinished = {
                                                val committed = resultCountGate.displayed.toInt()
                                                if (committed == webSearchNumResults) {
                                                    resultCountGate.settleWithoutWrite(
                                                        webSearchNumResults,
                                                        committed.toFloat(),
                                                    )
                                                } else {
                                                    resultCountGate.expectPersisted(
                                                        committed,
                                                        committed.toFloat(),
                                                    )
                                                    viewModel.settings
                                                        .webSearch.webSearchNumResults.set(committed)
                                                }
                                            },
                                            valueRange = 1f..10f,
                                            steps = 8,
                                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    })
                }
            }

            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }

    if (showProviderDialog) {
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showProviderDialog = false },
            title = { Text(stringResource(R.string.web_search_select_provider), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    val providers = listOf(
                        "duckduckgo" to R.string.web_search_duckduckgo,
                        "brave" to R.string.web_search_brave,
                        "kagi" to R.string.web_search_kagi,
                        "serper" to R.string.web_search_serper,
                        "tavily" to R.string.web_search_tavily,
                        "exa" to R.string.web_search_exa,
                        "deepseek" to R.string.web_search_deepseek,
                        "searxng" to R.string.web_search_searxng
                    )
                    providers.forEach { (key, labelRes) ->
                        SettingsItem(
                            headlineContent = { Text(stringResource(labelRes), fontWeight = if (webSearchProvider == key) FontWeight.Bold else FontWeight.Normal) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        when (key) {
                                            "brave" -> R.string.web_search_brave_desc
                                            "kagi" -> R.string.web_search_kagi_desc
                                            "serper" -> R.string.web_search_serper_desc
                                            "tavily" -> R.string.web_search_tavily_desc
                                            "exa" -> R.string.web_search_exa_desc
                                            "deepseek" -> R.string.web_search_deepseek_desc
                                            "searxng" -> R.string.web_search_searxng_desc
                                            "duckduckgo" -> R.string.web_search_duckduckgo_desc
                                            else -> R.string.web_search_brave_desc
                                        }
                                    )
                                )
                            },
                            leadingContent = {
                                RadioButton(
                                    selected = webSearchProvider == key,
                                    onClick = {
                                        viewModel.settings.webSearch.webSearchProvider.set(key)
                                        showProviderDialog = false
                                    }
                                )
                            },
                            modifier = Modifier.optionClickable {
                                viewModel.settings.webSearch.webSearchProvider.set(key)
                                showProviderDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProviderDialog = false }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }
}

@Composable
internal fun DeepSeekSearchKeyRow(checked: Boolean, available: Boolean, onChange: (Boolean) -> Unit) {
    val enabled = available || checked
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.embedding_use_saved_key, Constants.PROVIDER_DEEPSEEK)) },
        supportingContent = {
            Text(stringResource(if (available) R.string.speech_use_saved_key_desc else R.string.no_api_key_configured))
        },
        leadingContent = { Icon(Icons.Rounded.VpnKey, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked = checked, enabled = enabled, onCheckedChange = null) },
        modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    )
}

/** Keep the cursor and any edits typed while a previous save is still being published. */
internal class WebSearchAddressDraft(initial: String) {
    val input = TextFieldState(initial)
    private var persisted = initial
    private val pending = mutableListOf<String>()

    fun save(write: (String, String) -> Unit) {
        val expected = pending.lastOrNull() ?: persisted
        val edited = input.text.toString()
        if (edited == expected) return
        pending += edited
        write(expected, edited)
    }

    fun accept(address: String) {
        if (address == persisted) return
        persisted = address
        val acknowledged = pending.indexOf(address)
        if (acknowledged >= 0) {
            pending.subList(0, acknowledged + 1).clear()
        } else {
            pending.clear()
            if (input.text.toString() != address) input.edit { replace(0, length, address) }
        }
    }
}
