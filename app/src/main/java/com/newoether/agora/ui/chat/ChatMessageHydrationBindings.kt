package com.newoether.agora.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.forDisplay
import com.newoether.agora.model.ChatMessage
import kotlinx.coroutines.flow.Flow

internal data class ChatMessageHydrationBindings(
    val observeMessage: (String) -> Flow<ChatMessage?>,
    val searchMessages: suspend (String, List<String>) -> List<ChatMessage>,
)

@Composable
internal fun rememberChatMessageHydrationBindings(
    hydration: com.newoether.agora.viewmodel.ConversationMessagePayloadHydration,
    customProviders: List<CustomProviderConfig>,
): ChatMessageHydrationBindings = remember(hydration, customProviders) {
    ChatMessageHydrationBindings(
        observeMessage = { messageId ->
            hydration.observeMessage(messageId) { message ->
                message.forDisplay(customProviders)
            }
        },
        searchMessages = { conversationId, messageIds ->
            hydration.loadMessages(conversationId, messageIds) { message ->
                message.forDisplay(customProviders)
            }
        },
    )
}
