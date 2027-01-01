package com.newoether.agora.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.ui.chat.search.DrawerSearchBar
import com.newoether.agora.ui.chat.search.SearchResultItem
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.theme.ChatType
import com.newoether.agora.util.verticalEdgeFade
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.ui.chat.search.DrawerSearchState
import com.newoether.agora.data.CustomProviderConfig

/** 12 dp above the bar, then the 56 dp search bar itself. */
private val DrawerHeaderTopPadding = 12.dp
private val DrawerHeaderBarHeight = 56.dp
private val DrawerHeaderContentTop = DrawerHeaderTopPadding + DrawerHeaderBarHeight

/** How far the gradient fades the list once the list has scrolled away from its top. */
private val DrawerHeaderFadeHeight = 40.dp

/** How far the floating header paints; the list scrolls under it and fades out inside it. */
private val DrawerHeaderScrimHeight = DrawerHeaderContentTop + DrawerHeaderFadeHeight

/** 8 dp of breathing room below the bar before the first row. */
private val DrawerListTopInset = DrawerHeaderBarHeight + 8.dp


@Composable
internal fun rememberDrawerListScroll(
    firstCommit: kotlinx.coroutines.flow.Flow<String>,
    selectedId: kotlinx.coroutines.flow.StateFlow<String?>,
    conversationListState: LazyListState,
    conversations: List<ChatConversation>,
    conversationKeys: List<String>,
    search: DrawerSearchState,
): (String) -> Unit {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val density = LocalDensity.current
    val latestConversations by rememberUpdatedState(conversations)
    val latestConversationKeys by rememberUpdatedState(conversationKeys)
    val latestMotionPolicy by rememberUpdatedState(motionPolicy)
    LaunchedEffect(firstCommit, selectedId, conversationListState) {
        firstCommit.collect { conversationId ->
            if (selectedId.value != conversationId) return@collect
            snapshotFlow {
                val currentConversations = latestConversations
                currentConversations.firstOrNull()?.id == conversationId &&
                    conversationListState.layoutInfo.totalItemsCount ==
                        latestConversationKeys.size + DrawerActionRows
            }.first { ready -> ready }
            if (selectedId.value != conversationId) return@collect
            if (latestMotionPolicy.allowProgrammaticScrollMotion) {
                conversationListState.animateToAbsoluteTop(
                    estimatedItemSizePx = with(density) { 44.dp.toPx() },
                    minimumStepPx = with(density) { 2.dp.toPx() },
                    feedbackSpec = SendFeedbackScrollSpec,
                )
            } else {
                conversationListState.scrollToItem(0)
            }
        }
    }
    val requestPinScroll = rememberDrawerPinScroll(
        listState = conversationListState,
        conversations = conversations,
        itemCount = conversationKeys.size + DrawerActionRows,
        searchActive = search.isActive,
    )
    SideEffect {
        val firstVisibleIndex = conversationListState.firstVisibleItemIndex
        val firstVisibleConversationId = conversationListState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == firstVisibleIndex }
            ?.key
            ?.toString()
        val indexedConversationId = conversationKeys.getOrNull(firstVisibleIndex - DrawerActionRows)
        if (
            !search.isActive &&
            conversationListState.layoutInfo.totalItemsCount == conversationKeys.size + DrawerActionRows &&
            firstVisibleConversationId != null &&
            indexedConversationId != null &&
            indexedConversationId != firstVisibleConversationId &&
            firstVisibleConversationId in conversationKeys
        ) {
            conversationListState.requestScrollToItem(
                firstVisibleIndex,
                conversationListState.firstVisibleItemScrollOffset,
            )
        }
    }
    return requestPinScroll
}

