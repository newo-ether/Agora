package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import com.newoether.agora.remote.RemoteGoal
import com.newoether.agora.ui.chat.interaction.ConversationGoal

@Composable
internal fun RemoteGoal.asConversationGoal(): ConversationGoal =
    com.newoether.agora.ui.chat.interaction.conversationGoal(objective, status)
