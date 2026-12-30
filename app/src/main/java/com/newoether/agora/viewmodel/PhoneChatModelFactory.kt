package com.newoether.agora.viewmodel

import android.content.Context
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.SnackbarEvent
import kotlinx.coroutines.CoroutineScope

/** Editor and discovery use the same process registry and provider stores. */
internal class PhoneChatModelFactory(
    val registry: ProviderRegistry,
    private val settingsManager: SettingsManager,
) {
    fun editor(
        conversations: ConversationRepository,
        settings: SettingsRepository,
        scope: CoroutineScope,
        selectReplacement: (String, String?) -> Unit,
    ) = CustomModelConfigurationController(
        providers = settingsManager.providerEditorStore,
        conversations = conversations,
        models = settingsManager.modelPreferenceStore,
        providerSettings = settings.providers,
        scope = scope,
        onModelReferenceReplaced = selectReplacement,
    )

    fun discovery(
        context: Context,
        scope: CoroutineScope,
        notify: suspend (SnackbarEvent) -> Unit,
    ) = ProviderModelSyncUiAdapter(
        controller = ProviderModelSyncController(registry, settingsManager.providerCatalog, scope),
        text = context.providerModelSyncUiText(),
        publishMessage = { notify(SnackbarEvent(it)) },
    )
}
