package com.newoether.agora.ui.onboarding

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.auth.OAuthAccountState
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.util.Constants
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h720dp-mdpi")
class OnboardingAccountPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun accountsAndLocalPrecedeKeyBasedProviders() {
        assertEquals(listOf(Constants.PROVIDER_CHATGPT, Constants.PROVIDER_DEEPSEEK_ACCOUNT,
            Constants.PROVIDER_OPENCODE_ACCOUNT, Constants.PROVIDER_LOCAL), onboardingProviders.take(4))
        assertEquals(13, onboardingProviders.distinct().size)
        assertEquals(Constants.PROVIDER_OLLAMA, onboardingProviders.last())
    }

    @Test fun chatGptAccountActions() = checkActions(Constants.PROVIDER_CHATGPT)

    @Test fun deepSeekAccountActions() = checkActions(Constants.PROVIDER_DEEPSEEK_ACCOUNT)

    @Test fun openCodeAccountActions() = checkActions(Constants.PROVIDER_OPENCODE_ACCOUNT)

    private fun checkActions(provider: String) {
        assertNotEquals(0, providerIcon(provider))
        val state = mutableStateOf(OAuthAccountState())
        val events = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                OnboardingAccountPage(provider, state.value, { events.add("in") },
                    { events.add("out") }, { events.add("cancel") })
            }
        }
        val header = compose.onNodeWithText(provider).fetchSemanticsNode().boundsInRoot
        val signIn = compose.onNodeWithText("Sign in")
        val action = signIn.fetchSemanticsNode().boundsInRoot
        assertTrue(action.top > header.bottom)
        assertTrue(action.left < header.left && action.right >= header.right)
        signIn.performClick()
        val code = if (provider == Constants.PROVIDER_OPENCODE_ACCOUNT) "TEST-CODE" else null
        compose.runOnIdle { state.value = OAuthAccountState(busy = true, userCode = code) }
        if (code != null) compose.onNodeWithText("Enter code $code").assertIsDisplayed()
        signIn.assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { state.value = OAuthAccountState(error = "Try again") }
        compose.onNodeWithText("Try again").assertIsDisplayed()
        signIn.assertIsDisplayed()
        compose.runOnIdle { state.value = OAuthAccountState(signedIn = true, account = "Test") }
        compose.onNodeWithText("Test").assertIsDisplayed()
        compose.onNodeWithText("Sign out").performClick()
        compose.runOnIdle { assertEquals(listOf("in", "cancel", "out"), events) }
    }
}
