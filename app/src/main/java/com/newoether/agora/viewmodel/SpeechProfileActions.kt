package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderEndpoint
import com.newoether.agora.data.SpeechProfile
import com.newoether.agora.data.SpeechProfileEdits
import com.newoether.agora.data.repository.SettingWrites
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/** Taps have a single submission order. Leaving the editor cancels its observer, not the accepted write. */
internal class SpeechProfileActions<T : SpeechProfile>(
    store: SpeechProfileEdits<T>,
    scope: CoroutineScope,
    private val onFailure: () -> Unit,
) {
    private val edits = store
    private val writes = SettingWrites(scope)

    fun select(expected: T) = submit { edits.select(expected) }
    fun delete(expected: T) = submit { edits.remove(expected) }

    fun save(expected: T?, config: T, source: ProviderEndpoint?) = submit {
        edits.save(expected, config, source)
    }

    private fun submit(commit: suspend () -> Boolean) = writes.submit {
        val accepted = try {
            commit()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!accepted) onFailure()
        accepted
    }
}
