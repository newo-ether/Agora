package com.newoether.agora.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.chat.search.DrawerSearchBar
import com.newoether.agora.ui.settings.PillTabSwitcher

/** 12 dp above the bar, then the 56 dp search bar itself. */
internal val DrawerHeaderTopPadding = 12.dp
internal val DrawerHeaderBarHeight = 56.dp

/** The Conversations / Tasks pill row sits directly under the search bar. */
private val DrawerFilterBarGap = 8.dp
private val DrawerFilterBarHeight = 36.dp
internal val DrawerHeaderContentTop =
    DrawerHeaderTopPadding + DrawerHeaderBarHeight + DrawerFilterBarGap + DrawerFilterBarHeight

/** How far the gradient fades the list once the list has scrolled away from its top. */
private val DrawerHeaderFadeHeight = 40.dp

/** How far the floating header paints; the list scrolls under it and fades out inside it. */
internal val DrawerHeaderScrimHeight = DrawerHeaderContentTop + DrawerHeaderFadeHeight

/** 8 dp of breathing room below the bar before the first row. */
internal val DrawerListTopInset =
    DrawerHeaderBarHeight + DrawerFilterBarGap + DrawerFilterBarHeight + 8.dp

/**
 * The drawer's floating header: the search bar plus the Conversations / Tasks filter. It paints
 * over the list, which scrolls underneath the solid part and fades in the band below it.
 */
@Composable
internal fun ChatDrawerHeader(
    drawerSurface: Color,
    drawerVisible: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searching: Boolean,
    filterIndex: Int,
    onFilterSelect: (Int) -> Unit,
    scrolledFromTop: Float,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(DrawerHeaderScrimHeight),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(DrawerHeaderContentTop)
                .background(drawerSurface),
        ) {
            Spacer(modifier = Modifier.height(DrawerHeaderTopPadding))
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                DrawerSearchBar(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    searching = searching,
                    drawerVisible = drawerVisible,
                )
            }
            Spacer(modifier = Modifier.height(DrawerFilterBarGap))
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                PillTabSwitcher(
                    tabs = listOf(
                        stringResource(R.string.conversations),
                        stringResource(R.string.tasks),
                    ),
                    selectedIndex = filterIndex,
                    onSelect = onFilterSelect,
                    tabHeight = DrawerFilterBarHeight,
                )
            }
        }
        // Only once the content has scrolled up under the bar does the fade band appear.
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(DrawerHeaderFadeHeight)
                .background(
                    Brush.verticalGradient(
                        0f to drawerSurface.copy(alpha = scrolledFromTop),
                        1f to drawerSurface.copy(alpha = 0f),
                    ),
                ),
        )
    }
}
