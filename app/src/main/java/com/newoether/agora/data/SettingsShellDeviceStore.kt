package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** Device names are the case-insensitive addresses exposed to shell tools. */
internal fun isShellDeviceNameAvailable(
    device: ShellDeviceConfig,
    devices: List<ShellDeviceConfig>,
): Boolean {
    val name = device.name.trim()
    return name.isNotEmpty() && !name.equals("Local Sandbox", ignoreCase = true) &&
        devices.none { it.id != device.id && it.name.trim().equals(name, ignoreCase = true) }
}

/** Serializes interactive device mutations against the current persisted list. */
internal class SettingsShellDeviceStore(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val shellDevices: Flow<List<ShellDeviceConfig>> =
        store.data.map { preferences -> decodeEncryptedShellDevices(preferences, json) }

    suspend fun saveShellDevices(devices: List<ShellDeviceConfig>) {
        store.edit { it[SHELL_DEVICES_JSON] = encryptShellDevices(devices, json) }
    }

    suspend fun add(device: ShellDeviceConfig): Boolean = edit { devices ->
        if (devices.any { it.id == device.id } || !isShellDeviceNameAvailable(device, devices)) return@edit false
        devices.add(device.copy(name = device.name.trim()))
    }

    /** The list owns its switch. The editor owns the remaining fields of exactly one revision. */
    suspend fun update(expected: ShellDeviceConfig, draft: ShellDeviceConfig): Boolean = edit { devices ->
        val current = devices.singleOrNull { it.id == expected.id } ?: return@edit false
        if (current.copy(enabled = expected.enabled) != expected || draft.id != expected.id ||
            !isShellDeviceNameAvailable(draft, devices)
        ) return@edit false
        devices[devices.indexOf(current)] = draft.copy(name = draft.name.trim(), enabled = current.enabled)
        true
    }

    suspend fun setEnabled(expected: ShellDeviceConfig, enabled: Boolean): Boolean = edit { devices ->
        val current = devices.singleOrNull { it.id == expected.id } ?: return@edit false
        if (current.copy(enabled = expected.enabled) != expected) return@edit false
        devices[devices.indexOf(current)] = current.copy(enabled = enabled)
        true
    }

    suspend fun remove(expected: ShellDeviceConfig): Boolean = edit { devices ->
        devices.singleOrNull { it.id == expected.id } == expected && devices.remove(expected)
    }

    private suspend fun edit(change: (MutableList<ShellDeviceConfig>) -> Boolean): Boolean {
        var saved = false
        store.edit { prefs ->
            val current = prefs.readShellDevices(json) ?: return@edit
            val devices = current.toMutableList()
            if (!change(devices)) return@edit
            if (current != devices) prefs.writeShellDevices(devices, json)
            saved = true
        }
        return saved
    }
}

internal fun Preferences.readShellDevices(json: Json): List<ShellDeviceConfig>? {
    val raw = this[SHELL_DEVICES_JSON] ?: return emptyList()
    return try {
        json.decodeFromString<List<ShellDeviceConfig>>(SecretCrypto.decrypt(raw))
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun MutablePreferences.writeShellDevices(devices: List<ShellDeviceConfig>, json: Json) {
    val previous = this[SHELL_DEVICES_JSON]
    val encoded = encryptShellDevices(devices, json)
    check(previous == null || !SecretCrypto.isEncrypted(previous) || SecretCrypto.isEncrypted(encoded)) {
        "Could not save encrypted device settings"
    }
    this[SHELL_DEVICES_JSON] = encoded
}
