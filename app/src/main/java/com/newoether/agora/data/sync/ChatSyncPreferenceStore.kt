package com.newoether.agora.data.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.CHAT_SYNC_APPLIED_FILES
import com.newoether.agora.data.CHAT_SYNC_DEVICE_ID
import com.newoether.agora.data.CHAT_SYNC_ENABLED
import com.newoether.agora.data.CHAT_SYNC_FOLDER
import com.newoether.agora.data.CHAT_SYNC_LAST_ERROR
import com.newoether.agora.data.CHAT_SYNC_LAST_SETTINGS
import com.newoether.agora.data.CHAT_SYNC_LAST_SYNC_AT
import com.newoether.agora.data.CHAT_SYNC_PASSPHRASE
import com.newoether.agora.data.CHAT_SYNC_PUSH_WATERMARK
import com.newoether.agora.util.SecretCrypto
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Device-local state of the folder sync. None of these keys is portable: the folder permission,
 * device identity and passphrase belong to one installation, and the applied-file map is the
 * cursor that keeps repeated syncs from re-importing the same remote archive.
 */
internal class ChatSyncPreferenceStore(private val dataStore: DataStore<Preferences>) {
    private val json = Json { ignoreUnknownKeys = true }

    val enabled: Flow<Boolean> = dataStore.data.map { it[CHAT_SYNC_ENABLED] ?: false }
    val folder: Flow<String> = dataStore.data.map { it[CHAT_SYNC_FOLDER] ?: "" }
    val lastSyncAt: Flow<Long> = dataStore.data.map { it[CHAT_SYNC_LAST_SYNC_AT] ?: 0L }
    val lastError: Flow<String> = dataStore.data.map { it[CHAT_SYNC_LAST_ERROR] ?: "" }
    val passphraseSet: Flow<Boolean> = dataStore.data.map {
        !it[CHAT_SYNC_PASSPHRASE].isNullOrEmpty()
    }
    suspend fun saveEnabled(enabled: Boolean) {
        dataStore.edit { it[CHAT_SYNC_ENABLED] = enabled }
    }

    suspend fun saveFolder(uri: String) {
        dataStore.edit {
            it[CHAT_SYNC_FOLDER] = uri
            it[CHAT_SYNC_ENABLED] = uri.isNotBlank()
        }
    }

    /** Stable short identity of this installation inside the shared folder. */
    suspend fun deviceId(): String {
        val existing = dataStore.data.first()[CHAT_SYNC_DEVICE_ID]
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(12)
        dataStore.edit { it[CHAT_SYNC_DEVICE_ID] = created }
        return created
    }

    suspend fun saveLastSyncAt(timestamp: Long) {
        dataStore.edit { it[CHAT_SYNC_LAST_SYNC_AT] = timestamp }
    }

    suspend fun saveLastError(message: String) {
        dataStore.edit { it[CHAT_SYNC_LAST_ERROR] = message }
    }

    /** Passphrase for encrypted archives, sealed by the Android Keystore envelope. */
    suspend fun savePassphrase(passphrase: String?) {
        dataStore.edit {
            it[CHAT_SYNC_PASSPHRASE] = passphrase?.takeIf(String::isNotBlank)?.let(SecretCrypto::encrypt).orEmpty()
        }
    }

    suspend fun passphrase(): String? =
        dataStore.data.first()[CHAT_SYNC_PASSPHRASE]
            ?.takeIf(String::isNotBlank)
            ?.let(SecretCrypto::decrypt)
            ?.takeIf(String::isNotBlank)

    suspend fun saveAppliedFiles(identities: Map<String, String>) {
        dataStore.edit { it[CHAT_SYNC_APPLIED_FILES] = json.encodeToString(identities) }
    }

    suspend fun appliedFileMap(): Map<String, String> =
        decodeIdentities(dataStore.data.first()[CHAT_SYNC_APPLIED_FILES])

    suspend fun saveLastSettings(snapshot: String) {
        dataStore.edit { it[CHAT_SYNC_LAST_SETTINGS] = snapshot }
    }

    suspend fun lastSettings(): String? =
        dataStore.data.first()[CHAT_SYNC_LAST_SETTINGS]?.takeIf(String::isNotEmpty)

    suspend fun savePushWatermark(watermark: Long) {
        dataStore.edit { it[CHAT_SYNC_PUSH_WATERMARK] = watermark }
    }

    suspend fun pushWatermark(): Long =
        dataStore.data.first()[CHAT_SYNC_PUSH_WATERMARK] ?: 0L

    private fun decodeIdentities(raw: String?): Map<String, String> =
        raw?.takeIf(String::isNotBlank)?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        } ?: emptyMap()
}
