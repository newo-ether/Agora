package com.newoether.agora.data.repository

import com.newoether.agora.data.ApplicationPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

internal class ApplicationSettings(
    private val store: ApplicationPreferences,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val appLanguage: StateFlow<String> = publication.hot(store.appLanguage, "system")
    val autoCacheEnabled = publication.editable(store.autoCacheEnabled, true, store::saveAutoCacheEnabled)
    val showUncachedNotification = publication.editable(
        store.showUncachedNotification, true, store::saveShowUncachedNotification,
    )
    val autoUpdateCheck = publication.editable(store.autoUpdateCheck, true, store::saveAutoUpdateCheck)
    val lastUpdateCheckTime: StateFlow<Long> = publication.hot(store.lastUpdateCheckTime, 0L)
    val showDocumentationFab = publication.editable(store.showDocumentationFab, true, store::saveShowDocumentationFab)
    val developerOptionsEnabled = publication.editable(
        store.developerOptionsEnabled, false, store::saveDeveloperOptionsEnabled,
    )
    val debugModelEnabled = publication.editable(store.debugModelEnabled, false, store::saveDebugModelEnabled)
    val voicePhaseLabelEnabled = publication.editable(
        store.voicePhaseLabelEnabled, false, store::saveVoicePhaseLabelEnabled,
    )

    private val languageWrites = SettingWrites(scope)

    // Compare against the synchronous mirror. The published flow can still
    // show the first language when the user taps away and immediately back.
    fun selectedLanguage() = store.mirroredLanguage()

    fun setAppLanguage(language: String): Job {
        store.mirrorAppLanguage(language)
        return languageWrites.enqueue { store.persistMirroredLanguage(language) }
    }

    suspend fun getAutoUpdateCheck(): Boolean = store.autoUpdateCheck.first()

    suspend fun getAutoCacheEnabled(): Boolean = store.autoCacheEnabled.first()

    suspend fun getShowUncachedNotification(): Boolean = store.showUncachedNotification.first()

    suspend fun getLastUpdateCheckTime(): Long = store.lastUpdateCheckTime.first()

    suspend fun saveLastUpdateCheckTime(time: Long) = store.saveLastUpdateCheckTime(time)

    suspend fun incrementMessagesSent() = store.incrementMessagesSent()
}
