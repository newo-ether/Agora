package com.newoether.agora.ui.settings.datacontrol

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackupCountDropdownTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Test fun inputPreservesPositiveCountsAndRejectsInvalidOrOverflowingValues() {
        for (text in listOf("", " ", "-1", "+1", "0", "1.5", "1a", "2147483648")) assertNull(parseBackupCount(text))
        assertEquals(365, parseBackupCount(" 365 "))
        assertEquals(42, parseBackupCount("٤٢"))
        assertEquals(Int.MAX_VALUE, parseBackupCount(Int.MAX_VALUE.toString()))
    }

    @Test fun shortenedMenuEditsACustomValueOnlyAfterConfirmation() {
        val saved = mutableListOf<Int>()
        compose.setContent { BackupCountDropdown(365) { saved += it } }
        fun open() {
            compose.onNodeWithText(label(R.string.auto_backup_max_count)).performClick()
            compose.onNodeWithText("180").assertDoesNotExist()
            compose.onNodeWithText(label(R.string.auto_backup_count_custom)).performClick()
            compose.onNode(hasSetTextAction()).assertTextContains("365")
        }
        open()
        compose.onNode(hasSetTextAction()).performTextReplacement("0")
        compose.onNodeWithText(label(R.string.save)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.cancel)).performClick()
        compose.runOnIdle { assertEquals(emptyList<Int>(), saved) }
        open()
        compose.onNode(hasSetTextAction()).performTextReplacement("23")
        compose.onNodeWithText(label(R.string.save)).performClick()
        compose.runOnIdle { assertEquals(listOf(23), saved) }
    }

    @Test fun commonCountsStillSaveInOneStep() {
        val saved = mutableListOf<Int>()
        compose.setContent { BackupCountDropdown(2) { saved += it } }
        compose.onNodeWithText(label(R.string.auto_backup_max_count)).performClick()
        compose.onNodeWithText("7").performClick()
        compose.runOnIdle { assertEquals(listOf(7), saved) }
    }
}
