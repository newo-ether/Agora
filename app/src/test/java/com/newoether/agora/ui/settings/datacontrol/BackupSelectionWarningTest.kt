package com.newoether.agora.ui.settings.datacontrol

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.data.DataExporter.ExportCategory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackupSelectionWarningTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)
    private fun node(id: Int) = compose.onNodeWithText(label(id))
    private val home = R.string.export_category_home
    private val keys = R.string.export_category_api_keys
    private val both = R.string.backup_home_and_keys_warning
    private val homeOnly = R.string.backup_home_only_warning
    private val keysOnly = R.string.auto_backup_api_key_warning

    private fun warning(expected: Int?) {
        for (id in listOf(both, homeOnly, keysOnly, R.string.home_backup_warning, R.string.export_api_keys_warning)) {
            compose.onAllNodesWithText(label(id)).assertCountEquals(if (id == expected) 1 else 0)
        }
        compose.onAllNodes(isToggleable()).assertCountEquals(6)
        compose.onNode(hasText(label(home)) and hasText(label(R.string.home_backup_scope))).assertExists()
    }

    @Test fun scheduledBackupHasOneWarningAndOnlySavesOnConfirmation() {
        var saved: Set<String>? = null
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AutoBackupCategoriesDialog(setOf("settings", "sandbox_home", "api_keys"), {}) { saved = it }
            }
        }
        warning(both)
        node(home).performScrollTo().assertIsDisplayed().assertIsOn().performClick()
        warning(keysOnly)
        node(keys).performScrollTo().assertIsDisplayed().assertIsOn().performClick()
        warning(null)
        node(R.string.home_backup_scope).performScrollTo().assertIsDisplayed().performClick()
        warning(homeOnly)
        compose.runOnIdle { assertNull(saved) }
        node(R.string.ok).performClick()
        compose.runOnIdle { assertEquals(setOf("settings", "sandbox_home"), saved) }
    }

    @Test fun manualExportUsesTheSameSingleNoticeAndPreservesSecretOptIn() {
        var exported: Set<ExportCategory>? = null
        var includeSecrets = false
        compose.setContent {
            ExportDataDialog(1, 2, 3, {}) { categories, include ->
                exported = categories
                includeSecrets = include
            }
        }
        warning(homeOnly)
        node(keys).performScrollTo().assertIsDisplayed().assertIsOff().performClick()
        warning(both)
        node(home).performScrollTo().assertIsDisplayed().performClick()
        warning(keysOnly)
        node(keys).performScrollTo().assertIsDisplayed().performClick()
        warning(null)
        node(keys).performScrollTo().assertIsDisplayed().performClick()
        node(R.string.export_button).performClick()
        compose.runOnIdle {
            assertTrue(includeSecrets)
            assertTrue(ExportCategory.API_KEYS in checkNotNull(exported))
            assertFalse(ExportCategory.SANDBOX_HOME in checkNotNull(exported))
        }
    }
}
