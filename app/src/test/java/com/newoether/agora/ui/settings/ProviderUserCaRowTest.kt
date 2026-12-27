package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class ProviderUserCaRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun oneGlobalSwitchDescribesItsScopeAndDoesNotDependOnAnyEditor() {
        var trust by mutableStateOf(false)
        var changes = 0
        compose.setContent {
            MaterialTheme { ProviderUserCaRow(trust) { trust = it; changes++ } }
        }
        val row = compose.onNode(isToggleable())
        row.assertIsEnabled().assertIsOff().assert(hasText("all configured model providers", substring = true))
        row.performClick().assertIsOn()
        row.performClick().assertIsOff()
        compose.runOnIdle { assertEquals(2, changes) }
    }
}
