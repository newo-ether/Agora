package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
class AboutSponsorItemTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun sponsorOpensAfdian() {
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { AboutSponsorItem { opened += it } }
        }
        compose.onNodeWithText("Sponsor").assertIsDisplayed()
        compose.onNodeWithText("Afdian (爱发电)").assertIsDisplayed()
        compose.onNodeWithText("Sponsor").performClick()
        compose.runOnIdle { assertEquals(listOf("https://afdian.com/a/newoether"), opened) }
    }
}
