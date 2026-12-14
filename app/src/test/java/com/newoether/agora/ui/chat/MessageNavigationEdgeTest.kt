package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h720dp-mdpi")
class MessageNavigationEdgeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun thresholdIncludesPadding() = checkEdges(64)

    @Test fun thresholdWorksWithOffscreenSentinel() = checkEdges(0)

    private fun checkEdges(padding: Int) {
        val list = LazyListState()
        compose.setContent {
            LazyColumn(Modifier.size(200.dp), state = list, contentPadding = PaddingValues(vertical = padding.dp)) {
                item { Spacer(Modifier.size(100.dp, 500.dp)) }
                item { Spacer(Modifier.size(1.dp)) }
            }
        }
        fun check(offset: Int, top: Boolean, bottom: Boolean) {
            compose.runOnIdle { list.requestScrollToItem(0, offset) }
            compose.runOnIdle {
                assertEquals("top at $offset", top, list.canNavigateToTop(24))
                assertEquals("bottom at $offset", bottom, list.canNavigateToBottom(24, 1))
            }
        }
        val end = 501 + padding * 2 - 200
        check(0, false, true)
        check(23, false, true)
        check(24, true, true)
        check(end - 24, true, true)
        check(end - 23, true, false)
        check(end, true, false)
    }
}
