package com.newoether.agora.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class ApplicationPreferences(private val context: Context) {
    val appLanguage: Flow<String> = context.dataStore.data.map { it[APP_LANGUAGE] ?: "system" }

    suspend fun saveAppLanguage(language: String) {
        mirrorAppLanguage(language)
        persistMirroredLanguage(language)
    }

    // The foreground selector already mirrored this choice at tap time. An older
    // queued disk write must never reapply its language to the new activity.
    suspend fun persistMirroredLanguage(language: String) {
        context.dataStore.edit { values ->
            // Portable import and reset also replace the synchronous mirror.
            if (mirroredLanguage() == language) values[APP_LANGUAGE] = language
        }
    }

    fun mirroredLanguage() = com.newoether.agora.ActivityLanguage.readPersisted(context)

    fun mirrorAppLanguage(language: String) = com.newoether.agora.ActivityLanguage.persist(context, language)

    val autoCacheEnabled: Flow<Boolean> = context.dataStore.data.map { it[AUTO_CACHE_ENABLED] ?: true }

    suspend fun saveAutoCacheEnabled(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_CACHE_ENABLED] = enabled }
    }

    val showUncachedNotification: Flow<Boolean> = context.dataStore.data.map { it[SHOW_UNCACHED_NOTIFICATION] ?: true }

    suspend fun saveShowUncachedNotification(enabled: Boolean) {
        context.dataStore.edit { it[SHOW_UNCACHED_NOTIFICATION] = enabled }
    }

    val autoUpdateCheck: Flow<Boolean> = context.dataStore.data.map { it[AUTO_UPDATE_CHECK] ?: true }

    suspend fun saveAutoUpdateCheck(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_UPDATE_CHECK] = enabled }
    }

    val lastUpdateCheckTime: Flow<Long> = context.dataStore.data.map { it[LAST_UPDATE_CHECK_TIME] ?: 0L }

    suspend fun saveLastUpdateCheckTime(time: Long) {
        context.dataStore.edit { it[LAST_UPDATE_CHECK_TIME] = time }
    }

    val showDocumentationFab: Flow<Boolean> = context.dataStore.data.map { it[SHOW_DOCUMENTATION_FAB] ?: true }

    suspend fun saveShowDocumentationFab(enabled: Boolean) {
        context.dataStore.edit { it[SHOW_DOCUMENTATION_FAB] = enabled }
    }

    /** Release-build feature gate kept local to this installation. */
    val developerOptionsEnabled: Flow<Boolean> = context.dataStore.data.map { it[DEVELOPER_OPTIONS_ENABLED] ?: false }

    suspend fun saveDeveloperOptionsEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[DEVELOPER_OPTIONS_ENABLED] = enabled
            if (!enabled) {
                it[DEBUG_MODEL_ENABLED] = false
                it[VOICE_PHASE_LABEL_ENABLED] = false
            }
        }
    }

    val debugModelEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        (preferences[DEVELOPER_OPTIONS_ENABLED] ?: false) &&
            (preferences[DEBUG_MODEL_ENABLED] ?: false)
    }

    suspend fun saveDebugModelEnabled(enabled: Boolean) {
        context.dataStore.edit { it[DEBUG_MODEL_ENABLED] = enabled && (it[DEVELOPER_OPTIONS_ENABLED] ?: false) }
    }

    val voicePhaseLabelEnabled: Flow<Boolean> = context.dataStore.data.map {
        (it[DEVELOPER_OPTIONS_ENABLED] ?: false) && (it[VOICE_PHASE_LABEL_ENABLED] ?: false)
    }

    suspend fun saveVoicePhaseLabelEnabled(enabled: Boolean) {
        context.dataStore.edit { it[VOICE_PHASE_LABEL_ENABLED] = enabled && (it[DEVELOPER_OPTIONS_ENABLED] ?: false) }
    }

    val firstLaunchTime: Flow<Long?> = context.dataStore.data.map { it[FIRST_LAUNCH_TIME] }

    suspend fun saveFirstLaunchTime(time: Long) {
        context.dataStore.edit { it[FIRST_LAUNCH_TIME] = time }
    }

    val onboardingCompleted: Flow<Boolean> = context.dataStore.data.map { it[ONBOARDING_COMPLETED] ?: false }

    suspend fun saveOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { it[ONBOARDING_COMPLETED] = completed }
    }

    val ratingPromptSubmitted: Flow<Boolean> = context.dataStore.data.map { it[RATING_PROMPT_SUBMITTED] ?: false }

    suspend fun saveRatingPromptSubmitted(submitted: Boolean) {
        context.dataStore.edit { it[RATING_PROMPT_SUBMITTED] = submitted }
    }

    val ratingPromptDismissed: Flow<Boolean> = context.dataStore.data.map { it[RATING_PROMPT_DISMISSED] ?: false }

    suspend fun saveRatingPromptDismissed(dismissed: Boolean) {
        context.dataStore.edit { it[RATING_PROMPT_DISMISSED] = dismissed }
    }

    val totalMessagesSent: Flow<Int> = context.dataStore.data.map { it[TOTAL_MESSAGES_SENT] ?: 0 }

    suspend fun incrementMessagesSent() {
        context.dataStore.edit { it[TOTAL_MESSAGES_SENT] = (it[TOTAL_MESSAGES_SENT] ?: 0) + 1 }
    }
}
