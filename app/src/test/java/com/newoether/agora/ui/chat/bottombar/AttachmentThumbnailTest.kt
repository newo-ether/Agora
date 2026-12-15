package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.viewmodel.AttachmentPolicy
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class AttachmentThumbnailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactThumbnailPreviewsOnTapAndEditsOnLongPress() {
        val owner = DeliveryOwner("draft", mockk(), AttachmentPolicy(AttachmentModes(), true, true))
        val file = SelectedAttachment(uri = "note", type = "file", fileName = "a.txt",
            mimeType = "text/plain", preparedText = "hello", draftOriginal = "note")
        val previews = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                AttachmentPreviewRow(listOf(file), editable = true, onRemove = {}, onRetry = {},
                    onAllMediaClick = null, onFileContentClick = { _, text -> previews += text },
                    onPdfPagesClick = null, delivery = owner)
            }
        }
        val tile = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        tile.assertWidthIsEqualTo(64.dp).assertHeightIsEqualTo(64.dp)
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
        tile.performTouchInput { click() }
        compose.onNodeWithText("Send As").assertDoesNotExist()
        tile.performTouchInput { longClick() }
        compose.onNodeWithText("Send As").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("hello"), previews) }
    }
}
