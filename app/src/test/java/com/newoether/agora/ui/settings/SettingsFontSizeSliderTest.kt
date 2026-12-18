package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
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

    private val persisted = MutableStateFlow(100)
    private val writes = mutableListOf<Int>()
    private val settings = mockk<SettingsRepository> {
        every { uiFontScalePercent } returns persisted
        every { setUiFontScalePercent(any()) } answers {
            writes += firstArg<Int>()
            Job()
        }
    }

    @Test
    fun returningToPersistedSizeBeforeEchoWritesBothSelections() {
        returnToPersistedSizeBeforeEcho()

        compose.runOnIdle { persisted.value = 150 }
        compose.runOnIdle { persisted.value = 100 }
        assertSelectedSize(100)
    }

    @Test
    fun conflatedReversalDoesNotBlockLaterPersistedSize() {
        returnToPersistedSizeBeforeEcho()

        compose.runOnIdle { persisted.value = 120 }
        assertSelectedSize(120)
    }

    private fun returnToPersistedSizeBeforeEcho() {
        compose.setContent { MaterialTheme { UiFontSizeSlider(settings) } }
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
