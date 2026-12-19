package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.ui.theme.AgoraTheme
import com.newoether.agora.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w408dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeerRecordContentTest {
    @get:Rule val compose = createComposeRule()

    private val peer = "Desktop · 12ABCDEF"
    private val chat = PeerRecord("root", "chat", "Project notes")
    private val actions = mutableListOf<Pair<String, Boolean>>()

    private fun show(record: PeerRecord, narrow: Boolean = false) {
        compose.setContent {
            AgoraTheme(themeMode = if (narrow) ThemeMode.LIGHT else ThemeMode.DARK) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, if (narrow) 1.6f else 1f)) {
                    Surface(
                        Modifier.width(if (narrow) 320.dp else 408.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        PeerRecordContent(record, peer, "Synced", 1_800_000_000_000L, false, null) { name, confirm ->
                            actions.add(name to confirm)
                        }
                    }
                }
            }
        }
    }

    @Test fun metadataSharesOneLineAndOnlyDestructiveActionsRequestConfirmation() {
        show(chat)
        val device = compose.onNodeWithText(peer).getUnclippedBoundsInRoot()
        val status = compose.onNodeWithText("Synced").getUnclippedBoundsInRoot()
        assertTrue(device.right <= status.left && status.top < device.bottom)
        compose.onNodeWithText("Last confirmed", substring = true).assertIsDisplayed()
        listOf("Pause Sync", "Save a Local Copy", "Remove from This Device", "Move to Trash").forEach {
            compose.onNodeWithText(it).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("pause" to false, "copy" to false, "remove" to true, "trash" to true), actions)
    }

    @Test fun narrowLayoutWrapsStatusBeforeTheTimestampAndKeepsTrashReachable() {
        show(chat.copy(title = "A long title that wraps over multiple lines"), narrow = true)
        val device = compose.onNodeWithText(peer).getUnclippedBoundsInRoot()
        val status = compose.onNodeWithText("Synced").getUnclippedBoundsInRoot()
        val time = compose.onNodeWithText("Last confirmed", substring = true).getUnclippedBoundsInRoot()
        assertTrue(device.bottom <= status.top && status.bottom <= time.top)
        compose.onNodeWithText("Move to Trash").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("trash" to true, actions.single())
    }

    @Test fun offlineRecoveryHasNoDeviceOrDeliveryClaim() {
        show(chat.copy(recovery = true, preview = "An offline edit"))
        compose.onNodeWithText(peer).assertDoesNotExist()
        compose.onNodeWithText("Synced").assertDoesNotExist()
        compose.onNodeWithText("An offline edit").assertIsDisplayed()
        compose.onNodeWithText("Save a Local Copy").performClick()
        assertEquals("recover" to false, actions.single())
    }
}
