package com.newoether.agora.util

object EmbeddingTextFormat {

    private fun familyKey(modelPath: String): String = modelPath.lowercase()

    private fun isGemma(key: String): Boolean = key.contains("gemma")

    private fun isE5(key: String): Boolean = key.contains("e5")

    fun documentText(rawText: String, modelPath: String): String {
        val key = familyKey(modelPath)
        return when {
            isGemma(key) -> "title: none | text: $rawText"
            isE5(key) -> "passage: $rawText"
            else -> rawText
        }
    }

    fun queryText(rawQuery: String, modelPath: String): String {
        val key = familyKey(modelPath)
        return when {
            isGemma(key) -> "task: search result | query: $rawQuery"
            isE5(key) -> "query: $rawQuery"
            else -> rawQuery
        }
    }
}
