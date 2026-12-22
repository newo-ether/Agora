package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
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
        val apply = compose.onNodeWithTag("ApplyLibrary")
        apply.assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("beta", substring = true).performScrollTo().performClick()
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
}
