package com.newoether.agora.ui.onboarding

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.data.LocalModelResult
import kotlinx.coroutines.launch
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.settings.LocalChatModelDraft
import com.newoether.agora.ui.settings.LocalChatModelImports
import com.newoether.agora.ui.settings.RecommendedModelsPage
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
internal fun WelcomeRecommendations(viewModel: ChatViewModel, importing: Boolean, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.provider_save_failed)
    var saving by remember(viewModel) { mutableStateOf(false) }
    var browsing by remember(viewModel) { mutableStateOf(false) }
    FilledTonalButton(
        modifier = modifier, shape = RoundedCornerShape(50),
        enabled = !importing && !saving, onClick = { browsing = true },
    ) {
        Icon(Icons.Rounded.Download, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.gguf_recommended), Modifier.padding(vertical = 6.dp))
    }
    if (!browsing || importing) return
    val imports = remember(viewModel) { LocalChatModelImports() }
    DisposableEffect(imports) { onDispose { imports.close() } }
    Dialog(
        onDismissRequest = { browsing = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogWindowEdgeToEdge()
        RecommendedModelsPage(imports, embedding = false, onBack = { browsing = false }) { model, files ->
            if (saving) return@RecommendedModelsPage
            val config = LocalChatModelDraft(
                modelId = model.modelId, alias = model.title, modelPath = files.path, projectorPath = files.projectorPath,
            ).toConfig(null)
            saving = true
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                try {
                    val result = imports.commit(config) {
                        viewModel.settings.localModels.catalog.add(config, recommended = true)
                    }
                    if (result != LocalModelResult.SAVED) viewModel.emitSnackbar(failed)
                } finally {
                    saving = false
                }
            }
            browsing = false
        }
    }
}
