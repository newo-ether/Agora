package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.remote.*
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.robolectric.RuntimeEnvironment

internal abstract class RemoteConversationFixture {
    @get:Rule val compose = createComposeRule()
    protected var state by mutableStateOf(RemoteState(
        restoring = false, deviceId = "device",
        devices = listOf(RemoteDevice("device", "Computer", "http://computer", RemoteDeviceStatus.CONNECTED,
            desktopStatus = RemoteDeviceStatus.CONNECTED)),
        session = RemoteSession("draft", "", "", 0), draftSessionId = "draft",
        drafts = mapOf("device/draft" to "Unsent draft"),
    ))
    protected val vmState = MutableStateFlow(state)
    protected val vm = mockk<RemoteViewModel>(relaxed = true)
    protected val settings = mockk<SettingsRepository>(relaxed = true)
    protected fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    protected val capsuleMode = MutableStateFlow("grouped")
    protected val scrolls = ScrollRequestCoordinator()
    protected val branches = com.newoether.agora.remote.RemoteBranchSwitch()
    protected val replacements = com.newoether.agora.viewmodel.BranchReplacementTransitionCoordinator()
    protected val feedback = mockk<AgoraHaptics>(relaxed = true)

    protected fun show(withNavigation: Boolean = false, switches: RemoteBranchSwitch = branches) {
        vmState.value = state
        every { vm.state } answers { vmState.apply { if (!withNavigation) value = state } }
        every { vm.regenerationTransitions } returns replacements
        every { vm.branchSwitches } returns switches
        every { vm.animatedScrollRequest } returns scrolls.request
        every { vm.completeAnimatedScroll(any()) } answers { scrolls.complete(firstArg()) }
        every { settings.appearance.blurEffectsEnabled.state } returns MutableStateFlow(false)
        every { settings.appearance.amoledEnabled.state } returns MutableStateFlow(false)
        every { settings.appearance.parseInlineDollarMath.state } returns MutableStateFlow(false)
        every { settings.appearance.stickToBottom.state } returns MutableStateFlow(true)
        every { settings.appearance.messageNavigation.state } returns MutableStateFlow(true)
        every { settings.appearance.autoWrapCodeBlocks.state } returns MutableStateFlow(true)
        every { settings.appearance.toolCallDisplayMode.state } returns MutableStateFlow(ToolCallDisplayModes.DEFAULT)
        every { settings.appearance.thinkingSegmentDisplayMode.state } returns MutableStateFlow(ThinkingSegmentDisplayModes.DEFAULT)
        every { settings.appearance.autoExpandActiveGroup.state } returns MutableStateFlow(true)
        every { settings.appearance.subagentCapsuleDisplayMode.state } returns capsuleMode
        compose.setContent {
            MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalAgoraHaptics provides feedback) {
                    if (withNavigation) RemoteScreen(vm, settings, true, {}, { _, _ -> })
                    else RemoteConversation(state, vm, settings, true, {}, { _, _ -> })
                }
            }
        }
    }
}
