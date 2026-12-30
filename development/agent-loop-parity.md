# Agent loop parity

Apply these requirements to Agora-owned conversations in Android and Desktop.
Native chat, WebUI, automation, subagents and Remote commands targeting these
conversations must use the same lifecycle on each client. An external harness
keeps authority over its own sessions.

## Observable contract

Given the same branch, capabilities, settings, inputs and ordered events, both
clients must agree on admission, visible rows, provider requests, authorized
tool calls, queue order, terminal outcome and the graph after reopen. Compare
identities by their relationships. Generated IDs, timestamps, thread schedules
and storage schemas can differ. Keep distinct occurrences of identical input.

One conversation has one process owner and at most one durable live Run.
Each new generation takes a fresh Run. A provider retry stays in its pass.
A committed tool round may advance that Run by one pass. No callback may
reopen a terminal Run. Match conversation, owner token, Run, pass and effect
before accepting a result. Recheck selections, permissions and exact targets
at their write boundary. Navigation cannot transfer execution ownership.

## Interfaces and integration

Both clients use `ConversationRuntimeReducer`, `ConversationCommand`,
`RunEffectIdentity` and `RunEffect`. Compare the accepted transition and
ordered effects, including rejection with no side effects. Keep storage,
provider calls and cancellation in the effect owners. Do not add an alternate
loop in a screen, view model, worker or transport. Keep network calls and
tool waits outside transaction and process locks.

| Responsibility | Android | Desktop |
| --- | --- | --- |
| Serialize and decide | `core/model` reducer, `ConversationCommandMailbox`, `ConversationGenerationState` | `Agora.Runtime` reducer, `RuntimeHost`, `ConversationRuntime` |
| Admit and persist | `DirectAcceptedInputEffectExecutor`, `QueuedGuidanceDrainExecutor`, Room `ChatDao` | `ConversationRuntime.SendOrQueueBatchAsync`, `Guidance.PrepareBatch`, `Guidance.AdmissionRows`, `SqliteConversationStore.AdmitGraph` |
| Execute and continue | `GenerationManager`, `ProviderPassRunner`, `ToolRoundEffectCoordinator`, `ConversationCompactController` | `OpenAiChatGeneration`, `OpenAiChatWorker`, `ConversationRuntime.ContinueToolsAsync`, `CompactCommands` |
| Settle and recover | `StreamingCheckpointWriter`, `GenerationTerminalSettlementController`, `ConversationRepository.recoverOpenedConversationFamily` | `ConversationRuntime` checkpoint and release logic, `SqliteConversationStore.FinishRun`, `RuntimeHost.RecoverOpenedFamilyAsync`, `ConversationRecovery.Validate` |

## Transition and acceptance matrix

For each changed row, run equivalent scenarios against production owners on
both clients. The test classes are starting points. Record both revisions,
inputs, observed effects, durable results and missing cases. A passing suite
on one client cannot establish parity.

