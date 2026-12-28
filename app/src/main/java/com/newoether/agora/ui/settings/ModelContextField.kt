package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.ModelContextDefaults
import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.model.ModelId

/** Keep an untouched field separate from an explicit request to clear it. */
internal class ModelContextDraft(
    val text: String,
    private val changed: Boolean,
    val update: (String) -> Unit,
) {
    val tokens = parseModelContext(text)
    val valid = text.isBlank() || tokens != null
    val edit: ModelContextEdit? get() = if (changed && valid) ModelContextEdit(tokens) else null
}

@Composable
internal fun rememberModelContextDraft(original: String?, saved: Int?): ModelContextDraft {
    var edited by rememberSaveable(original) { mutableStateOf<String?>(null) }
    return ModelContextDraft(edited ?: saved?.toString().orEmpty(), edited != null) { edited = it }
}

private val tokenCount = Regex("""([0-9]+)([kKmM]?)""")

internal fun parseModelContext(input: String): Int? {
    // Integer K/M shortcuts use the same units as the existing context slider.
    val raw = input.trim()
    if (raw.length !in 1..15) return null
    val normalized = raw.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
    val match = tokenCount.matchEntire(normalized) ?: return null
    val value = match.groupValues[1].toIntOrNull() ?: return null
    val unit = when (match.groupValues[2].lowercase()) {
        "k" -> 1_024L
        "m" -> 1_048_576L
        else -> 1L
    }
    return (value * unit).takeIf { it in ModelContextDefaults.validTokens }?.toInt()
}

@Composable
internal fun ModelContextField(
    draft: ModelContextDraft,
    modelId: String,
    globalContext: Int,
) {
    val detected = ModelContextDefaults.automatic(ModelId.parse(modelId))
    val automatic = detected ?: globalContext
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = draft.text,
        onValueChange = draft.update,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.context_window_default)) },
        placeholder = { Text(automatic.toString()) },
        singleLine = true,
        isError = !draft.valid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(16.dp),
        trailingIcon = if (draft.text.isNotEmpty()) {
            {
                IconButton(onClick = { draft.update("") }) {
                    Icon(Icons.Rounded.Clear, contentDescription = stringResource(R.string.gen_reset))
                }
            }
        } else null,
        supportingText = {
            val source = when {
                !draft.valid -> R.string.model_context_invalid
                draft.text.isNotBlank() -> R.string.model_context_reset
                detected != null -> R.string.model_context_auto
                else -> R.string.model_context_global
            }
            Text(if (draft.valid) stringResource(source, automatic) else stringResource(source))
        },
    )
}
