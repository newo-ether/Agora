package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.normalizedServiceTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ConversationSettingsWrite(
    val conversationId: String,
    val settings: ConversationSettings?,
    val version: Long,
)

/**
 * Owns the immediately visible per-conversation settings while DataStore catches up.
 * Pending conversation IDs keep their optimistic value when an older persisted map arrives.
 */
internal class ConversationSettingsState {
    private val lock = Any()
    private val mutableState = MutableStateFlow<Map<String, ConversationSettings>>(emptyMap())
    private val pendingVersions = mutableMapOf<String, Long>()
    private var nextVersion = 0L
    private var committed = emptyMap<String, ConversationSettings>()

    val state: StateFlow<Map<String, ConversationSettings>> = mutableState.asStateFlow()

    fun set(
        conversationId: String,
        settings: ConversationSettings?,
    ): ConversationSettingsWrite = synchronized(lock) {
        createWrite(conversationId, settings)
    }

    fun update(
        conversationId: String,
        transform: (ConversationSettings) -> ConversationSettings,
    ): ConversationSettingsWrite = synchronized(lock) {
        createWrite(
            conversationId = conversationId,
            settings = transform(mutableState.value[conversationId] ?: ConversationSettings()),
        )
    }

    /** Make the replay the base for field-level edits, unless the user has already edited past it. */
    fun beginReplay(
        id: String,
        value: ConversationSettings?,
        throughVersion: Long,
    ): ConversationSettingsWrite? = synchronized(lock) {
        if ((pendingVersions[id] ?: 0L) > throughVersion) null else createWrite(id, value)
    }

    fun currentVersion(): Long = synchronized(lock) { nextVersion }

    /** A later edit made while the import was suspended belongs to the next write. */
    fun acceptImport(
        persisted: Map<String, ConversationSettings>,
        ids: Set<String>,
        replace: Boolean,
        throughVersion: Long,
    ) = synchronized(lock) {
        pendingVersions.entries.removeAll { (id, version) ->
            version <= throughVersion && (replace || id in ids)
        }
        publish(persisted)
    }

    fun isLatest(write: ConversationSettingsWrite): Boolean = synchronized(lock) {
        pendingVersions[write.conversationId] == write.version
    }

    fun acceptPersisted(settings: Map<String, ConversationSettings>) = synchronized(lock) {
        publish(settings)
    }

    fun complete(write: ConversationSettingsWrite, persisted: Map<String, ConversationSettings>) {
        synchronized(lock) {
            if (pendingVersions[write.conversationId] == write.version) pendingVersions.remove(write.conversationId)
            publish(persisted)
        }
    }

    fun discard(write: ConversationSettingsWrite) = synchronized(lock) {
        if (pendingVersions[write.conversationId] == write.version) {
            pendingVersions.remove(write.conversationId)
            mutableState.value = mergePending(committed)
        }
    }

    private fun publish(persisted: Map<String, ConversationSettings>) {
        committed = persisted
        mutableState.value = mergePending(persisted)
    }

    private fun createWrite(
        conversationId: String,
        settings: ConversationSettings?,
    ): ConversationSettingsWrite {
        val normalized = settings?.normalizedServiceTier()
            ?.takeUnless(ConversationSettings::isAllNull)
        val updated = mutableState.value.toMutableMap()
        if (normalized == null) {
            updated.remove(conversationId)
        } else {
            updated[conversationId] = normalized
        }
        val version = ++nextVersion
        pendingVersions[conversationId] = version
        mutableState.value = updated
        return ConversationSettingsWrite(conversationId, normalized, version)
    }

    private fun mergePending(
        persisted: Map<String, ConversationSettings>,
    ): Map<String, ConversationSettings> {
        if (pendingVersions.isEmpty()) return persisted
        val merged = persisted.toMutableMap()
        pendingVersions.keys.forEach { conversationId ->
            val optimistic = mutableState.value[conversationId]
            if (optimistic == null) {
                merged.remove(conversationId)
            } else {
                merged[conversationId] = optimistic
            }
        }
        return merged
    }
}