| Event or race | Required result | Android tests | Desktop tests |
| --- | --- | --- | --- |
| Concurrent Send, stale callback, admission rollback | Serialize per conversation. Commit input, placeholder, Run and selections together. Start external work only after exact binding. Reject stale results without affecting another owner. | `ConversationGenerationStateTest`, `ChatDaoRunAdmissionTest` | `ConversationMailboxTests`, `ConversationExecutionAdmissionTests` |
| Busy Send then completion or Stop | Keep pending input in memory. Claim FIFO once into one fresh Run with separate user rows, attachments and origins. Use the last retained input's selection. Recheck permissions. Restore a failed claim ahead of newer arrivals. | `QueuedGuidanceDrainExecutorTest` | `GuidanceQueueTests`, `FiloQueueTests` |
| Stream interrupted during output or retry delay | Respect retry eligibility and budget. On replay restore the attempt baseline, preserve committed rounds and discard unaccepted calls. Publish the restored snapshot before backoff. Stop cancels the wait and retains its diagnostic. Exhaustion preserves final partial output with one error. | `ProviderPassRetryAccumulatorTest`, `GenerationRetryErrorPersistenceTest` | `ProviderRetryTests`, `ProviderBodyRetryTests`, `ProviderReplayTests` |
| Tool result duplicated, denied or late | Execute only an authorized batch. Persist ordered calls and results before continuing. Reject stale callbacks. A failed commit cannot advance the pass or replay a side effect. | `ToolRoundEffectCoordinatorTest` | `ConversationRuntimeToolReducerTests`, `AgentToolGenerationTests` |
| Guidance arrives at the tool boundary | Evaluate automatic Compact first. If required, only its exact durable success permits handoff. Pending or claimed guidance wins over a no-input continuation in one serialized decision. Failure, Stop or a missing marker leaves the queue intact and starts neither. | `GenerationManagerToolRoundTest`, `StandardGenerationContinuationLauncherTest` | `ToolBoundaryTests`, `CompactRuntimeTests` |
| Compact, Recompact or delete | Disable tool execution. Preserve ordinary model settings. Only a successful marker on the selected ancestry bounds context. Replace the exact marker in place with a fresh Run. Delete only that marker and reconnect descendants. | `ConversationCompactControllerTest`, `ContextCompactGraphAnchorTest` | `CompactGraphTests`, `FiloModelActionsTests` |
| Checkpoint races terminal output | Close intake and drain accepted writes before terminal commit. Reject late patches. A failed terminal transaction cannot publish success or release the slot. | `StreamingCheckpointWriterTest`, `GenerationTerminalSettlementControllerTest` | `ConversationExecutionPersistenceTests`, `SqliteStorageSettlementTests` |
| Stop before bind, during commit or after bind | Cancel the exact owner. If admission commits concurrently, settle that Run without launching new work. Release once after execution and required persistence settle, in either order. Retry failed persistence without repeating execution. | `ConversationRuntimeStopReducerTest`, `ConversationGenerationStateTest` | `ConversationRuntimeStopReducerTests`, `ConversationExecutionStopTests` |
| Reopen after process death | Defer interactive recovery to explicit open. Prove membership and absence of a live owner. Recheck Run, pass and prior status. Stop an interruption with process recovery as the reason. Never replay generation, tools or delivery. | `ConversationOpenRecoveryTest`, `ConversationFamilyRecoveryRoomTest`, `WebUiSyncRecoveryTest` | `OpenRecoveryTests`, `ConversationRuntimeRecoveryReducerTests`, `SqliteStorageSettlementTests` |

<a id="open-differences"></a>
## Alignment with Android

The following three Desktop paths now use the Android behavior as their
reference. Preserve these scenarios during future changes. Use the local
[implementation routes](interfaces.md#shared-runtime-contracts) and the test
matrix above. Keep observed results, revisions and outstanding differences
in the change record.

| Path | Comparison to run | What to inspect |
| --- | --- | --- |
| Queue | Queue two identical inputs under different models. Remove the last in a second run. Mix in a sourced input, then fail one admission. | Each retained item has its own ID, parent, media and source. One fresh Run answers the chain using the final retained selection. On failure the same IDs precede newer arrivals. Existing merged history stays unchanged. |
| Provider retry | Fail a selected transient read after text and an unaccepted tool call, then repeat following a committed tool round. Stop during the wait and separately exhaust the budget. | Replay stays in the same Run and pass. Reset speculative content, usage and calls to the pre-attempt snapshot. Preserve committed work. New output clears the retry diagnostic. A permanent rejection ends the pass. |
| Open recovery | Seed two families. Start the process, list chats, then open a root and separately a child. Repeat an open, cancel a walk and fail a sibling transaction. | No startup repair. Check the selected owner first, then proven direct children one at a time. A child open leaves its parent alone. Skip active or delegated owners. Preserve receipts and unrelated families. A failed sibling cannot roll back another child. |

## Executable Stop sequences

Both Stop reducer suites replay the same seven sequences from stop-traces-v1.txt.
Android reads the core model test resource. Desktop embeds its development copy.
With an Android checkout the Desktop baseline fails on a hash mismatch. Each line
starts after Stop has issued cancellation and requested durable finalization.
Each token pairs an input with the required outcome. Execution settlement and
durable commit may arrive in either order. A failed commit retains ownership,
duplicates and stale results preserve object identity without effects, and
only the second settled barrier releases the slot. Add a trace and both
adapters together when extending the vocabulary. Replay does not cover storage
fault injection or native lifecycle callbacks. Run the integration matrix too.
