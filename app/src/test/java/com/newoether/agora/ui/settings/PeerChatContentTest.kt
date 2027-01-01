package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.ui.chat.activeRecord
import com.newoether.agora.viewmodel.managementActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
class PeerChatContentTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var list: LazyListState
    private val statuses = mutableStateOf(mapOf("240" to "Paused"))
    private var refreshes = 0
    private val changes = mutableListOf<Pair<String, Boolean>>()

    @Test fun remoteAndDeviceSyncShareTheGroupAfterNetwork() {
        val network = baseSettingsGroups.single { it.titleRes == R.string.settings_group_network }
        assertEquals(listOf("proxy", "webui"), network.items.map { it.key })
        val devices = baseSettingsGroups.single { group -> group.items.any { it.key == "sync" } }
        assertEquals(R.string.remote_devices, devices.titleRes)
        assertEquals(baseSettingsGroups.indexOf(network) + 1, baseSettingsGroups.indexOf(devices))
        assertEquals(listOf("remote", "sync"), devices.items.map { it.key })
    }

    private fun open(records: List<PeerRecord> = emptyList(), details: (PeerRecord) -> Unit = {}) {
        val chats = (0..240).map {
            ChatConversation(id = it.toString(), title = if (it % 2 == 0) "Result $it" else "Other $it")
        }
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp, 600.dp)) {
                    list = rememberLazyListState()
                    PeerChatContent(
                        conversations = chats,
                        paired = true,
                        shares = PeerShares(setOf("2", "240")),
                        statuses = statuses,
                        listState = list,
                        refreshing = false,
                        onRefresh = { refreshes++ },
                        onBack = {},
                        onChange = { id, enable -> changes.add(id to enable) },
                        management = PeerManagement(
                            records = records,
                            onDetails = details,
                        ),
                    ) { Text("Connection") }
                }
            }
        }
    }

    @Test
    fun sharedFilterIncludesPausedChatsAndKeepsSearchAndSharingIntact() {
        open(listOf(PeerRecord("root", "240", "Result 240")))
        compose.onNodeWithText("Shared only · 2").performClick()
        compose.onNodeWithText("Result 0").assertDoesNotExist()
        compose.onNodeWithText("Result 2").assertIsDisplayed()
        compose.onNodeWithText("Device sync paused").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("240")
        compose.onNodeWithText("Result 2").assertDoesNotExist()
        compose.onNodeWithText("Shared only · 2").performClick()
        compose.onNodeWithText("Result 240").assertIsDisplayed()
        compose.onNodeWithText("Result 0").assertDoesNotExist()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    @Test
    fun switchResumesIndividualPauseButDevicePauseLeavesItOn() {
        open(listOf(PeerRecord("active", "2", "Result 2", paused = true),
            PeerRecord("other", "240", "Result 240")))
        compose.onNodeWithText("Shared only · 2").performClick()
        compose.onNodeWithText("Result 2").performClick()
        compose.onNodeWithText("Result 240").performClick()
        compose.runOnIdle { assertEquals(listOf("2" to true, "240" to false), changes) }
    }

    @Test
    fun detailsAndRecoveryNeverToggleSharing() {
        val active = PeerRecord("active", "2", "Result 2", paused = true)
        val recovery = PeerRecord("new", "local", "Recovered branch", recovery = true, preview = "My offline reply")
        var opened: PeerRecord? = null
        open(listOf(active, recovery)) { opened = it }
        compose.onNodeWithText("Recovered Changes").assertIsDisplayed()
        compose.onNodeWithText("My offline reply").performClick()
        compose.runOnIdle { assertEquals(recovery, opened) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(7)
        compose.onNodeWithContentDescription("Sync Details").performClick()
        compose.runOnIdle {
            assertEquals(active, opened)
            assertTrue(changes.isEmpty())
        }
    }

    @Test
    fun onlyRestorableChatsAppearInTrashEvenWhenPurgeIsPending() {
        val active = PeerRecord("1", "chat", "First", other = "Second")
        val deleted = active.copy(root = "2", deleted = 123L)
        val removed = active.copy(root = "3", removed = true)
        val purged = deleted.copy(root = "4", purged = true)
        val recovered = active.copy(root = "5", recovery = true)
        val rows = listOf(active, deleted, removed, purged, recovered)
        assertEquals(active, rows.activeRecord("chat"))
        assertEquals(listOf("restore", "purge"), deleted.managementActions())
        assertEquals(listOf("recover"), recovered.managementActions())
        assertEquals(listOf("reopen"), removed.managementActions())
        assertEquals(listOf("keep", "alternate", "pause", "copy", "remove", "trash"), active.managementActions())
        assertTrue(purged.managementActions().isEmpty())
        val unavailable = deleted.copy(conversationId = null)
        assertTrue(unavailable.managementActions().isEmpty())
        assertEquals(listOf(deleted), peerSections(rows + unavailable)[PeerSection.TRASH])
        open(listOf(deleted, purged))
        compose.onNodeWithText("Empty Trash").assertIsDisplayed()
        compose.onNodeWithText("Permanently Deleted").assertDoesNotExist()
    }

    @Test
    fun allChatsAndSearchReachEndAndStatusDoesNotRepositionList() {
        open()
        compose.onNodeWithText("Conversation Sync").assertDoesNotExist()
        val fieldHeight = compose.onNode(hasSetTextAction()).fetchSemanticsNode().size.height
        compose.runOnIdle {
            val items = list.layoutInfo.visibleItemsInfo
            val search = items.single { it.key == "sync_search" }
            val first = items.single { it.key == "chat:0" }
            assertEquals(search.offset + search.size, first.offset)
            assertEquals(fieldHeight + 20, search.size)
        }
        val column = compose.onNode(hasScrollToIndexAction())
        fun end() {
            val count = compose.runOnIdle { list.layoutInfo.totalItemsCount }
            column.performScrollToIndex(count - 1)
            compose.onNodeWithText("Result 240").assertIsDisplayed()
        }
        compose.runOnIdle { assertTrue(list.layoutInfo.visibleItemsInfo.size < 40) }
        end()
        compose.runOnIdle { assertEquals(1, refreshes) }
        column.performScrollToIndex(0)
        compose.onNode(hasSetTextAction()).performTextInput("result")
        compose.runOnIdle { assertEquals(126, list.layoutInfo.totalItemsCount) }
        end()
        val previous = compose.runOnIdle { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
        compose.runOnIdle { statuses.value = mapOf("240" to "Synced") }
        compose.onNodeWithText("Full conversation · Synced").assertIsDisplayed()
        for ((state, label) in listOf("Some chats pending" to "Pending", "Missing attachment" to "Attachment unavailable",
            "Transferring attachments" to "Transferring attachments", "Paused" to "Paused")) {
            compose.runOnIdle { statuses.value = mapOf("240" to state) }
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.runOnIdle {
            assertEquals(previous, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
            assertEquals(2, refreshes)
        }
    }

    @Test
    fun pairedDesktopShowsItsAddressAndKeepsForgetSeparateFromPause() {
        var paused = false
        var forget = false
        compose.setContent {
            MaterialTheme {
                PairedDesktopRow("192.168.0.5", true, "Synced", { paused = !it }, { forget = true })
            }
        }
        compose.onNodeWithText("Synced · 192.168.0.5").assertIsDisplayed()
        compose.onNodeWithContentDescription("Forget Device").performClick()
        compose.runOnIdle { assertTrue(forget && !paused) }
        compose.onNodeWithText("Windows").performClick()
        compose.runOnIdle { assertTrue(paused) }
    }

    @Test
    fun everyEnabledChatSharesItsTreeAndCanStopDirectly() {
        open()
        compose.onNodeWithText("Result 0").performClick()
        compose.onNodeWithText("Share Full Conversation?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("0" to true), changes) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.onNodeWithText("Result 2").performClick()
        compose.onNodeWithText("Upgrade").assertDoesNotExist()
        compose.onNodeWithText("Stop Sharing?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("0" to true, "2" to false), changes) }
    }
}
