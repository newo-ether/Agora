package com.newoether.agora.ui.chat.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.settledSearchMethod
import com.newoether.agora.util.Constants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay

/**
 * State holder for the conversation-drawer search subsystem: owns the query text, the
 * debounced result set, and whether search mode is active. The debounce + actual search
 * (semantic vs. literal) run in [rememberDrawerSearchState]; the holder exposes read-only
 * results/isActive so the drawer UI only reads them.
 */
internal class DrawerSearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Pair<MessageEntity, Float>>>(emptyList())
        private set
    var isActive by mutableStateOf(false)
        private set
    var isSearching by mutableStateOf(false)
        private set
    // Each query change cancels the previous run. Only the newest run may clear [isSearching];
    // a cancelled run finishing late must not hide the indicator of the run that replaced it.
    private var searchGeneration = 0

    suspend fun runSearch(search: suspend (String) -> List<Pair<MessageEntity, Float>>) {
        val requested = query
        val generation = ++searchGeneration
        if (query.isBlank()) {
            results = emptyList()
            isActive = false
            isSearching = false
            return
        }

        isSearching = true
        try {
            delay(200)
            if (query != requested || generation != searchGeneration) return
            val matches = search(requested)
            currentCoroutineContext().ensureActive()
            if (query == requested && generation == searchGeneration) {
                results = matches
                isActive = true
            }
        } finally {
            if (generation == searchGeneration) isSearching = false
        }
    }
}

@Composable
internal fun rememberDrawerSearchState(
    configuredMethod: String, semanticAvailable: Boolean,
    semantic: suspend (String) -> List<Pair<MessageEntity, Float>>,
    literal: suspend (String) -> List<MessageEntity>,
): DrawerSearchState {
    val state = remember { DrawerSearchState() }
    val method = settledSearchMethod(configuredMethod, semanticAvailable)
    LaunchedEffect(state, state.query, method) {
        state.runSearch { query ->
            if (method == Constants.SEARCH_METHOD_RAG) semantic(query)
            else literal(query).map { it to 0f }
        }
    }
    return state
}
