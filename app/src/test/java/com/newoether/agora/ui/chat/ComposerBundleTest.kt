package com.newoether.agora.ui.chat

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComposerBundleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun savedBytes(): Int = compose.runOnIdle {
        val saved = Bundle()
        InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(compose.activity, saved)
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(saved)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }

    @Test fun largeDraftIsExcludedFromActivityParcel() {
        val large = "草稿".repeat(300_000)
        val legacy = mutableStateOf(true)
        lateinit var field: TextFieldState
        compose.setContent {
            field = if (legacy.value) rememberSaveable(saver = TextFieldState.Saver) { TextFieldState(large) }
                else rememberComposerFieldState()
        }
        val before = savedBytes()
        compose.runOnIdle { legacy.value = false }
        compose.runOnIdle { field.edit { replace(0, length, large) } }
        val after = savedBytes()
        println("Composer activity bundle for 600000 UTF-16 units: before=$before after=$after")
        assertTrue(before > 1024 * 1024)
        assertTrue(after < 64 * 1024)
        assertEquals(large, field.text.toString())
    }

    @Test fun smallDraftAndReversedSelectionSurviveRecreation() {
        val restore = StateRestorationTester(compose)
        lateinit var field: TextFieldState
        restore.setContent { field = rememberComposerFieldState() }
        compose.runOnIdle {
            field.edit {
                replace(0, length, "draft")
                selection = TextRange(4, 1)
            }
        }
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals("draft", field.text.toString())
            assertEquals(TextRange(4, 1), field.selection)
        }
    }
}
