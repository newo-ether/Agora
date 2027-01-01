package com.newoether.agora.util

import android.app.Application
import android.widget.Magnifier
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

// Robolectric has no compositor surface for the magnifier. Leave selection and popups real.
@Implements(Magnifier::class)
class SelectionMagnifierShadow {
    @Implementation fun show(x: Float, y: Float) = Unit
    @Implementation fun show(x: Float, y: Float, mx: Float, my: Float) = Unit
    @Implementation fun update() = Unit
    @Implementation fun dismiss() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi", shadows = [SelectionMagnifierShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LazyTextSelectionContainerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun replacingTheSelectedNodeUnderTheSameRowKeyRetiresDragHandles() {
        val list = LazyListState()
        val variant = mutableStateOf("plain")
        compose.setContent {
            LazyTextSelectionContainer(list, "document", Modifier.size(360.dp, 200.dp)) {
                val type = variant.value
                LazyColumn(state = list) {
                    item(key = "stable", contentType = type) {
                        key(type) { Text("Selectable $type", Modifier.height(50.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithText("Selectable plain").performTouchInput { longClick(Offset(20f, 10f)) }
        compose.onAllNodes(isPopup()).assertCountEquals(2)
        compose.runOnIdle { variant.value = "styled" }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        compose.onNodeWithText("Selectable styled").performTouchInput { longClick(Offset(20f, 10f)) }
        compose.onAllNodes(isPopup()).assertCountEquals(2)
    }

    @Test fun aChangedViewportReleasesTheOldDragHandlesAndSupportsReselection() {
        val list = LazyListState()
        val rows = mutableStateOf((0 until 60).toList())
        compose.setContent {
            LazyTextSelectionContainer(list, "document", Modifier.size(360.dp, 200.dp)) {
                val visibleRows = rows.value
                LazyColumn(state = list) {
                    items(visibleRows.size, key = { visibleRows[it] }) { index ->
                        Text("Selectable paragraph ${visibleRows[index]}", Modifier.height(50.dp))
                    }
                }
            }
        }
        fun select(row: Int) {
            compose.onNodeWithText("Selectable paragraph $row").performTouchInput {
                longClick(Offset(20f, 10f))
            }
            compose.onAllNodes(isPopup()).assertCountEquals(2)
            compose.onAllNodes(isPopup())[1].performTouchInput {
                down(center)
                moveBy(Offset(16f, 0f))
                up()
            }
            compose.onAllNodes(isPopup()).assertCountEquals(2)
        }
        select(1)
        compose.runOnIdle { list.requestScrollToItem(30) }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        select(31)
        compose.runOnIdle { rows.value = rows.value.filterNot { it == 31 } }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        select(32)
        compose.runOnIdle { rows.value = rows.value.reversed() }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
    }
}
