# Android settings presentation

## Product contract

Changing a settings page must preserve its section order, labels, enabled conditions, defaults, navigation and confirmations unless a reviewed feature explicitly changes them. A screen recreation or a recomposition must not submit a draft, trigger a picker, start a transfer or bypass an authorization check.

## Composition boundaries

- A route owns navigation, lifecycle-bound launchers, subscriptions shared by multiple sections, and state that must outlive a conditional child. Preserve effect keys, coroutine lifetimes, dialog cancellation and draft reset keys when moving code.
- Extract sections by user intent. Give a section its displayed values and relevant actions. Where the existing screen binds a settings domain directly, keep that binding close to its controls. Prefer a domain-specific state or action type over an expanding list of unrelated arguments.
- A form owns validation feedback and transient input. A save or delete callback crosses the existing repository or view-model boundary exactly once. Keep persistence formats, file access, authentication, permission checks, threading and retry behavior in their existing owners.
- Reuse settings groups, rows, editors, typography and spacing. Keep lazy item keys, grouping and footer clearance. A row must keep its original click target, accessible label and disabled state.
- Keep each function within 200 physical lines and each declared parameter list within 12 inputs. Split by independently testable responsibility. Avoid a generic page context or a second mutable copy of persisted values.

## Extension and verification

1. Document the new preference, scope, default, visibility, validation, save/cancel effects and peer-client behavior. Identify whether it participates in backup, restore and synchronization.
2. Specify its read projection, write command, failure handling, concurrency owner and any required permission. Extend the appropriate domain contract and add a focused behavioral test before wiring a row.
3. Update the settings documentation and architecture index for changed boundaries. Check settings UI tests, relevant restore and editor tests, architecture limits and the normal repository-wide regression gate.
4. For asynchronous work, verify cancellation, stale completion and a second action during progress. For destructive actions verify confirmation and cancellation independently. Test narrow layouts and recreation for changes to page state or navigation.

## Current boundaries and regression examples

| Workflow | Owner and contract | Checks |
| --- | --- | --- |
| Theme and typography | The appearance groups subscribe to appearance preferences. The font group owns the picker and reports validation failures through a callback. | AMOLED remains independent of dynamic color availability. |
| Model catalog and subagents | `ModelCatalog` presents enabled models, aliases and providers. `ProviderExpansion` owns transition identities and measured heights. `ManualModelDraft` owns editable labels and preserves raw aliases until explicit save. Subagent limits remain available with delegation disabled. | `SettingsModelsPageTest`, `SettingsSubagentPageTest`, `SettingsSubagentLimitsTest` |
| Data control | Each external provider has a separate `ExternalImportDraft`. Each preview starts in merge mode. A replacement snapshots selected IDs, requires confirmation and routes back to that provider on cancel. Only `ImportExportManager` runs imports. | `ExternalImportDraftTest`, `PortableSettingsArchiveTest` |
| Shell devices | The route owns the opening snapshot, save attempt and active-pane checks. `normalizedShellDraft` produces the same configuration for validation, verification and save. `HostKeyVerification` accepts a response only while the editor owns the matching draft. | `SettingsShellDeviceCreationTest`, `SettingsShellGuideNavigationTest` |
| Sandbox | Permission launchers stay attached to the route through package-list changes. The manager owns installation. Reset remains available during package work. | Verify storage grant on resume, denial and distribution change. |
| Skill and memory files | The route owns the coroutine scope. Capture draft values on submission, guard duplicate operations and update lists on success. Closing a child dialog must not transfer operation ownership. | Verify active-memory editing separately from file rename, import and removal. |
| Speech input and output | `SpeechConnectionGroup` presents provider-specific presets, endpoints, keys and model choices. Each editor owns its engine defaults, key eligibility and save validation. | Check endpoint changes clear incompatible credentials, preset switches update defaults, and local engines bypass cloud controls. |
| Peer management | The route owns share mutations and pairing checks. The chat list receives the management records, pending roots and actions it can render. | `PeerChatContentTest` |
