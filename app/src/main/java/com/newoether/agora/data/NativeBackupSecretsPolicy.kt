package com.newoether.agora.data

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

internal object NativeBackupSecretsPolicy {
    suspend fun capture(
        sm: SettingsManager,
        embeddingModels: List<EmbeddingModelConfig>? = null,
        providerCredentials: ProviderCredentials? = null,
        tools: ToolArchiveSnapshot? = null,
    ): NativeBackupSecrets {
        val credentials = providerCredentials ?: sm.providerCatalog.archive.capture().credentials
        val archiveTools = tools ?: sm.toolArchive.capture()
        val shellSecrets = archiveTools.devices
            .mapNotNull { device ->
                ShellDeviceSecrets(
                    apiKey = device.apiKey,
                    sshPassword = device.sshPassword,
                    sshPrivateKey = device.sshPrivateKey,
                    sshKeyPassphrase = device.sshKeyPassphrase,
                ).takeIf {
                    it.apiKey.isNotBlank() || it.sshPassword.isNotBlank() ||
                        !it.sshPrivateKey.isNullOrBlank() || !it.sshKeyPassphrase.isNullOrBlank()
                }
                    ?.let { device.id to it }
            }
            .toMap()
        val embeddingSecrets = (embeddingModels ?: sm.search.embeddingModels.first()).uniqueRemoteModels()
            .filterValues { it.remoteApiKey.isNotBlank() }
            .mapValues { it.value.remoteApiKey }
        val mcpSecrets = archiveTools.servers
            .filter { it.headers.isNotEmpty() }
            .associate { it.id to it.headers }
        return NativeBackupSecrets(
            apiKeys = credentials.keys,
            activeApiKeyIds = credentials.activeIds,
            webSearchApiKeys = sm.webSearch.webSearchApiKeys.first(),
            proxyPassword = sm.proxy.proxyPassword.first(),
            shellDevices = shellSecrets,
            embeddingApiKeys = embeddingSecrets,
            speechRecognitionApiKeys = SpeechRecognitionPortableSettings.captureSecrets(sm.speechRecognition),
            textToSpeechApiKeys = TextToSpeechPortableSettings.captureSecrets(sm.textToSpeech),
            mcpHeaders = mcpSecrets,
        )
    }

    suspend fun restore(
        data: NativeBackupSecrets,
        sm: SettingsManager,
        replace: Boolean,
        archiveModels: List<EmbeddingModelConfig>? = null,
        archiveSettings: JsonObject? = null,
        bindingsHandledBySettings: Boolean = false,
    ): List<String> {
        val warnings = mutableListOf<String>()

        if (!bindingsHandledBySettings && (replace || data.apiKeys.isNotEmpty() || data.activeApiKeyIds.isNotEmpty())) {
            sm.providerCatalog.archive.restore(archiveSettings, null, ProviderKeyImport(data, replace), warnings)
        }

        if (!bindingsHandledBySettings) {
            sm.toolArchive.restore(archiveSettings, null, false, ToolKeyImport(data, replace), warnings)
        }

        val finalWebKeys = if (replace) {
            data.webSearchApiKeys
        } else {
            sm.webSearch.webSearchApiKeys.first() + data.webSearchApiKeys
        }
        sm.webSearch.saveWebSearchApiKeys(finalWebKeys)

        if (replace || data.proxyPassword.isNotBlank()) {
            sm.proxy.saveProxyPassword(data.proxyPassword)
        }

        val embeddingModels = sm.search.embeddingModels.first()
        val current = embeddingModels.uniqueRemoteModels()
        val archived = archiveModels?.uniqueRemoteModels()
        val accepted = data.embeddingApiKeys.filterKeys { id ->
            val model = current[id] ?: return@filterKeys false
            archived == null || archived[id]?.credentialEndpoint() == model.credentialEndpoint()
        }
        val ignored = data.embeddingApiKeys.size - accepted.size
        if (ignored > 0) {
            warnings += "ignored $ignored embedding credential record(s) without a matching model and endpoint"
        }
        sm.search.saveEmbeddingModels(
            embeddingModels.map { model ->
                if (model.type != EmbeddingModelType.REMOTE) {
                    model
                } else {
                    val imported = accepted[model.id]
                    when {
                        imported != null -> model.copy(remoteApiKey = imported)
                        replace -> model.copy(remoteApiKey = "")
                        else -> model
                    }
                }
            },
        )

        val orphanSpeechSecrets = SpeechRecognitionPortableSettings.restoreSecrets(
            data.speechRecognitionApiKeys,
            sm.speechRecognition,
            replace,
        )
        if (orphanSpeechSecrets > 0) {
            warnings += "ignored $orphanSpeechSecrets speech recognition credential record(s) without a matching config"
        }

        val orphanTtsSecrets = TextToSpeechPortableSettings.restoreSecrets(
            data.textToSpeechApiKeys,
            sm.textToSpeech,
            replace,
        )
        if (orphanTtsSecrets > 0) {
            warnings += "ignored $orphanTtsSecrets text-to-speech credential record(s) without a matching config"
        }

        return warnings
    }
}

