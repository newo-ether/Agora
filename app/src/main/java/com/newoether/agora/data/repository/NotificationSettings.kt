package com.newoether.agora.data.repository

import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.notificationOptions
import com.newoether.agora.data.saveNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NotificationSettings(
    private val store: SettingsManager,
    private val scope: CoroutineScope,
    publication: SettingsFlowPublication,
) {
    val options = publication.hot(store.notificationOptions, NotificationOptions())

    fun set(category: NotificationCategory, enabled: Boolean) =
        scope.launch { store.saveNotification(category, enabled) }
}
