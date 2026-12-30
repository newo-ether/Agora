package com.newoether.agora.data.repository

import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.notificationOptions
import com.newoether.agora.data.saveNotification
import kotlinx.coroutines.CoroutineScope

internal class NotificationSettings(
    private val store: SettingsManager,
    scope: CoroutineScope,
    publication: SettingsFlowPublication,
) {
    private val writes = SettingWrites(scope)
    val options = publication.hot(store.notificationOptions, NotificationOptions())

    fun set(category: NotificationCategory, enabled: Boolean) =
        writes.enqueue { store.saveNotification(category, enabled) }
}
