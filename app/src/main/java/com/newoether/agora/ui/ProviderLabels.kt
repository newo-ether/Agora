package com.newoether.agora.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.accountLabel
import com.newoether.agora.data.modelDisplayName

@Composable
internal fun providerLabel(reference: String, custom: List<CustomProviderConfig> = emptyList()): String =
    if (custom.any { it.name == reference }) reference
    else accountLabel(reference, stringResource(R.string.provider_account_name))

@Composable
internal fun modelLabel(
    id: String,
    aliases: Map<String, String>,
    providers: List<CustomProviderConfig>,
    showProvider: Boolean,
): String = modelDisplayName(id, aliases, providers, showProvider, stringResource(R.string.provider_account_name))
