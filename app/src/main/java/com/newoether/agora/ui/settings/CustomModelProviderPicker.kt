package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomModelProviderPicker(
    customProviders: List<com.newoether.agora.data.CustomProviderConfig>,
    customModelProvider: String,
    customModelProviderMenuExpanded: Boolean,
    providerChoices: List<String>,
    onExpandedChange: (Boolean) -> Unit,
    onProviderChange: (String) -> Unit,
) {
    ExposedDropdownMenuBox(
        expanded = customModelProviderMenuExpanded,
        onExpandedChange = { onExpandedChange(it) },
    ) {
        OutlinedTextField(
            value = providerLabel(customModelProvider, customProviders),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.embedding_provider_label)) },
            leadingIcon = {
                val iconRes = providerIcon(customModelProvider)
                if (iconRes != 0) {
                    Icon(
                        painterResource(iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(Icons.Rounded.Api, contentDescription = null)
                }
            },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(
                    expanded = customModelProviderMenuExpanded
                )
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .menuAnchor(
                    type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                    enabled = true,
                )
                .fillMaxWidth(),
        )
        AgoraExposedDropdownMenu(
            expanded = customModelProviderMenuExpanded,
            onDismissRequest = {
                onExpandedChange(false)
            },
            matchAnchorWidth = false,
        ) {
            providerChoices.forEach { providerName ->
                AgoraDropdownMenuItem(
                    text = { Text(providerLabel(providerName, customProviders)) },
                    onClick = {
                        onProviderChange(providerName)
                        onExpandedChange(false)
                    },
                    leadingIcon = {
                        val iconRes = providerIcon(providerName)
                        if (iconRes != 0) {
                            Icon(
                                painterResource(iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Api,
                                contentDescription = null,
                            )
                        }
                    },
                )
            }
        }
    }
}
