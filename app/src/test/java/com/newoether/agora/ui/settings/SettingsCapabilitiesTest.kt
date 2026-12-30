package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.auth.OAuthAccountState
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.phone.PhoneUseSettings
import com.newoether.agora.phone.PhoneUseSettingsStore
import com.newoether.agora.viewmodel.ChatViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w1100dp-h900dp-mdpi")
class SettingsCapabilitiesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun interactionRouteUsesOnlyItsLivePreferencesAcrossLayoutChanges() {
        val root = mockk<ChatViewModel>()
        val settings = mockk<SettingsRepository>()
        val minutes = MutableStateFlow(5)
        every { root.settings } returns settings
        every { settings.application.developerOptionsEnabled.state } returns MutableStateFlow(false)
        every { settings.tools.askUserEnabled.state } returns MutableStateFlow(true)
        every { settings.tools.askUserTimeoutMinutes.state } returns minutes
        val timeout = settings.tools.askUserTimeoutMinutes
        val context = RuntimeEnvironment.getApplication()
        fun label(value: Int) = context.getString(R.string.ask_user_timeout_minutes, value)
        var width by mutableStateOf(400.dp)

        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(width, 800.dp)) {
                    SettingsScreen(root, onBack = {}, initialCategory = "interaction")
                }
            }
        }
        compose.onNodeWithText(label(5)).performScrollTo().assertExists()
        compose.runOnIdle { width = 1000.dp }
        compose.waitForIdle()
        compose.runOnIdle { minutes.value = 10 }
        compose.onNodeWithText(label(10)).performScrollTo().assertExists()
        compose.onNodeWithText(label(5)).assertDoesNotExist()
        compose.runOnIdle { width = 400.dp }
        compose.onNodeWithText(label(10)).performScrollTo().assertExists()
        verify(exactly = 0) { timeout.set(any()) }
    }

    @Test
    fun providerSummaryObservesAccountOnlyForTheCurrentName() {
        val account = MutableStateFlow(OAuthAccountState())
        val lookups = mutableListOf<String>()
        var provider by mutableStateOf("account")
        val url = "https://example.invalid"
        compose.setContent {
            val status = providerStatus(provider, true, emptyList(), mapOf("custom" to url)) { name ->
                lookups += name
                if (name == "account") account else null
            }
            Text(status.summary)
        }
        val context = RuntimeEnvironment.getApplication()
        compose.onNodeWithText(context.getString(R.string.provider_account_signed_out)).assertExists()
        compose.runOnIdle { account.value = OAuthAccountState(signedIn = true, account = "Signed-in user") }
        compose.onNodeWithText("Signed-in user").assertExists()
        compose.runOnIdle { provider = "custom" }
        compose.onNodeWithText(url).assertExists()
        compose.runOnIdle { account.value = OAuthAccountState() }
        compose.onNodeWithText(url).assertExists()
        assertEquals(listOf("account", "custom"), lookups)
    }

    @Test
    fun permissionLookupRunsOncePerVisitAndCancelsOnExit() {
        val config = MutableStateFlow(PhoneUseSettings())
        val store = mockk<PhoneUseSettingsStore>()
        var visible by mutableStateOf(true)
        var starts = 0
        var cancelled = 0
        compose.setContent {
            MaterialTheme {
                if (visible) SettingsPhoneUsePage(config, store, loadPermissions = {
                    starts++
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled++
                    }
                }, onBack = {})
            }
        }
        compose.runOnIdle { config.value = config.value.copy(maxScreenshots = 4) }
        compose.runOnIdle {
            assertEquals(1, starts)
            assertEquals(0, cancelled)
            visible = false
        }
        compose.runOnIdle {
            assertEquals(1, cancelled)
            visible = true
        }
        compose.runOnIdle { assertEquals(2, starts) }
    }
}
