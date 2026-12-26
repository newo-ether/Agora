package com.newoether.agora.remote

import kotlinx.serialization.Serializable

@Serializable
internal data class RemoteQuestion(
    val id: String,
    val turnId: String,
    val questions: List<Item>,
    val approval: String? = null,
    val cancelTurn: Boolean = false,
    val async: Boolean = false,
) {
    fun decision(allow: Boolean) = when {
        allow -> "allow-once"
        cancelTurn -> "cancel-turn"
        else -> "deny"
    }

    @Serializable
    data class Item(
        val id: String,
        val header: String = "",
        val question: String,
        val options: List<Option>? = null,
        val allowMultiple: Boolean = false,
    )

    @Serializable
    data class Option(val label: String, val description: String = "")

    fun reply(values: Map<Long, List<String>>) = RemoteQuestionReply(
        id, turnId, questions.mapIndexed { index, item ->
            item.id to values[index + 1L].orEmpty()
        }.toMap(),
    )
}

@Serializable
internal data class RemoteQuestionReply(
    val requestId: String,
    val turnId: String,
    val answers: Map<String, List<String>>,
)

internal fun RemoteRuntime.hasAnswerTarget(): Boolean {
    val prompt = question ?: return isRunning
    if (prompt.id.isBlank() || prompt.turnId.isBlank()) return false
    if (prompt.async) return prompt.approval == null
    return isRunning && prompt.turnId == activeTurnId
}
