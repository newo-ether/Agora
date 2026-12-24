package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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

    @Test
    fun failedSaveAndReadRestoreLastKnownSizeAndAllowLaterChanges() {
        published.intValue = 120
        var unavailable = true
        compose.setContent {
            MaterialTheme {
                UiFontSizeSlider(published.intValue, readCurrent = {
                    if (unavailable) throw IOException("Storage unavailable")
                    saved
                }) { reversal }
            }
        }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }
        assertSelectedSize(150)
        compose.runOnIdle { reversal.cancel() }
        assertSelectedSize(120)

        compose.runOnIdle {
            unavailable = false
            saved = 90
            published.intValue = 90
        }
        assertSelectedSize(90)
    }

    @Test
    fun returningToFailedSizeDuringRecoveryQueuesAnotherSave() {
        val firstSave = Job()
        val retry = Job()
        val recoveryStarted = CompletableDeferred<Unit>()
        val recovery = CompletableDeferred<Int>()
        compose.setContent {
            MaterialTheme {
                UiFontSizeSlider(published.intValue, readCurrent = {
                    if (recoveryStarted.complete(Unit)) {
                        // Let the stale read return even if the retry cancels its coroutine.
                        withContext(NonCancellable) { recovery.await() }
                    } else {
                        saved
                    }
                }) { selected ->
                    writes += selected
                    if (writes.size == 1) firstSave else retry
                }
            }
        }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }

        try {
            compose.runOnIdle { firstSave.cancel() }
            compose.waitUntil { recoveryStarted.isCompleted }
            slider().performTouchInput {
                down(center)
                moveTo(Offset(-32f, center.y), delayMillis = 200)
            }
            assertSelectedSize(80)
            slider().performTouchInput {
                moveTo(Offset(width + 32f, center.y), delayMillis = 200)
                up()
            }
            compose.runOnIdle {
                assertEquals(listOf(150, 150), writes)
                saved = 150
                retry.complete()
            }
            assertSelectedSize(150)
        } finally {
            compose.runOnIdle { recovery.complete(100) }
        }
        assertSelectedSize(150)
    }

    @Test
    fun failedLaterSaveAndReadRestoreSuccessfulEarlierSave() {
        val firstSave = Job()
        val secondSave = Job()
        compose.setContent {
            MaterialTheme {
                UiFontSizeSlider(published.intValue, readCurrent = {
                    throw IOException("Storage unavailable")
                }) { selected ->
                    writes += selected
                    when (selected) {
                        150 -> firstSave
                        120 -> secondSave
                        else -> Job().apply { complete() }
                    }
                }
            }
        }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(120f)) }
        compose.runOnIdle {
            assertEquals(listOf(150, 120), writes)
            firstSave.complete()
            published.intValue = 150
        }
        assertSelectedSize(120)

        compose.runOnIdle { secondSave.cancel() }
        assertSelectedSize(150)

        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(110f)) }
        compose.runOnIdle { assertEquals(listOf(150, 120, 110), writes) }
        assertSelectedSize(110)
    }

    @Test
    fun remountedSliderCanReturnToPublishedSizeWhilePreviousSaveIsPending() {
        val page = mutableIntStateOf(0)
        val firstSave = Job()
        compose.setContent {
            MaterialTheme {
                key(page.intValue) {
                    UiFontSizeSlider(published.intValue, readCurrent = { saved }) { selected ->
                        writes += selected
                        if (selected == 150) firstSave else reversal
                    }
                }
            }
        }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }
        compose.runOnIdle { page.intValue++ }
        assertSelectedSize(100)
        slider().performTouchInput {
            down(center)
            moveTo(Offset(width + 32f, center.y), delayMillis = 200)
        }
        assertSelectedSize(150)
        slider().performTouchInput {
            moveTo(Offset(width * 2f / 7f, center.y), delayMillis = 200)
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf(150, 100), writes)
            saved = 150
            firstSave.complete()
            published.intValue = 150
        }
        assertSelectedSize(100)
        completeReversal()
        compose.runOnIdle { published.intValue = 100 }
        assertSelectedSize(100)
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
