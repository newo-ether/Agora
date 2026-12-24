package com.newoether.agora.ui.settings

import android.app.Application
import android.graphics.Outline
import androidx.camera.view.PreviewView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h720dp-port-mdpi")
class PeerScannerDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun portraitPreviewLeavesCancelAccessible() = checkPreview()

    @Test
    @Config(qualifiers = "en-w720dp-h320dp-land-mdpi")
    fun landscapePreviewShrinksAboveCancel() = checkPreview()

    private fun checkPreview() {
        var dismissed = false
        lateinit var view: PreviewView
        compose.setContent {
            val context = LocalContext.current
            view = remember(context) { scannerPreview(context) }
            MaterialTheme { PeerScannerDialog(view) { dismissed = true } }
        }
        compose.waitForIdle()
        val preview = compose.onNodeWithTag("PeerScannerPreview").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cancel = compose.onNodeWithText(view.context.getString(R.string.cancel)).assertIsDisplayed()
        val width = preview.right - preview.left
        assertTrue(width > 0.dp)
        assertEquals(width, preview.bottom - preview.top)
        assertTrue(preview.bottom < cancel.getUnclippedBoundsInRoot().top)
        compose.runOnIdle {
            assertEquals(PreviewView.ImplementationMode.COMPATIBLE, view.implementationMode)
            assertTrue(view.clipToOutline)
            val outline = Outline()
            view.outlineProvider.getOutline(view, outline)
            assertTrue(outline.radius > 0f)
        }
        cancel.performTouchInput { click() }
        compose.runOnIdle { assertTrue(dismissed) }
    }
}
