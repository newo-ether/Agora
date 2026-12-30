package com.newoether.agora.ui.settings

import android.annotation.SuppressLint
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import com.newoether.agora.ui.components.rememberUnsavedChangesBack
import com.newoether.agora.ui.components.sheetOptionClickable

@Composable
private fun variableDisplayName(key: String, tab: Int): String = when (key) {
    PredefinedVariables.TIME -> "Current Time"
    PredefinedVariables.DATE -> "Current Date"
    PredefinedVariables.SENT_TIME -> "Send Time"
    PredefinedVariables.SENT_DATE -> "Send Date"
    PredefinedVariables.ACTIVE_MEMORY -> "Active Memory"
    PredefinedVariables.MEMORY_CATALOG -> "Memory Catalog"
    PredefinedVariables.SKILL_CATALOG -> "Skill Catalog"
    PredefinedVariables.CURRENT_MODEL_ID -> "Current Model ID"
    PredefinedVariables.MESSAGE_MODEL_ID -> "Message Model ID"
    PredefinedVariables.MODEL_ID -> "Current Model ID (Legacy)"
    PredefinedVariables.PROMPT -> when (tab) {
        1 -> stringResource(R.string.template_user_message)
        2 -> stringResource(R.string.template_assistant_reply)
        else -> "Prompt"
    }
    else -> stringResource(R.string.unknown)
}

private fun variableIcon(key: String): ImageVector = when (key) {
    PredefinedVariables.TIME -> Icons.Rounded.Schedule
    PredefinedVariables.DATE -> Icons.Rounded.CalendarMonth
    PredefinedVariables.SENT_TIME -> Icons.Rounded.History
    PredefinedVariables.SENT_DATE -> Icons.Rounded.CalendarMonth
    PredefinedVariables.ACTIVE_MEMORY -> Icons.Rounded.Memory
    PredefinedVariables.MEMORY_CATALOG -> Icons.Rounded.Description
    PredefinedVariables.SKILL_CATALOG -> Icons.Rounded.Extension
    PredefinedVariables.CURRENT_MODEL_ID,
    PredefinedVariables.MESSAGE_MODEL_ID,
    PredefinedVariables.MODEL_ID -> Icons.Rounded.Info
    PredefinedVariables.PROMPT -> Icons.Rounded.TextFields
    else -> Icons.Rounded.Info
}


