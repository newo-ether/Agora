# Android Compose component guide

Use this index when adding a page, selecting a control or reviewing a custom component.
Paths in the tables start at [ui/](../app/src/main/java/com/newoether/agora/ui/).
The [application UI contract](application-ui.md) owns global behavior and
[Settings](settings-ui-ux.md) owns page structure and editor behavior. Follow the
specific feature contract for availability, copy, persistence and failure cases.
An existing approved screen is the reference for density, placement and transitions.

## Before any UI change

This applies to new screens, small fixes, state changes, popups, and shared WebUI.
Before writing UI code, record these decisions in the owning feature or page contract.
For a small fix, link the existing rule and describe just the intended difference.

1. **Interaction.** Trace the user's route from entry to completion. Specify what each action
   does, which controls are available, what stays visible, and how focus, Back, cancel, retry
   and dismissal work. Include pending, empty, failed and restored states when applicable.
2. **Layout.** Choose an approved screen in the app for comparison. Sketch or describe the
   content hierarchy, grouping, alignment, action placement, spacing and responsive behavior.
   Resolve long translations, larger text, keyboard insets and narrow widths before coding.
3. **Appearance and motion.** Match the reference's typography, visual hierarchy, colors,
   icon sizes, corner shapes, highlights and transition behavior. Define which elements stay
   anchored while state changes. Keep input responsive, avoid jumps, clipping and stale frames,
   and honor reduced motion.
4. **Reuse.** Search this catalog and the existing screens for the same interaction. Use the
   shared component first. When a screen-local control fits another surface, extract the common
   layout, styling, interaction and accessibility behavior into the shared UI layer and migrate
   both callers together. Keep feature decisions and data with each caller. Prefer a small variant
   or content slot over a second implementation. Record the concrete constraint for any exception.

**Unavailable settings switches.** Keep the card surface, leading icon, title and
supporting text at their normal theme colors and opacity. Only the switch track
and thumb use disabled colors. Keep one accessible switch for the row. When
unavailable, block activation from the row, keyboard and assistive actions.
Never dim the card or its content to convey switch availability. Verify both
themes, including the reason for unavailability and recovery.

