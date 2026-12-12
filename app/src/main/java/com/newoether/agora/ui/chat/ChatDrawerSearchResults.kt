package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.ui.chat.search.SearchResultItem
import com.newoether.agora.util.verticalEdgeFade

/**
 * The drawer's search results. Search is independent of the chats / tasks filter: it searches
 * every indexed conversation and keeps showing matches from both lists.
 */
@Composable
internal fun DrawerSearchResults(
    results: List<Pair<MessageEntity, Float>>,
    titleById: Map<String, String>,
    query: String,
    customProviders: List<CustomProviderConfig>,
    drawerConversationId: String?,
    listState: LazyListState,
    topFadeWeight: Float,
    bottomFadeWeight: Float,
    onSelect: (String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (results.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(
                    stringResource(R.string.search_no_results),
                    modifier = Modifier.padding(vertical = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@Box
        }
        val grouped = results.groupBy { it.first.conversationId }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = DrawerListTopInset),
            modifier = Modifier
                .fillMaxSize()
                .verticalEdgeFade(
                    edgeFadeDp = 40f,
                    topWeight = topFadeWeight,
                    bottomWeight = bottomFadeWeight,
                ),
        ) {
            items(
                grouped.entries.toList(),
                key = { "search:${it.key}" },
            ) { (convId, entries) ->
                val bestScore = entries.maxOfOrNull { it.second } ?: 0f
                Box(modifier = Modifier.fillMaxWidth()) {
                    SearchResultItem(
                        title = titleById[convId] ?: stringResource(R.string.unknown),
                        messages = entries.map { it.first },
                        score = bestScore,
                        query = query,
                        customProviders = customProviders,
                        onClick = { onSelect(convId) },
                    )
                }
            }
        }
    }
}
