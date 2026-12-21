package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
class SettingsFontSizeSliderTest {
    @get:Rule val compose = createComposeRule()

    private val published = mutableIntStateOf(100)
    private var saved = 100
    private val writes = mutableListOf<Int>()
    private val reversal = Job()

    @Test
    fun returningToPersistedSizeBeforeEchoWritesBothSelections() {
        returnToPersistedSizeBeforeEcho()

        compose.runOnIdle { published.intValue = 150 }
        assertSelectedSize(100)
        completeReversal()
        assertSelectedSize(100)
        compose.runOnIdle { published.intValue = 100 }
        assertSelectedSize(100)
    }

    @Test
    fun completedReversalIgnoresLateIntermediateEcho() {
        returnToPersistedSizeBeforeEcho()
        completeReversal()

        compose.runOnIdle { published.intValue = 150 }
        assertSelectedSize(100)
        compose.runOnIdle { published.intValue = 100 }
        assertSelectedSize(100)
    }

    @Test
    fun conflatedReversalAllowsRestoringTheIntermediateSize() {
        returnToPersistedSizeBeforeEcho()
        completeReversal()

        compose.runOnIdle {
            saved = 150
            published.intValue = 150
        }
        assertSelectedSize(150)
    }

    @Test
    fun conflatedReversalDoesNotBlockLaterPersistedSize() {
        returnToPersistedSizeBeforeEcho()

        completeReversal()
        compose.runOnIdle {
            saved = 120
            published.intValue = 120
        }
        assertSelectedSize(120)
    }

    @Test
    fun cancelledReversalRestoresTheLastSavedSize() {
        returnToPersistedSizeBeforeEcho()
        compose.runOnIdle { published.intValue = 150 }
        assertSelectedSize(100)
        compose.runOnIdle { reversal.cancel() }
        assertSelectedSize(150)
    }

    private fun completeReversal() {
        compose.runOnIdle {
            saved = 100
            reversal.complete()
        }
        compose.waitForIdle()
    }

    private fun returnToPersistedSizeBeforeEcho() {
        compose.setContent {
            MaterialTheme {
                UiFontSizeSlider(published.intValue, readCurrent = { saved }) { selected ->
                    writes += selected
                    if (selected == 100) reversal else Job().apply {
                        saved = selected
                        complete()
                    }
                }
            }
        }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(100f)) }
        assertSelectedSize(100)
        compose.runOnIdle { assertEquals(listOf(150, 100), writes) }
    }

    private fun slider() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun assertSelectedSize(expected: Int) {
        val progress = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(expected.toFloat(), progress.current, 0f)
    }
}
