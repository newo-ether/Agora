package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.ui.components.SecretVisibilityToggle
import com.newoether.agora.ui.components.rememberSecretVisible
import com.newoether.agora.ui.components.secretVisualTransformation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsProxyPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val enabled by viewModel.settings.proxy.proxyEnabled.state.collectAsState()
    val type by viewModel.settings.proxy.proxyType.state.collectAsState()
    val host by viewModel.settings.proxy.proxyHost.state.collectAsState()
    val port by viewModel.settings.proxy.proxyPort.state.collectAsState()
    val username by viewModel.settings.proxy.proxyUsername.state.collectAsState()
    val password by viewModel.settings.proxy.proxyPassword.state.collectAsState()
    val bypass by viewModel.settings.proxy.proxyBypass.state.collectAsState()
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()

    val proxyTypes = listOf("http" to "HTTP", "https" to "HTTPS", "socks5" to "SOCKS5")

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_proxy),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("proxy.md") }
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_proxy),
                items = buildList {
                    add {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.proxy_enable)) },
                            supportingContent = { Text(stringResource(R.string.proxy_enable_desc)) },
                            leadingContent = { Icon(Icons.Rounded.Lan, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                Switch(checked = enabled, onCheckedChange = { viewModel.settings.proxy.proxyEnabled.set(it) })
                            },
                            modifier = Modifier.clickable { viewModel.settings.proxy.proxyEnabled.set(!enabled) }
                        )
                    }
                    if (enabled) {
                        // Type selector
                        add {
                            SettingsIconContent(icon = Icons.Rounded.Lan) {
                                Text(
                                    stringResource(R.string.proxy_type),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(10.dp))
                                PillTabSwitcher(
                                    tabs = proxyTypes.map { it.second },
                                    selectedIndex = proxyTypes.indexOfFirst { it.first == type }.coerceAtLeast(0),
                                    onSelect = { viewModel.settings.proxy.proxyType.set(proxyTypes[it].first) },
                                )
                            }
                        }
                        // Server endpoint: host + port on one row
                        add {
                            SettingsIconContent(icon = Icons.Rounded.Dns) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ProxyLabeledField(
                                        label = stringResource(R.string.proxy_host),
                                        value = host,
                                        onChange = { viewModel.settings.proxy.proxyHost.set(it) },
                                        placeholder = "127.0.0.1",
                                        modifier = Modifier.weight(2f)
                                    )
                                    ProxyLabeledField(
                                        label = stringResource(R.string.proxy_port),
                                        value = port,
                                        onChange = { viewModel.settings.proxy.proxyPort.set(it.filter { c -> c.isDigit() }) },
                                        placeholder = "7890",
                                        keyboard = KeyboardType.Number,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        // Credentials: username + password stacked in one card
                        add {
                            SettingsIconContent(icon = Icons.Rounded.Person) {
                                ProxyLabeledField(
                                    label = stringResource(R.string.proxy_username),
                                    value = username,
                                    onChange = { viewModel.settings.proxy.proxyUsername.set(it) }
                                )
                                Spacer(Modifier.height(16.dp))
                                ProxyLabeledField(
                                    label = stringResource(R.string.proxy_password),
                                    value = password,
                                    onChange = { viewModel.settings.proxy.proxyPassword.set(it) },
                                    password = true
                                )
                            }
                        }
                    }
                }
            )
            if (enabled) {
                SettingsGroup(
                    title = stringResource(R.string.proxy_bypass),
                    items = listOf({
                        SettingsIconContent(icon = Icons.AutoMirrored.Rounded.AltRoute) {
                            ProxyLabeledField(
                                label = stringResource(R.string.proxy_bypass),
                                description = stringResource(R.string.proxy_bypass_desc),
                                value = bypass,
                                onChange = { viewModel.settings.proxy.proxyBypass.set(it) },
                                singleLine = false
                            )
                        }
                    })
                )
            }
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

/** A labeled outlined field (no icon, no outer padding) for composing inside a
 *  [SettingsIconContent]:
 *  a [bodyLarge]/Medium label, an optional description, then an outlined field with body text. */
@Composable
private fun ProxyLabeledField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    singleLine: Boolean = true
) {
    var draft by remember { mutableStateOf(value) }
    var secretVisible by rememberSecretVisible()
    LaunchedEffect(value) { if (value != draft) draft = value }
    Column(modifier = modifier) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
        if (description != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(modifier = Modifier.noOpBringIntoView().padding(top = 8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it; onChange(it) },
                placeholder = placeholder?.let { ph -> { Text(ph, style = MaterialTheme.typography.bodyMedium) } },
                singleLine = singleLine,
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                visualTransformation = if (password) secretVisualTransformation(secretVisible) else VisualTransformation.None,
                trailingIcon = if (password) {
                    { SecretVisibilityToggle(secretVisible) { secretVisible = !secretVisible } }
                } else {
                    null
                },
                shape = RoundedCornerShape(16.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
