package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHasNoClickAction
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
    fun pendingListingDoesNotSendUsersToAnUnrelatedProfile() {
        compose.setContent {
            MaterialTheme { AboutSponsorItem(available = false) { error("unexpected navigation") } }
        }
        compose.onNodeWithText("Sponsor").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("GitHub Sponsors is not available yet.").assertIsDisplayed()
    }

    @Test
    fun availableListingOpensTheMaintainersSponsorPage() {
        val opened = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { AboutSponsorItem(available = true) { opened += it } }
        }
        compose.onNodeWithText("Sponsor").performClick()
        compose.runOnIdle { assertEquals(listOf("https://github.com/sponsors/newo-ether"), opened) }
    }
}