@SuppressLint("UnusedContentLambdaTargetStateParameter")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemPromptEditorPage(
    entry: SystemPromptEntry?,
    isNew: Boolean = false,
    saveEnabled: Boolean = true,
    onSave: (
        title: String,
        systemItems: List<PromptTemplateItem>,
        userItems: List<PromptTemplateItem>,
        assistantItems: List<PromptTemplateItem>,
    ) -> Unit,
    onBack: () -> Unit,
    showDocFab: Boolean = true
) {
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val isEdit = entry != null && !isNew
    var title by remember { mutableStateOf(entry?.title ?: "") }
    var selectedTab by remember { mutableIntStateOf(0) }

    val editors = remember(entry?.id) {
        listOf(
            PromptDocument(entry?.resolvedSystemItems.orEmpty(), message = false),
            PromptDocument(entry?.resolvedUserItems ?: listOf(PredefinedVariables.promptItem()), message = true),
            PromptDocument(entry?.resolvedAssistantItems ?: listOf(PredefinedVariables.promptItem()), message = true),
        )
    }
    val document = editors[selectedTab]
    var plain by rememberSaveable { mutableStateOf(false) }
    var showVariablePicker by remember { mutableStateOf(false) }
    var titleError by remember { mutableStateOf(false) }
    val initialTitle = remember { title }
    val hasUnsavedChanges = title != initialTitle || editors.any { it.changed }
    val guardedBack = rememberUnsavedChangesBack(
        hasUnsavedChanges = hasUnsavedChanges,
        onBack = onBack,
        enabled = !showVariablePicker,
    )

    BackHandler(enabled = showVariablePicker) {
        showVariablePicker = false
    }

    CollapsingSettingsScaffold(
        title = if (isEdit) stringResource(R.string.prompts_edit_title) else stringResource(R.string.prompts_add_title),
        onBack = guardedBack,
        actions = {
            IconButton(
                enabled = saveEnabled && editors.all { it.valid },
                onClick = {
                    if (title.isBlank()) {
                        titleError = true
                        return@IconButton
                    }
                    onSave(
                        title,
                        editors[0].items(),
                        editors[1].items(),
                        editors[2].items(),
                    )
                },
            ) {
                Icon(Icons.Rounded.Save, contentDescription = stringResource(R.string.provider_save))
            }
        },
        floatingActionButton = { if (showDocFab) DocumentationFab("system-prompts.md") }
    ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it; titleError = false },
                label = { Text(stringResource(R.string.prompts_title_hint)) },
                isError = titleError,
                supportingText = if (titleError) {
                    { Text(stringResource(R.string.template_title_required)) }
                } else null,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            val tabLabels = listOf(
                stringResource(R.string.template_tab_system),
                stringResource(R.string.template_tab_user),
                stringResource(R.string.template_tab_assistant),
            )
            val tabDescriptions = listOf(
                stringResource(R.string.template_tab_system_desc),
                stringResource(R.string.template_tab_user_desc),
                stringResource(R.string.template_tab_assistant_desc),
            )
            PillTabSwitcher(
                tabs = tabLabels,
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = tabDescriptions[selectedTab],
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Tab content
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    if (allowSpatialTransitions) {
                        (
                            fadeIn(
                                animationSpec = tween(
                                    durationMillis = 220,
                                    delayMillis = 90,
                                ),
                            ) +
                                scaleIn(
                                    initialScale = 0.92f,
                                    animationSpec = tween(
                                        durationMillis = 220,
                                        delayMillis = 90,
                                    ),
                                )
                            ).togetherWith(
                            fadeOut(animationSpec = tween(durationMillis = 90)),
                        )
                    } else {
                        fadeIn(animationSpec = tween(durationMillis = 220))
                            .togetherWith(
                                fadeOut(animationSpec = tween(durationMillis = 90)),
                            )
                            .using(
                                SizeTransform(
                                    clip = false,
                                    sizeAnimationSpec = { _, _ -> snap() },
                                ),
                            )
                    }
                },
            ) { tab ->
                PromptDocumentField(
                    document = editors[tab],
                    plain = plain,
                    onPlainChange = { plain = it },
                    onInsert = { showVariablePicker = true },
                    label = { variableDisplayName(it, tab) },
                )
            }

            // Preview
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.template_preview),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (allowSpatialTransitions) {
                            Modifier.animateContentSize(tween(200))
                        } else {
                            Modifier
                        },
                    )
            ) {
                val previewText = PredefinedVariables.compile(
                    items = remember(document, document.state.text) { document.items() },
                    runtimeValues = mapOf(
                        PredefinedVariables.PROMPT to "[${variableDisplayName(PredefinedVariables.PROMPT, selectedTab)}]",
                    ),
                )
                Text(
                    text = previewText.ifEmpty { stringResource(R.string.template_preview_empty) },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            }

            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }

    // Variable picker bottom sheet
    if (showVariablePicker) {
        PromptVariableSheet(document, selectedTab) { showVariablePicker = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptVariableSheet(
    document: PromptDocument,
    selectedTab: Int,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onDismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        DialogWindowEdgeToEdge()
        Text(
            text = stringResource(R.string.template_variable_picker_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        val availableVars = document.availableVariables()
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            for (key in availableVars) {
                SettingsItem(
                    headlineContent = { Text(variableDisplayName(key, selectedTab)) },
                    supportingContent = { Text("{{$key}}") },
                    leadingContent = {
                        Icon(variableIcon(key), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    startPadding = SETTINGS_ITEM_SHEET_PADDING,
                    endPadding = SETTINGS_ITEM_SHEET_PADDING,
                    modifier = Modifier.fillMaxWidth().sheetOptionClickable {
                        document.insert(key)
                        onDismiss()
                    }
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
