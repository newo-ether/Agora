package com.newoether.agora.ui.onboarding

import com.newoether.agora.auth.accountError
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import com.newoether.agora.ui.icons.LocalModelIcon
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.auth.OAuthAccountState
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.ui.components.CustomEndpointProtocolSelector
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.util.Constants
import com.newoether.agora.ui.components.SecretVisibilityToggle
import com.newoether.agora.ui.components.secretVisualTransformation

// Start with the four options that work without an API key, then hosted APIs and servers.
internal val onboardingProviders = listOf(
    Constants.PROVIDER_CHATGPT, Constants.PROVIDER_DEEPSEEK_ACCOUNT,
    Constants.PROVIDER_OPENCODE_ACCOUNT, Constants.PROVIDER_LOCAL,
    Constants.PROVIDER_OPENAI, Constants.PROVIDER_GOOGLE, Constants.PROVIDER_ANTHROPIC,
    Constants.PROVIDER_DEEPSEEK, Constants.PROVIDER_QWEN, Constants.PROVIDER_GROQ,
    Constants.PROVIDER_OPEN_ROUTER, Constants.PROVIDER_OPENCODE_GO, Constants.PROVIDER_OLLAMA,
)

@Composable
internal fun ProviderPage(providers: List<String>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier, configuredProviders: Set<String> = emptySet()) {
    val scrollState = rememberScrollState()
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Surface(
        modifier = modifier.heightIn(max = 340.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp
    ) {
        Box(Modifier.fillMaxWidth().drawBehind {
            if (scrollState.maxValue > 0) {
                val progress = (scrollState.value.toFloat() / scrollState.maxValue).coerceIn(0f, 1f)
                val barW = 4.dp.toPx()
                val barX = size.width - barW - 8.dp.toPx()
                val barH = size.height - 40.dp.toPx()
                val barY = 20.dp.toPx()
                drawRoundRect(trackColor, topLeft = Offset(barX, barY), size = Size(barW, barH), cornerRadius = CornerRadius(2.dp.toPx()))
                val thumbH = barH * 0.35f
                val thumbY = barY + (barH - thumbH) * progress
                drawRoundRect(thumbColor, topLeft = Offset(barX, thumbY), size = Size(barW, thumbH), cornerRadius = CornerRadius(2.dp.toPx()))
            }
        }) {
            Column(Modifier.verticalScroll(scrollState)) {
                Spacer(Modifier.height(10.dp))
            providers.forEach { p ->
                val iconRes = providerIcon(p)
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp).clip(RoundedCornerShape(28.dp)).clickable { onSelect(p) }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected == p, onClick = { onSelect(p) })
                    Spacer(Modifier.width(8.dp))
                    when {
                        iconRes != 0 -> Icon(painterResource(iconRes), null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                        p == Constants.PROVIDER_LOCAL -> Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                        else -> Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(providerLabel(p), style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (selected == p) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
                Spacer(Modifier.height(10.dp))
        }
        }
    }
}

@Composable
private fun OnboardingProviderCard(
    provider: String?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Surface(modifier, RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
        Column(Modifier.padding(32.dp).fillMaxWidth().clearFocusOnTap()) {
            if (provider != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val icon = providerIcon(provider)
                    val size = Modifier.size(36.dp)
                    when {
                        icon != 0 -> Icon(painterResource(icon), null, modifier = size)
                        provider == Constants.PROVIDER_LOCAL -> Icon(LocalModelIcon, null, modifier = size)
                        else -> Icon(Icons.Rounded.Api, null, modifier = size)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(providerLabel(provider), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(20.dp))
            }
            content()
        }
    }
}

@Composable
internal fun OnboardingAccountPage(
    provider: String,
    state: OAuthAccountState,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OnboardingProviderCard(provider, modifier.verticalScroll(rememberScrollState())) {
        val status = when {
            state.userCode != null -> stringResource(R.string.opencode_device_code, state.userCode)
            state.busy -> stringResource(R.string.provider_account_waiting)
            state.signedIn -> state.account ?: stringResource(R.string.provider_account_signed_in)
            else -> null
        }
        if (status != null) {
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        if (!state.busy) state.error?.let {
            Text(LocalContext.current.resources.accountError(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
        }
        val button = Modifier.fillMaxWidth()
        when {
            state.busy -> OutlinedButton(onClick = onCancel, modifier = button) {
                MotionAwareCircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.cancel), modifier = Modifier.padding(vertical = 6.dp))
            }
            state.signedIn -> OutlinedButton(onClick = onSignOut, modifier = button) {
                Text(stringResource(R.string.provider_account_sign_out), modifier = Modifier.padding(vertical = 6.dp))
            }
            else -> Button(onClick = onSignIn, modifier = button) {
                Text(stringResource(R.string.provider_account_sign_in), modifier = Modifier.padding(vertical = 6.dp))
            }
        }
    }
}

@Composable
internal fun ApiKeyPage(
    provider: String?, isCustom: Boolean, apiKeyText: String, onApiKeyChange: (String) -> Unit,
    baseUrlText: String, onBaseUrlChange: (String) -> Unit,
    customProtocol: CustomEndpointProtocol,
    onCustomProtocolChange: (CustomEndpointProtocol) -> Unit,
    apiKeyVisible: Boolean, onToggleVisibility: () -> Unit,
    isImporting: Boolean, onImportGGUF: () -> Unit, modifier: Modifier,
    localModels: List<LocalChatModelConfig> = emptyList(),
    recommended: @Composable (Modifier) -> Unit = {},
) {
    OnboardingProviderCard(provider, modifier) {
        if (provider == null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.onboarding_no_provider), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (provider == Constants.PROVIDER_LOCAL) {
            val label = if (isImporting) stringResource(R.string.onboarding_importing)
                else localModels.lastOrNull()?.alias ?: stringResource(R.string.onboarding_import_gguf)
            val modelButton = Modifier.fillMaxWidth()
            recommended(modelButton)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onImportGGUF, modifier = modelButton, shape = RoundedCornerShape(50), enabled = !isImporting) {
                Text(label, modifier = Modifier.padding(vertical = 6.dp))
            }
        } else if (provider == Constants.PROVIDER_OLLAMA) {
            OutlinedTextField(
                value = apiKeyText, onValueChange = onApiKeyChange, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.onboarding_ollama_hint)) },
                singleLine = true, shape = RoundedCornerShape(50)
            )
        } else if (isCustom) {
            CustomEndpointProtocolSelector(
                selected = customProtocol,
                onSelected = onCustomProtocolChange,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = baseUrlText, onValueChange = onBaseUrlChange, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.onboarding_custom_base_url_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true, shape = RoundedCornerShape(50)
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = apiKeyText, onValueChange = onApiKeyChange, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.onboarding_api_key_hint)) },
                visualTransformation = secretVisualTransformation(apiKeyVisible),
                trailingIcon = { SecretVisibilityToggle(apiKeyVisible, onToggleVisibility) },
                singleLine = true, shape = RoundedCornerShape(50)
            )
        } else {
            OutlinedTextField(
                value = apiKeyText, onValueChange = onApiKeyChange, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.onboarding_api_key_hint)) },
                visualTransformation = secretVisualTransformation(apiKeyVisible),
                trailingIcon = { SecretVisibilityToggle(apiKeyVisible, onToggleVisibility) },
                singleLine = true, shape = RoundedCornerShape(50)
            )
        }
    }
}
