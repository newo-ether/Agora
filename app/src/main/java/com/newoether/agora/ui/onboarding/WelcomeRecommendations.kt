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
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.settings.LocalChatModelDraft
import com.newoether.agora.ui.settings.LocalChatModelImports
import com.newoether.agora.ui.settings.RecommendedModelsPage
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
internal fun WelcomeRecommendations(viewModel: ChatViewModel, importing: Boolean, modifier: Modifier) {
    var browsing by remember(viewModel) { mutableStateOf(false) }
    FilledTonalButton(
        modifier = modifier, shape = RoundedCornerShape(50),
        enabled = !importing, onClick = { browsing = true },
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
            val manager = viewModel.modelManager
            var id = model.modelId
            var suffix = 2
            while (manager.isLocalModelIdTaken(id)) id = "${model.modelId}-${suffix++}"
            val draft = LocalChatModelDraft(
                modelId = id, alias = model.title, modelPath = files.path, projectorPath = files.projectorPath,
            )
            manager.addLocalChatModel(draft.toConfig(null))
            imports.transfer(files.path, files.projectorPath)
            browsing = false
        }
    }
}
