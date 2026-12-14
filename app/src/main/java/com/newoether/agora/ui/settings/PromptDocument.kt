package com.newoether.agora.ui.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptItemType
import com.newoether.agora.data.PromptTemplateItem

/** Both views edit one source. Escape literal openers without changing unrelated backslashes. */
internal class PromptDocument(private val original: List<PromptTemplateItem>, val message: Boolean) {
    private val available = PredefinedVariables.ALL.filter { message || it !in PredefinedVariables.PER_MESSAGE_VARS }
    val known = (available + original.filter { it.type == PromptItemType.PREDEFINED }.map { it.value } +
        (if (message) listOf(PredefinedVariables.PROMPT) else emptyList())).toSet()
    private val initial = original.joinToString("") {
        if (it.type == PromptItemType.PREDEFINED) "{{"+it.value+"}}"
        else it.value.replace("\\", "\\\\").replace("{{", "\\{{")
    }
    val state = TextFieldState(initial)
    val changed: Boolean get() = state.text.toString() != initial
    val valid: Boolean get() = !message || markers(state.text).count { it.groupValues[1] == PredefinedVariables.PROMPT } == 1

    fun availableVariables() = if (message && markers(state.text).none {
        it.groupValues[1] == PredefinedVariables.PROMPT
    }) available + PredefinedVariables.PROMPT else available

    fun displayTokens(text: CharSequence) = tokens.findAll(text).filter {
        it.value.startsWith("\\") || it.groupValues[1] in known
    }

    fun markers(text: CharSequence) = displayTokens(text).filter { it.groupValues[1].isNotEmpty() }

    fun insert(name: String) {
        require(name in availableVariables())
        state.edit {
            val start = selection.min
            val token = "{{$name}}"
            replace(start, selection.max, token)
            selection = TextRange(start + token.length)
        }
    }

    fun items(): List<PromptTemplateItem> {
        if (!changed) return original
        val text = state.text.toString()
        return buildList {
            val literal = StringBuilder()
            fun flush() {
                if (literal.isEmpty()) return
                add(PromptTemplateItem(type = PromptItemType.CUSTOM, value = literal.toString()))
                literal.clear()
            }
            var at = 0
            for (match in tokens.findAll(text)) {
                literal.append(text, at, match.range.first)
                val key = match.groupValues[1]
                if (key in known) {
                    flush()
                    add(PromptTemplateItem(type = PromptItemType.PREDEFINED, value = key))
                } else {
                    literal.append(match.value.removePrefix("\\"))
                }
                at = match.range.last + 1
            }
            literal.append(text, at, text.length)
            flush()
        }
    }

    companion object {
        // Android ICU rejects unescaped closing braces even when the host JDK accepts them.
        private val tokens = Regex("""\\(?:\\|\{\{)|\{\{([a-zA-Z0-9_]+)\}\}""")
    }
}