@Composable
internal fun DrawerListPresentation(
    conversationListState: LazyListState,
    searchListState: LazyListState,
    search: DrawerSearchState,
    drawerVisible: Boolean,
    isConversationListLoading: Boolean,
    conversationsByKey: Map<String, ChatConversation>,
    customProviders: List<CustomProviderConfig>,
    openConversation: (String) -> Unit,
    onSettingsButtonTop: (Float) -> Unit,
    onSettingsClick: () -> Unit,
    rows: LazyListScope.() -> Unit,
) {
    val density = LocalDensity.current
    val activeListState = if (search.isActive) searchListState else conversationListState
    val edgeFadeTolerancePx = with(density) { DrawerEdgeFadeTolerance.roundToPx() }
    val atTop by remember(activeListState, edgeFadeTolerancePx) {
        derivedStateOf {
            isDrawerListAtTop(
                firstVisibleItemIndex = activeListState.firstVisibleItemIndex,
                firstVisibleItemScrollOffsetPx =
                    activeListState.firstVisibleItemScrollOffset,
                tolerancePx = edgeFadeTolerancePx,
            )
        }
    }
    val atBottom by remember(activeListState, edgeFadeTolerancePx) {
        derivedStateOf {
            val layoutInfo = activeListState.layoutInfo
            val lastVisibleItem = layoutInfo.visibleItemsInfo.maxByOrNull { it.index }
            isDrawerListAtBottom(
                totalItemsCount = layoutInfo.totalItemsCount,
                lastVisibleItemIndex = lastVisibleItem?.index,
                lastVisibleItemEndOffsetPx = lastVisibleItem?.let { it.offset + it.size },
                viewportEndOffsetPx = layoutInfo.viewportEndOffset,
                tolerancePx = edgeFadeTolerancePx,
            )
        }
    }
    val stw by animateFloatAsState(if (atTop) 0f else 1f, tween(200))
    val sbw by animateFloatAsState(if (atBottom) 0f else 1f, tween(200))
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = DrawerHeaderTopPadding,
                    bottom = 20.dp,
                )
                .clearFocusOnTap()
        ) {
            Crossfade(
                targetState = search.results.takeIf { search.isActive }
                    ?.filter { "conversation:${it.first.conversationId}" in conversationsByKey },
                animationSpec = tween(180),
                label = "DrawerConversationContentTransition",
                modifier = Modifier.weight(1f),
            ) { targetResults ->
                if (targetResults == null) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = !isConversationListLoading,
                                modifier = Modifier.fillMaxSize(),
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(180)),
                            ) {
                                LazyColumn(
                                    state = conversationListState,
                                    contentPadding = PaddingValues(top = DrawerListTopInset),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalEdgeFade(
                                            edgeFadeDp = 40f,
                                            topWeight = stw,
                                            bottomWeight = sbw,
                                        ),
                                    content = rows,
                                )
                            }

                            androidx.compose.animation.AnimatedVisibility(
                                visible = isConversationListLoading,
                                modifier = Modifier.fillMaxSize(),
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(180)),
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(36.dp),
                                        strokeWidth = 4.dp,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    DrawerSearchResults(
                        targetResults, conversationsByKey.values, searchListState, search,
                        customProviders, stw, sbw, openConversation,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            FilledTonalButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .onGloballyPositioned { coords ->
                        // Read both coordinates from this placement, even during a window resize.
                        onSettingsButtonTop(
                            drawerSnackbarAnchor(
                                coords.findRootCoordinates().size.height,
                                coords.positionInRoot().y,
                                density.density,
                            ),
                        )
                    },
                shape = CircleShape
            ) {
                Icon(Icons.Rounded.Settings, null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.settings), style = ChatType.drawerButton)
            }
        }
        DrawerHeader(search, drawerVisible, stw)
    }
}

@Composable
private fun DrawerSearchResults(
    targetResults: List<Pair<MessageEntity, Float>>,
    conversations: Collection<ChatConversation>,
    searchListState: LazyListState,
    search: DrawerSearchState,
    customProviders: List<CustomProviderConfig>,
    stw: Float,
    sbw: Float,
    openConversation: (String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (targetResults.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Text(
                    stringResource(R.string.search_no_results),
                    modifier = Modifier.padding(vertical = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            val grouped = targetResults.groupBy { it.first.conversationId }
            val titleMap = conversations.associate { it.id to it.title }
            LazyColumn(
                state = searchListState,
                contentPadding = PaddingValues(top = DrawerListTopInset),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalEdgeFade(
                        edgeFadeDp = 40f,
                        topWeight = stw,
                        bottomWeight = sbw,
                    ),
            ) {
                items(
                    grouped.entries.toList(),
                    key = { "search:${it.key}" },
                ) { (convId, entries) ->
                    val bestScore = entries.maxOfOrNull { it.second } ?: 0f
                    Box(modifier = Modifier.fillMaxWidth()) {
                        SearchResultItem(
                            title = titleMap[convId]
                                ?: stringResource(R.string.unknown),
                            messages = entries.map { it.first },
                            score = bestScore,
                            query = search.query,
                            customProviders = customProviders,
                            onClick = { openConversation(convId) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrawerHeader(
    search: DrawerSearchState,
    drawerVisible: Boolean,
    stw: Float,
) {
    // What the sheet actually paints: surface raised by its tonal elevation. The header gradient uses
    // the same value, so its solid end matches the list background without changing the drawer tone.
    val drawerSurface = MaterialTheme.colorScheme.surfaceColorAtElevation(DrawerTonalElevation)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(DrawerHeaderScrimHeight)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(DrawerHeaderContentTop)
                .background(drawerSurface)
        ) {
            Spacer(modifier = Modifier.height(DrawerHeaderTopPadding))
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                DrawerSearchBar(
                    query = search.query,
                    onQueryChange = { search.query = it },
                    searching = search.isSearching,
                    drawerVisible = drawerVisible,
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
                        0f to drawerSurface.copy(alpha = stw),
                        1f to drawerSurface.copy(alpha = 0f),
                    )
                )
        )
    }
}
