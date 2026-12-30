# Android generation ownership

This refactor preserves the [generation lifecycle](message-generation.md),
[tool grants](generation-tool-inputs.md) and [cross-client loop](agent-loop-parity.md).
No schema, wire format, UI, prompt, capability, retry or notification change is intended.
Before adding a step, identify its input lifetime, its state writer and the exact
identity authorizing execution. Do not add another job, monitor or queue.

## Entry and responsibilities

| Stage | Owner and integration |
| --- | --- |
| Admission | MessageGenerationController validates the command. DirectAcceptedInputEffectExecutor and QueuedGuidanceDrainExecutor commit the graph through AcceptedInputGraphWriter. Reconcile uncertain writes before restoring any claim. Queued messages keep their own IDs, source and FIFO order. |
| Branch changes | ConversationEditService and ConversationRegenerationService keep the existing branch checks, transaction, admission and rollback. Model-only and user edits retain their distinct semantics. |
| Frozen input | GenerationRequestBuilder captures model, prompt, provider, sampling, tools and transcription once. Automatic Compact accounting uses the ordinary request's projection, independently of the summary model. Keep capability inputs scoped to the admitted conversation. |
| Bound run | BoundRunGenerationLauncher passes the existing BoundRunGenerationRequest, the exact Job, callbacks, stream scope and request trace. GenerationManager composes dependencies and keeps the coroutine-local HTTP scope. Each run creates a separate generation execution. |
| Execution | Validate the stored placeholder and current pass, acquire the foreground lease, publish transcription snapshots, enter the provider loop and settle once. There is no mutable run state on GenerationManager. |
| Provider and tools | A pass starts only on the matching mailbox effect. Accept its closed outcome before requesting the tool effect. Consume the validated batch exactly once. Commit the complete result before shell acknowledgement, boundary selection, guidance or another request. |
| Settlement | Close the asynchronous checkpoint lane under NonCancellable before requesting the terminal effect. Keep the second NonCancellable block separate. Acknowledge the actual Room result and publish the final overlay even after a failed write. Completion effects run outside those blocks under the original lease. |

## Choosing an extension point

* Add a provider field to the matching part of `GenerationConfig`. `GenerationEndpoint`
  contains secrets and redacts its diagnostic string. `GenerationProviderOptions`
  covers wire capabilities. Sampling, reasoning and prompt rendering have separate
  inputs. Only `GenerationRequestBuilder` reads live settings for this snapshot.
* Add interactive permissions to `InteractiveToolGrants`. Check the scoped tool
  projection, queued permission intersection, automatic Compact and automation
  admission together. Later settings and later queued sends must never relax an
  earlier denial. Use `CompactAccounting` for the ordinary request's costs.
* Extend `GenerationExecution` for lifecycle decisions and `GenerationAgentLoop`
  for per-pass sequencing. Keep identified mailbox transitions in `RunEffectCallbacks`
  and screen projections in `GenerationCallbacks`. An overlay update has no
  authority to issue a tool call, save a message or release a newer lease.
* Add new-chat transaction inputs to `NewChatCommit`. Keep selection and wait
  decisions inside the admission mutex and outside the graph writer. The writer
  receives the accepted effect and never resolves a new model or grants.

## Concurrency and failure

* Keep the generation owner token, conversation, run, pass and effect IDs distinct.
  Never derive permission to publish or write from a visible loading indicator.
* Preserve the existing queue mutex, graph transaction and mailbox order. Check
  authority again after suspension. Do not hold locks over provider or tool work.
* Cancellation during transcription adopts the latest partial snapshot. Finish
  incomplete tools and rethrow cancellation after settlement. A provider with no
  response contributes no usage. A stale completion cannot start another tool batch.
* Preserve-Context Compact keeps refused rounds in memory only and stops after
  four rounds. No durable tool IDs or external acknowledgements originate there.
  A successful committed round checks automatic Compact before queued guidance.
  A guided boundary can succeed with no answer text.
* Bind preparation, model dispatch and completion callbacks to their stage. Use a
  typed value only for a coherent domain concept with a shared lifetime. Keep
  application dependencies outside run snapshots and keep mutable buffers local.

## Verification and rollback

Compare dispatch payloads, first and subsequent pass identities, usage, retry,
tool results, queued restoration, Stop in either order, checkpoint fencing and
the terminal visibility/notification decision. Run generation, conversation,
automation, tool and transcription tests and the architecture checks. Compare
source contracts with the new execution owners. Roll back the owner and its
callers together. Persisted data needs no migration.
