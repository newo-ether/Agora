# Android settings capabilities

## Product contract

Settings opened from chat, a shortcut or a restored destination must show the same controls, current values, draft state, availability, section order and error feedback in compact and two-pane layouts. A category transition keeps its existing animation, scroll path and back action. Changing layout or recomposing must never start a save, a transfer, an installation, a microphone session or a network request.

## Dependency contract

`SettingsScreen.kt` is the only settings assembly point that knows the chat view model. Its category dispatch binds only the selected branch, including the legacy speech recognition alias and unknown-category fallback. The two-pane layout hosts a category content slot and owns navigation/animation only. Avoid a global page context, a second model interface, service lookup through composition locals or a copy of persisted state.

| Consumer | Inputs and ownership |
| --- | --- |
| Preference pages and their controls | Existing typed preference domains, or a single value/flow when only a read is needed. Collect at the existing UI boundary. Save through the same domain operation. |
| Model, provider and search editors | Model configuration controller, provider lookup, sync status/command or embedding test capability where used. Keep model draft validation, commit outcomes and active-model updates intact. |
| Voice overview, editors and test rows | The existing input, output and call controllers. Share a single microphone and playback lifetime. Resolve optional dependencies when their destination is opened. |
| Device, shell and service editors | Existing settings stores, narrowly scoped refresh/confirmation/verifier operations and optional sandbox capability. Keep permission, host trust and device identity checks in their current owners. |
| Storage, backup and sync | Existing data, transfer and backup owners, conversation projection and deletion callback. Continue to await accepted deletions and handle rejection/cancellation once. Do not change pairing, storage or authorization rules. |
| Alerts and updates | Use the current snackbar host for ordinary messages. Supply action callbacks explicitly when a message carries a restart command. Keep update requests and dialogs under their existing owner. |

## Adding and verifying a page

1. Define product scope, persisted defaults, read/write capabilities, access checks, peer behavior, error handling and rollback before adding the branch. See [settings presentation](settings-presentation.md).
2. Bind dependencies at category dispatch. Give a child editor its own operations or a content slot when the parent only hosts it. Preserve lazy creation of optional controllers, subscription ownership, effect keys, callback ordering and cancellation.
3. Exercise the relevant UI test with real preference domains or targeted fakes, including failure/late completion for asynchronous work. Check narrow/wide layout navigation, editor cancellation, language restart, storage rejection and success where applicable. Verify no settings leaf imports the full model or repository and run the settings and architecture gates.

## Maintenance examples

- `SettingsCapabilitiesTest` opens a deep link to Interaction, changes the available width twice, publishes a new timeout, and checks that the layout changes never write the preference.
- `SettingsModelsPage` supplies the same collected alias and model information to the list and draft dialog. `SettingsSearchPage` gives the list a model-group slot and derived availability flags. The embedding editor receives a suspending connection probe and reports errors through the existing snackbar host. See `SettingsModelsPageTest` and `EmbeddingEditorLifecycleTest`.
- `SettingsShellDeviceCreationTest` exercises category changes and late verification results. Resolve the sandbox only when its management pane is open. Read attachment readiness on the IO dispatcher, as in `SettingsGenerationPage`.
- `StorageDeletionTest` covers rejected requests, synchronous failure, delayed commit, and cancellation. Keep selection bound to the original conversation identity when reports refresh.
- `PeerSyncPage` accepts a conversation flow and a record-sheet slot. The root binds the shared chat sheet to the existing chat owner so confirmation, deletion locks and action lifetime stay shared.

## Application services and privilege boundaries

Only category assembly may resolve application-owned services. Do not look up the app container from a row, editor or list, or pass the container to a callback. WebUI receives the existing controller on entry. Phone permissions become available only after the startup gate completes, and the picker still requires readiness. Peer sync must initialize on IO while the sync page is composed, with cancellation tied to the original context key.

Provider list and picker rows receive a read-only account state lookup. Account sign-in, sign-out and cancellation are bound to the selected built-in provider only. A custom provider or an add draft must never sign in or acquire a built-in credential. Sign-in adds the provider to the list before launching its existing process-owned account action. Model sync uses the existing provider sync adapter, with a conditional fetch on entry and unconditional fetch on manual refresh.

Host verification and embedding connectivity tests are stateless, per-request operations. The two destination branches remember a lazy verifier/tester for the current visit. Opening a category never starts a connection. The owning editor launches and cancels its own operation; no conversation view-model references, credentials or host sessions are retained by those factories. The peer sheet receives only the chat owner's peer commands.
