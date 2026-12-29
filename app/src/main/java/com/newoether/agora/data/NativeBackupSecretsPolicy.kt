package com.newoether.agora.data

import kotlinx.coroutines.flow.first

internal object NativeBackupSecretsPolicy {
    suspend fun capture(
        sm: SettingsManager,
        embeddingModels: List<EmbeddingModelConfig>? = null,
    ): NativeBackupSecrets {
        val shellSecrets = sm.shellDeviceStore.shellDevices.first()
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
        val mcpSecrets = sm.mcp.mcpServers.first()
            .filter { it.headers.isNotEmpty() }
            .associate { it.id to it.headers }
        return NativeBackupSecrets(
            apiKeys = sm.modelPreferenceStore.apiKeys.first(),
            activeApiKeyIds = sm.modelPreferenceStore.activeApiKeyIds.first(),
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
    ): List<String> {
        val warnings = mutableListOf<String>()

        val importedIdMap = mutableMapOf<String, String>()
        val finalKeys = if (replace) {
            data.apiKeys
        } else {
            val merged = sm.modelPreferenceStore.apiKeys.first().toMutableList()
            for (imported in data.apiKeys) {
                val sameId = merged.indexOfFirst { it.id == imported.id }
                when {
                    sameId >= 0 -> {
                        merged[sameId] = imported
                        importedIdMap[imported.id] = imported.id
                    }
                    else -> {
                        val semanticMatch = merged.firstOrNull {
                            it.provider == imported.provider && it.key == imported.key
                        }
                        if (semanticMatch != null) {
                            importedIdMap[imported.id] = semanticMatch.id
                        } else {
                            merged += imported
                            importedIdMap[imported.id] = imported.id
                        }
                    }
                }
            }
            merged
        }
        if (replace) data.apiKeys.forEach { importedIdMap[it.id] = it.id }
        sm.modelPreferenceStore.saveApiKeys(finalKeys)

        val importedActiveIds = data.activeApiKeyIds.mapValues { (_, id) ->
            importedIdMap[id] ?: id
        }.filterValues { id -> finalKeys.any { it.id == id } }
        val finalActiveIds = if (replace) {
            importedActiveIds
        } else {
            sm.modelPreferenceStore.activeApiKeyIds.first() + importedActiveIds
        }
        sm.modelPreferenceStore.saveActiveApiKeyIds(finalActiveIds)

        val finalWebKeys = if (replace) {
            data.webSearchApiKeys
        } else {
            sm.webSearch.webSearchApiKeys.first() + data.webSearchApiKeys
        }
        sm.webSearch.saveWebSearchApiKeys(finalWebKeys)

        if (replace || data.proxyPassword.isNotBlank()) {
            sm.proxy.saveProxyPassword(data.proxyPassword)
        }

        val shellDevices = sm.shellDeviceStore.shellDevices.first()
        val shellById = data.shellDevices
        var orphanShellSecrets = 0
        val restoredShell = shellDevices.map { device ->
            val byId = shellById[device.id]
            val legacyApiKey = data.shellApiKeys[device.name]
            when {
                byId != null -> device.copy(
                    apiKey = byId.apiKey,
                    sshPassword = byId.sshPassword,
                    sshPrivateKey = byId.sshPrivateKey ?: if (replace) "" else device.sshPrivateKey,
                    sshKeyPassphrase = byId.sshKeyPassphrase ?: if (replace) "" else device.sshKeyPassphrase,
                )
                legacyApiKey != null -> device.copy(
                    apiKey = legacyApiKey,
                    sshPassword = if (replace) "" else device.sshPassword,
                    sshPrivateKey = if (replace) "" else device.sshPrivateKey,
                    sshKeyPassphrase = if (replace) "" else device.sshKeyPassphrase,
                )
                replace -> device.withoutSecrets()
                else -> device
            }
        }
        orphanShellSecrets += shellById.keys.count { id -> shellDevices.none { it.id == id } }
        orphanShellSecrets += data.shellApiKeys.keys.count { name ->
            shellDevices.none { it.name == name }
        }
        if (orphanShellSecrets > 0) {
            warnings += "ignored $orphanShellSecrets shell credential record(s) without a matching device"
        }
        sm.shellDeviceStore.saveShellDevices(restoredShell)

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

        val mcpServers = sm.mcp.mcpServers.first()
        val mcpIds = mcpServers.mapTo(mutableSetOf()) { it.id }
        val orphanMcpSecrets = data.mcpHeaders.keys.count { it !in mcpIds }
        if (orphanMcpSecrets > 0) {
            warnings += "ignored $orphanMcpSecrets MCP header record(s) without a matching server"
        }
        sm.mcp.saveMcpServers(
            mcpServers.map { server ->
                val imported = data.mcpHeaders[server.id]
                when {
                    imported != null -> server.copy(headers = imported)
                    replace -> server.copy(headers = emptyMap())
                    else -> server
                }
            },
        )

        return warnings
    }
}