Before committing, compare the changed view with its reference, including the transition into
and out of each changed state. Exercise the original and new callers of an extracted control.
Check both themes, supported inputs, sizing, localization and accessibility. Record actual
results and any visual checks still pending in [the closeout](operations.md#required-closeout-for-every-task).

## Page index

| Surface | Start here | Reuse and preserve |
| --- | --- | --- |
| First run | `onboarding/WelcomeScreen.kt`, `OnboardingProviderPages.kt` | Use the existing step host, `ProviderPage`, `OnboardingAccountPage`, `ApiKeyPage` and `WelcomeRecommendations`. Keep selection and import progress in the onboarding flow. |
| Conversation drawer | `chat/ChatDrawerHost.kt`, `ChatDrawerContent.kt` | The host owns modal and side-by-side layout, width and gestures. Use the drawer's existing search, status, pinning and loading presentations. |
| Conversation chrome | `chat/ChatApp.kt`, `ChatTopBar.kt`, `ChatBottomScrollButton.kt` | Share the title capsule, overflow menu and bottom-scroll affordance. The scroll coordinator and visibility rules own when a scroll is allowed. |
| Chat and Remote timeline | `chat/MessageList.kt`, `chat/message/MessageItem.kt` | Use `UserMessageBubble`, `AssistantMessageContent` and `ContextCompactPill`. Use the [shared tool title](tool-presentation.md) when a streamed router call resolves its operation. Preserve action targets, hydration and copy through [message presentation](chat-presentation-boundary.md). Use [shared Markdown](streaming-markdown.md) for code, citations, selection and streaming. |
| Composer and attachments | `chat/bottombar/ChatComposerLayout.kt`, `ComposerSendButton.kt`, `AttachmentPreviewRow.kt` | Pass field state, focus, expansion callbacks and content slots to the layout. The existing send button draws Send, Stop and busy states. Keep input admission with the selected owner. |
| Questions, progress and child runs | `chat/interaction/InteractionCapsule.kt`, `QuestionCard.kt`, `ConversationTodoBar.kt`, `ConversationSubagentsBar.kt` | Retain the shared capsule and card presentation. Keep expanded state local and identify actions by the actual request or child. |
| Images, video, files and PDFs | `chat/FullScreenMediaViewer.kt`, `TextFileViewer.kt`, `PdfPageSelectDialog.kt` | Preserve gallery order, selected occurrence, window layering and Back behavior. Keep preview and attachment editing separate. |
| Remote devices, sessions and detail | `remote/RemoteScreen.kt`, `RemoteConversation.kt`, `RemoteActionBar.kt` | Use `RemoteOverlay` and the existing list. Detail reuses ordinary chat. During foreground resubscription, `RemoteInputBar` keeps the same Stop button for the last verified active turn and passes that displayed target on tap. With a draft, preserve Send eligibility while waiting for live confirmation. Pass the pending action's opaque acknowledgement to `ChatSwitchingOverlay` and let `ChatScrollCoordinator` settle its target. The [Remote contract](remote-sessions.md) decides native grants, read-only behavior and delivery. |
| Tasks and history | `tasks/TasksScreen.kt`, `TaskEditorPage.kt`, `TaskEditorSupportingComponents.kt` | Reuse `TaskCard` within the list, `TaskDetailPage`, `TaskLabeledField`, date and time pickers, and `TaskHistorySkeleton`. Keep editor drafts separate from history navigation. |
| Settings home and detail | `settings/SettingsScreen.kt`, `SettingsTwoPane.kt`, `SettingsScaffold.kt` | Route through `SettingsDestination`, `SettingsSecondaryPane` and `GuardedAnimatedContent` in `SettingsAnimations.kt`. Use a collapsing scaffold and retained scroll state keyed to the destination. |
| Appearance, generation, Phone Use, search and subagents | `settings/SettingsChoiceItem.kt`, `SettingsImageQualityGroup.kt`, `SidebarWidthSetting.kt` | Use the choice row below for one selection. Reuse `SettingsIconContent` and `common/PersistedSliderFeedbackGate.kt` for a slider that commits once on release. |
| Providers, embeddings, speech and tools | `settings/ProviderRemoteEditor.kt`, `EmbeddingModelEditor.kt`, `SpeechRecognitionEditor.kt`, `TextToSpeechEditor.kt`, `SettingsWebSearchPage.kt` | Use the shared switch below for a single Boolean, `components/ProviderIcons.kt` for provider identity and the shared secret controls for credentials. Preserve each editor's save mode. |
| Data control, backup and usage | `settings/datacontrol/NativeDataSelectionDialogs.kt`, `SettingsStoragePage.kt`, `settings/SettingsUsagePage.kt`, `SettingsStatsComponents.kt` | Use `CheckRow` for category selection, retain lazy loading for storage and reuse the existing chart and statistic components. Keep missing data distinct from measured zero. |

### Settings destination lookup

The keys below are the routes in `settings/SettingsTwoPane.kt`. Each page entry
is the name of its Kotlin file under `settings/` unless a subfolder is shown.
Private examples illustrate a reference layout and stay in their original page.

| Route | Page | Reference components or pattern |
| --- | --- | --- |
| `provider` | `SettingsProviderPage` | Reorderable groups, provider status, `ProviderAddPage` and `ProviderRemoteEditor` |
| `models` | `SettingsModelsPage` | Lazy scaffold, section headers, refresh progress and add rows |
| `prompts` | `SettingsPromptsPage` | Selection list and `SystemPromptEditorPage` |
| `generation` | `SettingsGenerationPage` | `ThinkingControlPanel`, `OpenAiServiceTierControlPanel`, retry, attachment defaults and quality groups |
| `context` | `SettingsContextPage` | `ContextSliderItem`, `PromptSettingItem`, Compact model picker |
| `titlegen` | `SettingsTitleGenPage` | `PromptSettingItem`, `PromptEditDialog`, single model picker |
| `notifications` | `SettingsNotificationsPage` | Permission and background-execution rows in `SettingsNotificationsContent` |
| `transcription` | `SettingsTranscriptionPage` | Model list with add and remove actions, prompt item and slider |
| `imagegen` | `SettingsImageGenPage` | Labeled fields and model selection dialogs |
| `voice`, `speechrecognition` | `SettingsVoicePage` | One overview leading to recognition, text-to-speech and call pages |
| `websearch` | `SettingsWebSearchPage` | Provider selection, secret visibility and `DeepSeekSearchKeyRow` |
| `search` | `SettingsSearchPage` | Method choice, embedding status and `EmbeddingModelEditor` |
| `shell` | `SettingsShellPage` | `SettingsSandboxPage` and `SettingsShellDeviceEditor` |
| `mcp` | `SettingsMcpPage` | `McpStatusDot`, server menu and `McpServerEditor` |
| `phoneuse` | `SettingsPhoneUsePage` | Permission rows, `PhoneBackgroundSizeItem` and orientation choices |
| `automation` | `SettingsAutomationPage` | Grouped switches and system permission actions |
| `todo` | `SettingsTodoPage` | Independent plan switches |
| `subagents` | `SettingsSubagentPage` | Model list, capsule display choice and `SubagentLimitSlider` |
| `interaction` | `SettingsInteractionPage` | Ask User switch and independent `InteractionTimeoutSlider` |
| `proxy` | `SettingsProxyPage` | `PillTabSwitcher`, `ProxyLabeledField`, masked credentials |
| `webui` | `SettingsWebUiPage` | Native server settings, port field, HTTPS group and password dialog |
| `remote` | `SettingsRemotePage` | [Remote tools](remote-tools.md) use a master switch, the Subagents-style device list with multi-select Add and per-row Remove, then action permissions with a chat bubble for reading. Use bold dialog titles and the main Settings group gap. Omit detached footers and refresh controls. |
| `sync` | `PeerSyncPage` | `PairedDesktopRow`, pairing scanner and `LibrarySettings` |
| `memory` | `SettingsMemoryPage` | Collection rows with add, overflow and progress states |
| `skills` | `SettingsSkillsPage` | Document picker, add sheet and item menus |
| `datacontrol` | `datacontrol/SettingsDataControlPage` | `AutoBackupSection`, import and export dialogs, storage detail |
| `usage` | `SettingsUsagePage` | `StatsCardGrid`, `UsageHeatmap` and `UsageBarChart` |
| `appearance` | `SettingsAppearancePage` | `SidebarWidthSettingsGroup`, `MessageNavigationSetting` and font controls |
| `language` | `SettingsLanguagePage` | Language options with one radio selection |
| `developer` | `SettingsDeveloperPage` | Gated group and `SettingsDeveloperCapturePage` |
| `about` | `SettingsAboutPage` | External links, `LicenseDialog` and `RatingForm` |

## Visual and interaction foundations

* `theme/Theme.kt` supplies `AgoraTheme` and its light, dark, dynamic and AMOLED
  treatments. Resolve colors from `MaterialTheme.colorScheme` and styles from
  `MaterialTheme.typography`. Use `WithChatFontSize` for message prose,
  `WithCodeBlockFontSize` for code and `WithUiFontSize` for UI inside chat. A
  change to chat scale must leave menu labels and branch counts at UI scale.
* Use the existing rounded icons. Primary identifies selections and creation.
  Destructive actions use error. Use onSurfaceVariant for secondary actions and
  descriptions. A destination row opens as a whole and has no passive chevron.
  Standalone actionable icons need a localized content description. A decorative
  icon next to an equivalent label has a null description.
* `motion/AgoraMotionPolicy.kt` owns continuous motion, spatial transitions and
  programmatic scroll. Respect each capability through `LocalAgoraMotionPolicy`.
  Use `MotionAwareCircularProgressIndicator` or `MotionAwareLinearProgressIndicator`
  from `motion/MotionAwareProgressIndicators.kt`. Keep the action slot stable
  when replacing a label with progress. Use the Settings 250 ms crossfade for
  fixed slots and the feature's existing timing for other transitions.
* Use `common/AgoraHaptics.kt` for feedback on an accepted gesture. Keep feedback
  scoped to the visible surface. Use `common/AgoraSnackbar.kt` and
  `DialogSnackbarHost` for transient notices, `common/InlineLoadingRow.kt` for
  inline work and `components/SubmissionMessageDialog.kt` for submission replies.
  Retain the user's draft when the owning operation reports failure.

## Settings building blocks

Use `CollapsingSettingsScaffold` with `rememberSettingsScrollState` for a fixed
page or `CollapsingSettingsLazyScaffold` with `rememberSettingsLazyListState`
for long lists. The scroll functions live in `settings/SettingsScrollRetention.kt`.
Keep the scaffold's title, safe insets, refresh layer and navigation actions.
Place `DocumentationFab` on the documented configuration surface only, with the
same visibility condition as its 80 dp bottom clearance.

| Intent | Component in `settings/` | Contract |
| --- | --- | --- |
| Category | `SettingsGroupColumn` and `SettingsGroup` in `SettingsScreen.kt` | Let the column provide 24 dp between groups. Group rows use 24 dp outer corners, 5 dp inner corners and 2 dp gaps. For lazy content reuse `SettingsGroupLabel` and `SettingsGroupRow` with visible index and count. |
| Destination or status | `SettingsItem` in `SettingsScreen.kt` | Supply icon, headline, supporting line and optional meaningful trailing slot. Use the built-in 16 dp side padding, medium bodyLarge title and bodyMedium supporting text. Put counts below the title. |
| Add or nested editor | `SettingsAddItem` or `SettingsIconContent` in `SettingsScreen.kt` | Add owns the centered icon, label, minimum height and ripple. Align the icon with the first measured heading via `Modifier.settingsHeading()` on the title. Its measured top counts toward the 16 dp inset even beside a taller action. Multi-field cards keep the first heading as their anchor. |
| Pick one | `SettingsChoiceItem.kt` | Use string keys and resource IDs for a static menu. Use the typed overload for formatted values such as sidebar widths. Supply stable unique keys, localized labels and the selected key. A shorter selected label can differ from the menu label. |
| Enable one option | `SettingsSwitchItem.kt` | Supply title, description, icon, checked state, availability and one callback. The entire row owns the switch semantics and toggles once. The trailing switch reflects the supplied value. A disabled row cannot submit a change. |
| Visible alternatives | `PillTabSwitcher.kt` and `SettingsSelectionPill.kt` | Use tabs for mutually exclusive sections as in Usage, SSH authentication and MCP. Supply an index and localized labels. Use individual pills for the selectable options in recommended models, prompt documents and peer sync. |
| Reorder | `ReorderableSettingsGroup.kt` | Follow the provider list. Supply stable keys, put the provided modifier on the drag handle, keep fixed actions in the footer and handle the final order in `onMove`. |
| Import or replace | `ModelImportItem.kt` | Use the existing row for local models, projectors, embeddings and SSH keys. Pass importing state and a picker callback. Supply a path for file-backed models or safe name and size metadata for a key. Only removable items receive `onRemove`. |
| Statistics | `SettingsStatsComponents.kt` | Follow Usage and Storage. Use `StatsLoadingValue` and `StatsPlaceholder` during initial loading, `StatsRefreshStatus` for refresh and `StatsCardGrid` for summary cards. |

### Choice and switch examples

These snippets belong inside a composable item. The caller supplies the current
value and decides whether selecting the same key reopens an editor or does nothing.

```kotlin
SettingsChoiceItem(
    titleRes = R.string.subagents_capsule_display_title,
    descRes = R.string.subagents_capsule_display_desc,
    icon = Icons.Rounded.AccountTree,
    selected = displayMode,
    choices = displayOptions,
) { mode ->
    if (mode != displayMode) onCapsuleDisplayModeChange(mode)
}

SettingsSwitchItem(
    title = stringResource(R.string.embedding_use_saved_key, savedKey.name),
    description = stringResource(R.string.embedding_use_saved_key_desc),
    icon = Icons.Rounded.VpnKey,
    checked = draft.useSavedKey,
) { checked ->
    draft = draft.copy(useSavedKey = checked)
}
```

The choice row anchors its popup to the trailing value. Its 96 dp slot includes
4 dp of end padding. Keep primary labelLarge text on one line with ellipsis and
logical end alignment in both directions. Expose the selected option and its
checkmark. Disabled choices stay visible and cannot dispatch. Dismissal leaves
the selected value untouched. A control owns only transient presentation such as
popup expansion. An explicit Save editor changes its draft, while an immediate
setting emits the gesture to its existing write owner. Never write on composition.

For instance, Sidebar Width supplies integer keys and a formatted `selectedLabel`
without the default marker used in its menu. Re-selecting that width performs no
write. Phone Use can reopen the Custom size editor by selecting Custom again.
Web Search keeps its saved-key switch interactive when a previously selected key
disappears so the user can turn reuse off. These decisions belong at the call site.

## Custom surfaces and controls

| Need | Owner | How to integrate |
| --- | --- | --- |
| Popup or exposed field menu | `components/AgoraDropdownMenu.kt` | Call `AgoraDropdownMenu` or `AgoraExposedDropdownMenu` with `expanded` and `onDismissRequest`, then `AgoraDropdownMenuItem` per action. Let these own 24 dp corners, the 8 dp ripple inset, item padding and UI font scale. |
| Dialog or sheet option | `components/AgoraOptionHighlight.kt` | Use `Modifier.optionClickable` in a dialog. Use `sheetOptionClickable` on full-width sheet rows and `SETTINGS_ITEM_SHEET_PADDING` on the enclosed Settings item. Avoid stacking a second click handler. |
| Modal or draggable sheet | `motion/MotionAwareModalBottomSheet.kt`, `components/SmoothBottomSheet.kt` | Use the existing sheet type of the reference flow. Both own the common 28 dp top corners. Keep dismissal in flight until hide finishes and reject stale completion after replacement. |
| Secret entry | `components/SecretFieldVisibility.kt` | Bind `rememberSecretVisible`, `secretVisualTransformation` and `SecretVisibilityToggle` to the same field. Scope visibility to the edited identity. Leaving the form or changing provider restores masking. |
| Confirmation and exit | `components/UnsavedChangesDialog.kt`, `chat/message/MessageDialogs.kt` | Use `rememberUnsavedChangesBack` for the established guarded editor flow. Reuse the specific message or Compact confirmation for its exact target. Disable conflicting actions during submission. |

### When to extract

1. First find a matching intent and interaction above. Customize its data, label,
   icon or existing slot at the call site. Preserve approved exceptions such as
   a dedicated editor with a separate action.
2. Extract repeated behavior into its closest common owner. A Settings-only row
   stays under `settings/`. Cross-page menu geometry belongs in `components/`.
   Keep domain validation, permissions, async jobs, persistence and navigation
   with their current owners. Accept values and typed callbacks. Avoid importing
   a page ViewModel or introducing a configuration object to shorten a signature.
3. For a new custom control, document its intended consumers, inputs, emitted
   gestures, state owner, enabled and disabled behavior, dismissal, focus, theme,
   motion and reference page here. Add a working usage example and a behavior
   test. Reuse the same implementation in the identified consumers.

## Review and verification

* Check initial state, one gesture and one callback, re-selection, dismissal,
  disabled input, external value updates and owner replacement. Inspect semantic
  role, selected or checked state and the count of independently actionable nodes.
* Exercise narrow width, long translations, RTL, font enlargement, light and dark
  mode, reduced motion, keyboard navigation and screen-reader labels. Inspect
  clipping, popup placement, loading transitions and touch targets on the
  reference device during authorized visual acceptance.
* Start with `SettingsControlsTest`, `SettingsPhoneUsePresentationTest`,
  `SettingsImageQualityTest`, `SettingsSubagentPageTest` and `WebSearchPageTest`
  under `app/src/test/java/com/newoether/agora/ui/settings/`. Also run the
  applicable `DropdownOwnershipTest`, `SettingsHeadingTest`, `AgoraDropdownMenuFontSizeTest`, `SecretFieldVisibilityTest`,
  `AgoraMotionPolicyTest` and feature suites. Keep visual acceptance separate
  from automated test results.

## Localization acceptance

Follow [localization before commit](operations.md#localization-before-commit)
for every new or revised component, its consumers and shared WebUI.
