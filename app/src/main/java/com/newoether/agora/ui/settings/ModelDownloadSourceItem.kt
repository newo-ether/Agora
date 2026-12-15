package com.newoether.agora.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.data.ModelDownloadSource

@Composable
internal fun ModelDownloadSourceItem(
    source: ModelDownloadSource,
    onSourceChange: (ModelDownloadSource) -> Unit,
) {
    SpeechDropdownItem(
        title = stringResource(R.string.speech_download_source),
        description = stringResource(R.string.speech_download_source_desc),
        icon = Icons.Rounded.Public,
        selectedLabel = source.label,
        options = ModelDownloadSource.entries.map { it.id to it.label },
        selectedKey = source.id,
        onSelect = { onSourceChange(ModelDownloadSource.fromId(it)) },
    )
}
