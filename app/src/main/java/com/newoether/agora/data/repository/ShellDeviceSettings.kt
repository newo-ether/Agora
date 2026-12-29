package com.newoether.agora.data.repository

import com.newoether.agora.data.SettingsShellDeviceStore
import com.newoether.agora.data.ShellDeviceConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/** One FIFO per device list. An accepted action outlives the screen that submitted it. */
internal class ShellDeviceSettings(
    private val store: SettingsShellDeviceStore,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val devices = publication.hot(store.shellDevices, emptyList())
    private val writes = SettingWrites(scope)

    fun add(device: ShellDeviceConfig, onResult: (Boolean) -> Unit, onError: (Exception) -> Unit) =
        submit(onResult, onError) { store.add(device) }

    fun update(
        expected: ShellDeviceConfig,
        draft: ShellDeviceConfig,
        onResult: (Boolean) -> Unit,
        onError: (Exception) -> Unit,
    ) = submit(onResult, onError) { store.update(expected, draft) }

    fun setEnabled(expected: ShellDeviceConfig, enabled: Boolean, onResult: (Boolean) -> Unit) =
        submit(onResult) { store.setEnabled(expected, enabled) }

    fun remove(expected: ShellDeviceConfig, onResult: (Boolean) -> Unit) =
        submit(onResult) { store.remove(expected) }

    private fun submit(
        onResult: (Boolean) -> Unit,
        onError: (Exception) -> Unit = { onResult(false) },
        action: suspend () -> Boolean,
    ) = writes.enqueue {
        val saved = try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onError(error)
            return@enqueue
        }
        // Consumer failures must never be reclassified as storage failures or delivered twice.
        onResult(saved)
    }
}
