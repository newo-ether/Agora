package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.MaterialTheme
import com.newoether.agora.ui.theme.AgoraTheme
import com.newoether.agora.ui.theme.ColorSchemePreset
import com.newoether.agora.ui.theme.ThemeMode
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.newoether.agora.model.sync.LibraryReplica
import com.newoether.agora.sync.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h720dp-port-mdpi")
class LibraryReviewDialogTest {
    @get:Rule val compose = createComposeRule()
    private var saved: Pair<String, String>? = null
    private var page: Int? = null

    private fun show() {
        val prefix = "same text\n".repeat(1000)
        fun option(source: LibrarySource, suffix: String) = LibraryOption(suffix, source,
            mapOf(LibraryField.NAME to "notes.md", LibraryField.CONTENT to prefix + suffix))
        val review = LibraryReview(LibraryRow("id", "key", LibraryReplica(), ""), 0, 2,
            listOf(option(LibrarySource.LOCAL, "alpha"), option(LibrarySource.PEER, "beta"),
                LibraryOption("remove", LibrarySource.COPY, emptyMap())))
        compose.setContent {
            MaterialTheme {
                LibraryReviewDialog(review, 3, "Saved Memories", "Desktop", false, false,
                    {}, { page = it }, { value, name -> saved = value.ref to name })
            }
        }
    }

    @Test fun selectionRenameAndPreviewAreDraftsUntilSave() {
        show()
        snapshot("android-compare")
        val apply = compose.onNodeWithTag("ApplyLibrary")
        apply.assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("beta", substring = true).performScrollTo().performClick()
        compose.onNodeWithTag("RenameLibrary").performScrollTo().performClick()
        val rename = compose.onNodeWithTag("LibraryRename")
        rename.performScrollTo().performTextInput("NUL.md")
        apply.assertIsNotEnabled()
        rename.performTextReplacement("new.md")
        compose.onAllNodesWithText("Preview")[1].performScrollTo().performClick()
        compose.onNodeWithText("new.md").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        assertNull(saved)
        apply.assertIsDisplayed().performClick()
        assertEquals("beta" to "new.md", saved)
    }

    @Test
    @Config(qualifiers = "en-w720dp-h320dp-land-mdpi")
    fun landscapeDeleteHasASeparateConfirmationAndBackNeverSaves() {
        show()
        compose.onNodeWithContentDescription("Next").performClick()
        assertEquals(1, page)
        val remove = compose.onNodeWithTag("RemoveLibrary")
        remove.performScrollTo().performClick()
        compose.onNodeWithText("Back").assertIsDisplayed().performClick()
        assertNull(saved)
        remove.performScrollTo().performClick()
        compose.onNodeWithText("Delete").assertIsDisplayed().performClick()
        assertEquals("remove" to "", saved)
    }

    private fun snapshot(name: String) {
        val folder = System.getenv("AGORA_UI_SCREENSHOTS") ?: return
        val image = compose.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last()
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        java.io.File(folder, "$name.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun reviewButtonIsIndependentOfSharing() {
        var toggled = 0
        var opened = 0
        compose.setContent {
            AgoraTheme(ThemeMode.DARK, ColorSchemePreset.OCEAN) {
                androidx.compose.material3.Surface {
                    LibraryCategoryRow(1, "System Prompts", Icons.Rounded.Psychology, 3, false,
                        { toggled++ }, { opened++ })
                }
            }
        }
        snapshot("android-review-button")
        compose.onNodeWithTag("ReviewLibrary1").assertIsDisplayed().performClick()
        assertEquals(1, opened)
        assertEquals(0, toggled)
        compose.onNode(isToggleable()).performClick()
        assertEquals(1, toggled)
        assertEquals(1, opened)
    }

    @Test fun onePromptNeedsNoRadioAndPreviewRetainsEveryRole() {
        val prompt = LibraryOption("local", LibrarySource.LOCAL, mapOf(
            LibraryField.NAME to "aa", LibraryField.SYSTEM to "AAaaajj",
            LibraryField.USER to "{{prompt}}", LibraryField.ASSISTANT to "{{prompt}}"))
        val review = LibraryReview(LibraryRow("id", "key", LibraryReplica(), ""), 0, 1,
            listOf(prompt, LibraryOption("delete", LibrarySource.COPY, emptyMap())))
        compose.setContent {
            AgoraTheme(ThemeMode.DARK, ColorSchemePreset.OCEAN) {
                LibraryReviewDialog(review, 1, "System Prompts", "Desktop", false, false,
                    {}, {}, { option, name -> saved = option.ref to name })
            }
        }
        compose.onNodeWithText("aa").assertIsDisplayed()
        compose.onNodeWithText("Compare Versions").assertDoesNotExist()
        compose.onNodeWithText("{{prompt}}").assertDoesNotExist()
        compose.onNodeWithTag("LibraryRename").assertDoesNotExist()
        compose.onNodeWithText("Keep").assertIsDisplayed()
        snapshot("android-single")
        compose.onNodeWithText("Preview").performClick()
        compose.onAllNodesWithText("{{prompt}}").assertCountEquals(2)
        compose.onNodeWithText("Back").performClick()
        assertNull(saved)
        compose.onNodeWithTag("ApplyLibrary").performClick()
        assertEquals("local" to "", saved)
    }
}
