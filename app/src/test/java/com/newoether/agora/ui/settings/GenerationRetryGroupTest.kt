package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class GenerationRetryGroupTest {
    @get:Rule val compose = createComposeRule()
    private var options by mutableStateOf(GenerationRetries())

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true)) {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    GenerationRetryGroup(options) { change -> options = change(options) }
                }
            }
        }
    }

    @Test
    fun slidersSetAdditionalAttemptsAndSecondsWithoutDroppingSelections() {
        options = options.copy(conditions = setOf(RetryCondition.BAD_GATEWAY))
        show()
        compose.onNodeWithText("1 / 20").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retry Limit").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(0f))
        }
        compose.onNodeWithText("Off").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retry Delay").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(6f))
        }
        compose.onNodeWithText("15 s").assertIsDisplayed()
        compose.runOnIdle { assertEquals(GenerationRetries(0, 15, setOf(RetryCondition.BAD_GATEWAY)), options) }
    }

    @Test
    fun conditionDialogTogglesTheWholeRowAndSupportsEmptyAndAll() {
        show()
        compose.onNodeWithText("Retry Conditions").performClick()
        compose.onNode(isDialog()).assertExists()
        compose.onNodeWithText("502").performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("503").assertIsOn()
        compose.onNodeWithText("Certificate Validation").performScrollTo().assertIsOff()
        compose.onNodeWithText("Invalid Prompt or Content Policy").performScrollTo().assertIsOff()
        compose.runOnIdle { assertEquals(RetryCondition.defaults, options.conditions) }
        compose.onNodeWithText("OK").performClick()
        compose.runOnIdle { assertEquals(RetryCondition.defaults - RetryCondition.BAD_GATEWAY, options.conditions) }
        compose.onNodeWithText("Retry Conditions").performClick()
        compose.onNodeWithText("Select All").performClick()
        compose.onNodeWithText("Deselect All").performClick()
        compose.onNodeWithText("OK").performClick()
        compose.runOnIdle { assertTrue(options.conditions.isEmpty()) }
        compose.onNodeWithText("Retry Conditions").performClick()
        compose.onNodeWithText("Network Timeout").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("OK").performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithContentDescription("Retry Limit").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(11f))
        }
        compose.onNodeWithText("Unlimited").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(setOf(RetryCondition.TIMEOUT), options.conditions)
            assertEquals(GenerationRetries.UNLIMITED, options.count)
        }
    }
}
