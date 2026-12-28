package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.R
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h660dp-mdpi")
class SettingsNotificationsPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneNotificationsEntryFollowsTitleGenerationInResponses() {
        val group = baseSettingsGroups.single { section -> section.items.any { it.key == "notifications" } }
        assertEquals(R.string.settings_group_responses, group.titleRes)
        assertEquals(listOf("titlegen", "notifications"), group.items.takeLast(2).map { it.key })
        assertEquals(1, group.items.count { it.key == "notifications" })
    }

    @Test fun defaultsPermissionShortcutAndWholeRowSwitchesAreIndependent() {
        val app = RuntimeEnvironment.getApplication()
        val granted = mutableStateOf(false)
        val options = mutableStateOf(NotificationOptions())
        compose.setContent {
            MaterialTheme {
                SettingsNotificationsContent(options.value, granted.value, { category, on ->
                    options.value = when (category) {
                        NotificationCategory.LOCAL -> options.value.copy(local = on)
                        NotificationCategory.REMOTE -> options.value.copy(remote = on)
                        NotificationCategory.TASK -> options.value.copy(task = on)
                    }
                }, { granted.value = true }, {})
            }
        }
        compose.onNodeWithText(app.getString(R.string.alerts_system_blocked)).performClick()
        compose.onNodeWithText(app.getString(R.string.alerts_system_blocked)).assertDoesNotExist()
        val labels = listOf(R.string.remote_title, R.string.alerts_local_chat, R.string.tasks)
        for (label in labels) compose.onNodeWithText(app.getString(label)).assertIsOn()
        for ((index, label) in labels.withIndex()) {
            val row = compose.onNodeWithText(app.getString(label))
            row.performScrollTo().performClick().assertIsOff()
            compose.runOnIdle {
                assertEquals(listOf(NotificationCategory.entries[index]), NotificationCategory.entries.filterNot { options.value[it] })
            }
            row.performClick().assertIsOn()
        }
    }
}
