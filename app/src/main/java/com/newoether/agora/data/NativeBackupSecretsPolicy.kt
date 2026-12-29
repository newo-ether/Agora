package com.newoether.agora.data

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

internal object NativeBackupSecretsPolicy {
    suspend fun capture(
        sm: SettingsManager,
        embeddingModels: List<EmbeddingModelConfig>? = null,
        providerCredentials: ProviderCredentials? = null,
        tools: ToolArchiveSnapshot? = null,
        speech: SpeechBackup? = null,
    ): NativeBackupSecrets {
        val credentials = providerCredentials ?: sm.providerCatalog.archive.capture().credentials
        val archiveTools = tools ?: sm.tools.archive.capture()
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
        val voice = speech ?: SpeechBackup.capture(sm)
        return NativeBackupSecrets(
            apiKeys = credentials.keys,
            activeApiKeyIds = credentials.activeIds,
            webSearchApiKeys = sm.webSearch.captureKeys(),
            proxyPassword = sm.proxy.proxyPassword.first(),
            shellDevices = shellSecrets,
            embeddingApiKeys = embeddingSecrets,
            speechRecognitionApiKeys = voice.input.configs.cloudKeys(),
            textToSpeechApiKeys = voice.output.configs.cloudKeys(),
            mcpHeaders = mcpSecrets,
        )
    }

    suspend fun restore(
        data: NativeBackupSecrets,
        sm: SettingsManager,
        replace: Boolean,
        archiveSettings: JsonObject? = null,
        bindingsHandledBySettings: Boolean = false,
    ): List<String> {
        val warnings = mutableListOf<String>()

        if (!bindingsHandledBySettings && (replace || data.apiKeys.isNotEmpty() || data.activeApiKeyIds.isNotEmpty())) {
            sm.providerCatalog.archive.restore(archiveSettings, null, ProviderKeyImport(data, replace), warnings)
        }

        if (!bindingsHandledBySettings) {
            sm.tools.archive.restore(archiveSettings, null, false, ToolKeyImport(data, replace), warnings)
        }

        if (!sm.webSearch.restoreKeys(data.webSearchApiKeys, replace)) {
            warnings += "skipped Web Search key merge because the existing credential record could not be read"
        }

        if (replace || data.proxyPassword.isNotBlank()) {
            sm.proxy.saveProxyPassword(data.proxyPassword)
        }

        if (!bindingsHandledBySettings && (replace || data.embeddingApiKeys.isNotEmpty())) {
            sm.search.embeddings.restore(
                EmbeddingImport(
                    settings = archiveSettings,
                    replace = null,
                    legacySecrets = false,
                    keys = EmbeddingKeys(data.embeddingApiKeys, replace),
                ),
                warnings,
            )
        }

        if (!bindingsHandledBySettings) {
            val keys = SpeechBackupKeys(data, replace)
            sm.speechRecognition.restore(archiveSettings, null, keys.input, warnings)
            sm.textToSpeech.restore(archiveSettings, null, keys.output, warnings)
        }

        return warnings
    }
}

