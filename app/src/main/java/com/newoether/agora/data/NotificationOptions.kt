package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class NotificationCategory(val key: Preferences.Key<Boolean>) {
    REMOTE(booleanPreferencesKey("notifications_remote")),
    LOCAL(booleanPreferencesKey("notifications_local")),
    TASK(booleanPreferencesKey("notifications_task")),
}

data class NotificationOptions(
    val remote: Boolean = true,
    val local: Boolean = true,
    val task: Boolean = true,
) {
    operator fun get(category: NotificationCategory): Boolean = when (category) {
        NotificationCategory.REMOTE -> remote
        NotificationCategory.LOCAL -> local
        NotificationCategory.TASK -> task
    }

    companion object {
        internal fun read(values: Preferences) = NotificationOptions(
            remote = values[NotificationCategory.REMOTE.key] ?: true,
            local = values[NotificationCategory.LOCAL.key] ?: true,
            task = values[NotificationCategory.TASK.key] ?: true,
        )
    }
}

internal val SettingsManager.notificationOptions
    get() = context.dataStore.data.map { NotificationOptions.read(it) }.distinctUntilChanged()

internal suspend fun SettingsManager.saveNotification(category: NotificationCategory, enabled: Boolean) {
    context.dataStore.edit { it[category.key] = enabled }
}
