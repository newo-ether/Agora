package com.newoether.agora.ui.settings

import android.content.ClipData
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R

// The text field gets first use of drags and flings. Never hand remaining vertical
// motion at either end of the document to the settings page.
private object EditorScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(0f, available.y)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PromptDocumentField(
    document: PromptDocument,
    plain: Boolean,
    onPlainChange: (Boolean) -> Unit,
    onInsert: () -> Unit,
    label: @Composable (String) -> String,
) {
    val colors = MaterialTheme.colorScheme
    val names = document.known.associateWith { label(it) }
    val chips = remember(document, colors, names) {
        OutputTransformation {
            val matches = document.displayTokens(asCharSequence().toString()).toList()
            var shift = 0
            for (marker in matches) {
                val key = marker.groupValues[1]
                if (key.isEmpty()) {
                    val escape = marker.range.first + shift
                    replace(escape, escape + 1, "")
                    shift--
                    continue
                }
                val chip = "\u00a0" + names.getValue(key).replace(' ', '\u00a0') + "\u00a0"
                val start = marker.range.first + shift
                replace(start, start + marker.value.length, chip)
                addStyle(
                    SpanStyle(
                        color = colors.onSecondaryContainer,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    start, start + chip.length,
                )
                shift += chip.length - marker.value.length
            }
        }
    }
    val scroll = rememberScrollState()
    val interaction = remember { MutableInteractionSource() }
    val output = if (plain) null else chips
    val error = !document.valid
    val decoration = OutlinedTextFieldDefaults.decorator(
        state = document.state,
        enabled = true,
        lineLimits = TextFieldLineLimits.MultiLine(),
        interactionSource = interaction,
        outputTransformation = output,
        isError = error,
        supportingText = if (!error) null else { { Text(stringResource(R.string.prompt_required)) } },
        container = {
            OutlinedTextFieldDefaults.Container(
                enabled = true,
                isError = error,
                interactionSource = interaction,
                shape = RoundedCornerShape(16.dp),
            )
        },
    )
    var layout by remember(document) { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilledTonalButton(
                onClick = onInsert,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.template_add_variable))
            }
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .toggleable(plain, role = Role.Switch, onValueChange = onPlainChange)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.prompt_plain), style = MaterialTheme.typography.labelLarge)
                Switch(checked = plain, onCheckedChange = null)
            }
        }
        CompositionLocalProvider(LocalClipboard provides promptClipboard(document, plain)) {
            BasicTextField(
                state = document.state,
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp)
                    .nestedScroll(EditorScrollBoundary),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                cursorBrush = SolidColor(if (error) colors.error else colors.primary),
                interactionSource = interaction,
                scrollState = scroll,
                outputTransformation = output,
                onTextLayout = { layout = it },
                decorator = { inner ->
                    decoration.Decoration {
                        // Stay inside Material's content insets. Read actual shaped lines during
                        // draw so wrapping, font scale and scroll never alter editing offsets.
                        Box(Modifier.drawBehind {
                            if (plain) return@drawBehind
                            val result = layout?.invoke() ?: return@drawBehind
                            drawVariables(result, scroll.value.toFloat(), colors.secondaryContainer)
                        }) { inner() }
                    }
                },
            )
        }
    }
}

private fun DrawScope.drawVariables(result: TextLayoutResult, top: Float, color: Color) {
    val radius = CornerRadius(6.dp.toPx())
    val bottom = top + size.height
    clipRect {
        translate(top = -top) {
            for (span in result.layoutInput.text.spanStyles) {
                if (span.item.fontWeight != FontWeight.SemiBold || span.start >= span.end) continue
                val first = result.getLineForOffset(span.start)
                val last = result.getLineForOffset(span.end - 1)
                for (line in first..last) {
                    if (result.getLineBottom(line) <= top || result.getLineTop(line) >= bottom) continue
                    val start = maxOf(span.start, result.getLineStart(line))
                    val end = minOf(span.end, result.getLineEnd(line))
                    if (end <= start) continue
                    val box = result.getPathForRange(start, end).getBounds()
                    drawRoundRect(color, box.topLeft, box.size, radius)
                }
            }
        }
    }
}

/**
 * Foundation copies visual text and collapses the selection (or cuts it) before writing
 * to Clipboard. Keep the last composed source range and slice it only on a clipboard write.
 * Reads still go straight to Android. OutputTransformation renders pasted markers on the next layout.
 */
@Composable
private fun promptClipboard(document: PromptDocument, plain: Boolean): Clipboard {
    val base = LocalClipboard.current
    val source = document.state.text
    val range = document.state.selection
    val selectedSource by rememberUpdatedState {
        if (plain || range.collapsed) null else source.subSequence(range.min, range.max).toString()
    }
    return remember(base, document) {
        object : Clipboard by base {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val data = clipEntry?.clipData
                val selected = if (data?.itemCount == 1 && data.getItemAt(0).text != null) selectedSource() else null
                base.setClipEntry(
                    if (selected != null) ClipEntry(ClipData.newPlainText(data?.description?.label, selected))
                    else clipEntry,
                )
            }
        }
    }
}
