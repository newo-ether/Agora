package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatImeViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun repeatedKeyboardCyclesReuseDisplacedTurnsWithoutInvalidatingHost() {
        val height = mutableStateOf(60.dp)
        val entries = IntArray(100)
        var hostCommits = 0
        lateinit var coordinator: ChatScrollCoordinator
        compose.setContent {
            coordinator = rememberChatScrollCoordinator("test", 0)
            SideEffect { hostCommits++ }
            ChatViewportEffects(WindowInsets(0, 0, 0, 0), height) { _, bar ->
                LazyColumn(
                    state = coordinator.listState,
                    modifier = Modifier.size(320.dp, 400.dp),
                    contentPadding = PaddingValues(bottom = bar),
                ) {
                    items(entries.size, key = { it }) { index ->
                        DisposableEffect(index) {
                            entries[index]++
                            onDispose {}
                        }
                        Box(Modifier.height(100.dp))
                    }
                }
            }
        }
        compose.runOnIdle { coordinator.listState.requestScrollToItem(99) }
        val state = coordinator.listState
        val initial = compose.runOnIdle { state.firstVisibleItemIndex }
        val commits = hostCommits
        repeat(3) {
            for (step in 1..4) {
                compose.runOnIdle { height.value = (60 + 50 * step).dp }
                compose.runOnIdle { state.dispatchRawDelta(50f) }
            }
            compose.runOnIdle {
                assertTrue(state.firstVisibleItemIndex > initial)
                assertFalse(state.canScrollForward)
            }
            for (step in 3 downTo 0) compose.runOnIdle { height.value = (60 + 50 * step).dp }
            compose.runOnIdle {
                assertEquals(initial, state.firstVisibleItemIndex)
                assertFalse(state.canScrollForward)
                assertEquals(1, entries[initial])
            }
        }
        assertEquals(commits, hostCommits)
        compose.runOnIdle { state.requestScrollToItem(40, 7) }
        for (h in listOf(260, 60)) {
            compose.runOnIdle { height.value = h.dp }
            compose.runOnIdle {
                assertEquals(40, state.firstVisibleItemIndex)
                assertEquals(7, state.firstVisibleItemScrollOffset)
            }
        }
    }
}
