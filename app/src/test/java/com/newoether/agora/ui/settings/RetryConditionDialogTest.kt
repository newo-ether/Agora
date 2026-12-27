package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.api.RetryCondition
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w408dp-h884dp-mdpi")
class RetryConditionDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun stagesChangesUntilOkAndKeepsActionsOnOppositeSides() {
        val writes = mutableListOf<Set<RetryCondition>>()
        var open by mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            MaterialTheme {
                if (open) RetryConditionDialog(
                    selected = RetryCondition.all,
                    onConfirm = { writes.add(it); open = false },
                    onDismiss = { open = false },
                )
            }
        }
        val clear = compose.onNodeWithText("Deselect All")
        val cancel = compose.onNodeWithText("Cancel")
        val ok = compose.onNodeWithText("OK")
        val first = clear.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val middle = cancel.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val last = ok.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("$first $middle $last", first.right < middle.left && middle.right < last.left)
        assertEquals(first.center.y, last.center.y, 1f)
        clear.performClick()
        compose.onNodeWithText("502").assertIsOff().performClick().assertIsOn()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("502").assertIsOn()
        compose.onNodeWithText("408").assertIsOff()
        cancel.performClick()
        compose.onNodeWithText("Retry Conditions").assertDoesNotExist()
        compose.runOnIdle { assertTrue(writes.isEmpty()); open = true }
        clear.performClick()
        compose.onNodeWithText("408").assertIsOff().performClick()
        ok.performClick()
        compose.runOnIdle { assertEquals(listOf(setOf(RetryCondition.REQUEST_TIMEOUT)), writes) }
    }
}
