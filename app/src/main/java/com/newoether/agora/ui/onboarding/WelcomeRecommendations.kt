package com.newoether.agora.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.newoether.agora.ui.settings.LocalChatModelDraft
import com.newoether.agora.ui.settings.LocalChatModelImports
import com.newoether.agora.ui.settings.RecommendedModels
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
internal fun WelcomeRecommendations(viewModel: ChatViewModel, importing: Boolean) {
    val imports = remember(viewModel) { LocalChatModelImports() }
    DisposableEffect(imports) { onDispose { imports.close() } }
    RecommendedModels(imports, onboarding = true, enabled = !importing) { model, path ->
        val manager = viewModel.modelManager
        var id = model.modelId
        var suffix = 2
        while (manager.isLocalModelIdTaken(id)) id = "${model.modelId}-${suffix++}"
        val draft = LocalChatModelDraft(modelId = id, alias = model.title, modelPath = path)
        manager.addLocalChatModel(draft.toConfig(null))
        imports.transfer(path)
    }
}
