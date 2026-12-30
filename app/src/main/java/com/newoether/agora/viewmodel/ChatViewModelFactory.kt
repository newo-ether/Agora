package com.newoether.agora.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/** The application binds the constructor. The lifecycle owner controls when to invoke it. */
class ChatViewModelFactory internal constructor(
    private val createChat: () -> ChatViewModel,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(ChatViewModel::class.java)) { "Unknown ViewModel class" }
        return checkNotNull(modelClass.cast(createChat()))
    }
}
