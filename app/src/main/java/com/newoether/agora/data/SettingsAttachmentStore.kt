package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The former global preference remains the fallback for each type until that row is changed. */
data class AttachmentModes(
    val image: Boolean = false,
    val video: Boolean = true,
    val pdf: Boolean = true,
    val file: Boolean = true,
) {
    fun link(type: String): Boolean = when (type) {
        "image" -> image
        "video" -> video
        "pdf" -> pdf
        else -> file
    }
}

internal class SettingsAttachmentStore(private val dataStore: DataStore<Preferences>) {
    companion object {
        // Existing installations without a stored toggle used links for every type.
        fun initializeFresh(prefs: androidx.datastore.preferences.core.MutablePreferences) {
            if (prefs[ATTACHMENT_MODE] == null && prefs[key("image")] == null) prefs[key("image")] = false
        }

        private fun key(type: String) =
            androidx.datastore.preferences.core.booleanPreferencesKey("attachment_link_$type")
    }

    val modes: Flow<AttachmentModes> = dataStore.data.map { pref ->
        val legacy = pref[ATTACHMENT_MODE]?.let { it == Constants.ATTACHMENT_MODE_SANDBOX_LINK }
        AttachmentModes(
            image = pref[key("image")] ?: legacy ?: (pref[FIRST_LAUNCH_TIME] != null || pref[ONBOARDING_COMPLETED] == true),
            video = pref[key("video")] ?: legacy ?: true,
            pdf = pref[key("pdf")] ?: legacy ?: true,
            file = pref[key("file")] ?: legacy ?: true,
        )
    }

    suspend fun save(type: String, link: Boolean) {
        require(type in setOf("image", "video", "pdf", "file"))
        dataStore.edit { it[key(type)] = link }
    }
}
