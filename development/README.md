# Agora Android development workflow

## Follow the change from request to verification

Use this route for [people and automated contributors](../CONTRIBUTING.md). Start at step 1 for
every operation. A read-only investigation may go directly from scope and
evidence to step 5. Record the reason when a check is inapplicable.

| Step | Read | Produce |
| --- | --- | --- |
| 1. Establish scope | [Operations and authority](operations.md), [architecture](../ARCHITECTURE.md) | Checkout, current changes, affected paths and state owner. Separate local changes from external effects. |
| 2. Specify behavior | [Feature template](feature-template.md), relevant domain contract, [client parity](cross-client-parity.md), [agent loop](agent-loop-parity.md) | Product goal, examples, failure cases, old data, platform exceptions and observable differences before implementation. |
| 3. Define the interface | [Interface routes](interfaces.md), [extension rules](extension-guide.md), [UI components](ui-components.md) | API and compatibility, event sequence, integration points, resource lifetime and test plan before code. |
| 4. Implement and review | Relevant contracts below and the owning tests | Small independently verifiable changes. Update diagrams, consumers, tests, examples and module guidance together. |
| 5. Verify and hand off | [Required closeout](operations.md#required-closeout-for-every-task) and local checks below | Behavior comparison and regression results, exceptions, remaining risks and exact delivery status. |

If no route fits, create and register the missing contract before adding code.
Update the root architecture in the same change as any new boundary, state
owner, dependency, lifetime or verification route. A task log cannot replace
the maintained contract. Run `./development/verify-docs.ps1` from the root.

## Choose a feature contract

Use the [module registry](#7-module-contract-registry) and the
[interface guide](interfaces.md) to find the responsible owner. Changes to
queue admission, retry or recovery start with the
[shared runtime contracts](interfaces.md#shared-runtime-contracts) and
[Android reference scenarios](agent-loop-parity.md#alignment-with-android).

## 1. Authority and update rule

Current explicit user requirements have the highest product authority. The applicable documents
under this folder persist those requirements across tasks. Production code, tests, older
architecture prose, and historical behavior must align with them.

When a user changes a contract:

1. define product behavior first, then the interface and integration before implementation;
2. map the requirement to one owning module and focused verification;
3. update conflicting code, tests, and older documentation;
4. do not preserve the conflict through a feature-local exception or a parallel contract.

Runtime source remains evidence of current implementation, but current implementation does not
override an explicit contract.

## 2. Mandatory core contracts

These generation and Room invariants govern Agora-owned conversations. Externally owned
Remote sessions follow [remote-sessions.md](remote-sessions.md), as explicitly requested
by the owner; they reuse the presentation while leaving execution and durable truth with each native harness.

- Reuse the ordinary pipeline, state owners, durable transactions, concepts, and objects to the
  maximum practical extent.
- All software behavior must match its core contracts in normal, concurrent, cancelled, failed,
  stopped, recovered, automated, and legacy-compatible paths.
- Room is durable truth. A streaming overlay or UI projection is not a second graph or state owner.
- One conversation has one process lifecycle authority and at most one durable live Run.
- Every newly admitted send/generation receives a fresh identity. Terminal work is never reopened.
- Asynchronous results are accepted only with exact conversation/owner/Run/pass/effect identity.
- Checks and writes that establish one invariant belong in one atomic transaction or one serialized
  decision boundary.
- Pure policies stay pure. UI grouping, context assembly, state transition, Provider execution, and
  persistence are separate responsibilities.
- Fail closed on stale identity, graph drift, unsafe legacy state, missing/cyclic ancestry, partial
  transaction results, and ambiguous ownership.
- Protect user data first: never lose, duplicate, reorder, broaden-delete, or silently overwrite
  messages, queue entries, attachments, branches, or terminal output.

For a chat change, identify the [local presentation owner](chat-presentation-boundary.md)
or [Remote session owner](remote-sessions.md) first. Record which conversation,
visit and runtime own each callback. Link the affected route in
[interfaces](interfaces.md), then test a second visit while the first is in flight.

## 3. Concurrency and robustness invariants

1. The conversation mailbox/reducer is the single in-process transition authority.
2. The Room active-slot constraint and transaction predicates are the durable concurrency fence.
3. External Provider/tool work starts only after the exact durable Run binds successfully.
4. Stop and natural completion obey their defined coroutine and persistence barriers.
5. Checkpoint work closes before terminal persistence so an old snapshot cannot resurrect streaming.
6. Queue ownership is explicit; claim failure returns the exact batch and successful commit
   transfers it once.
7. Locks protect only bounded decisions/transactions and are not held across network, Provider,
   tool, UI, or long-running suspension.
8. UI-derived graph targets and selections are re-read at the serialized/transactional boundary.
9. Replacement/deletion transactions modify only their declared target and structurally necessary
   metadata.
10. Cancellation, process death, retries, duplicate callbacks, and out-of-order completion must
    converge to a deterministic durable state.

The design goal is to minimize failure surface and failure modes: one execution path, one state
authority, narrow mutation capabilities, short lock scopes, fresh identities, atomic graph
changes, bounded persistence, and explicit stale-result rejection.

## 4. Global lazy loading and load-performance invariants

Interactive application entry loads only the minimum conversation-list projection required to render
the list. Before the user explicitly opens a conversation, application startup must not load complete
conversation rows, message graphs, Composer drafts, attachment JSON, branch or Run state, generated
media, or any other conversation-owned payload. It must not enumerate conversation owners to decide
whether validation or recovery work exists, validate files or durable references, create per-owner
runtime or Composer sessions, or resume conversation-owned jobs. After that list is visibly available,
automatic semantic maintenance is limited to two admissions defined in [semantic-search.md](semantic-search.md):
read the active Embedding model's lightweight ledger row and the durable metadata completion row;
schedule at most one bounded cache worker per model and one unique legacy metadata worker when needed.
The once-only metadata worker may read legacy message identities and source input in small, resumable
background pages to build durable metadata. It runs independently of Auto Cache and makes no Embedding
API or local-model calls; only enabled Auto Cache or an explicit cache action admits vector generation.
Neither admission delays list publication, executes aggregate counts, scans source bodies itself,
instantiates conversation runtime state, or authorizes unrelated validation/recovery work. Completed
metadata is reused on later launches; ordinary writes maintain only their affected sources and
conversation summaries.

Explicitly opening one conversation is the admission boundary for its state. That action may load,
deserialize, validate, and recover the selected owner. It also admits ordinary validation of all indexed
child conversations in the selected parent family; a selected child must prove its durable parent
membership before widening that scope. Native and WebUI share one open-recovery boundary. Enumerate
only child IDs, validate one child at a time, and skip active in-process execution or registered
delegation Jobs until their lifecycle owner removes them.
Opening conversation A must not read, validate, restore, cache, or schedule work for unrelated owners.
Unopened families remain dormant after process death. Work already admitted for an opened family may
continue in the same process after navigation, but this never authorizes a global scan or restart.

Load performance is a primary architecture, implementation, and review constraint. Startup and page
entry queries must use narrow projections, avoid unused large columns, and keep database, JSON, file,
CPU, bitmap, memory, and coroutine work demand-driven and bounded. Shared locks must not make the
selected owner's page load wait behind unrelated owners. Verification must prove that startup performs
no conversation validation or recovery, selected-owner work has priority, unrelated owners remain
untouched, and worst-case recovery concurrency and retained state are bounded. Compilation and small
functional tests alone are not load-performance evidence.

## 5. Abstraction and growth principles

- Do not create a new concept, state machine, controller, interface, wrapper, factory, or data
  object when an existing owner plus a parameter can express the behavior safely.
- Extract only for a cohesive invariant, a real side-effect/transaction boundary, or multiple
  genuine consumers.
- This is a mandatory review gate: every proposed abstraction must name which of those three
  conditions it satisfies, why the existing owner plus parameters is insufficient, and which
  existing responsibility or duplication the new abstraction removes. Missing evidence blocks the
  change.
- "Reuse" does not authorize speculative `Descriptor`, `Capabilities`, `Policy`, `Strategy`,
  `Adapter`, configuration-wrapper, or pass-through objects. Do not introduce a data object merely
  to rename, regroup, or shuttle fields already owned safely by an existing object.
- Prefer a direct protocol-local branch or one additional parameter when it is clearer and has one
  owner. Generalize only after real shared behavior exists; do not build an object model for
  hypothetical Providers, transports, models, or future consumers.
- Do not allow a simple controller/manager to accumulate unrelated admission, context, Provider,
  persistence, and UI responsibilities. Split along ownership boundaries, not arbitrary style.
- Prefer generic rules driven by durable fields over feature names, message prefixes, or UI
  location. Type prefixes may select rendering/protocol decoding, not a second lifecycle.
- Compatibility logic stays narrow and read-side/transactional. New writes always obey current
  contracts.
- Comments state ownership and invariants. Tests assert behavior, race/failure outcomes, and
  non-mutation guarantees rather than source spelling.
- Simpler architecture means fewer authorities and paths, not fewer safety checks.

### Class ownership across Kotlin files

Kotlin has no C#-style `partial class`. Keep each class and its state transitions together
by default. Do not simulate a partial class by widening visibility, passing a mutable state
holder to unrelated helpers or scattering writes across receiver extensions to meet a file
limit. For example, a new `ConversationRepository` extension must not expose a DAO or move
part of a transaction outside its owner.

Keep focused extensions such as pure projections and operations on a narrow public contract.
When one responsibility must span files, explain the necessity in review and identify the
single owner of mutation, cancellation and transaction boundaries. Apply the extraction
criteria above to new behavior and to changes in existing groups. Review direct members,
extensions and shared writers together, including those outside the architecture check.

## 6. Universal prohibited behaviors

Never:

- create a parallel generation, queue, Stop, settlement, context, or branch pipeline for a feature;
- infer Provider context from UI generation grouping, or infer Regenerate scope from context
  truncation;
- generate on a terminal/old Run ID;
- accept a stale or partially identified asynchronous result;
- hold a shared lock while awaiting external or long-running work;
- mutate suffix/neighbor messages as an implementation shortcut;
- turn a partial database update into a successful result;
- add a feature-specific merge/boundary exception when a global durable rule exists;
- weaken validators or tests to make an implementation pass;
- claim runtime/UI correctness from compilation alone;
- invent, accept, or refine an unconstrained autogenerated UI merely to produce
  an implementation or satisfy a checklist; every material UI decision must be
  governed by an applicable UI contract, an owner-approved page specification,
  or an established owner-approved reference, and missing authority is a blocker.

## 7. Module contract registry

Gradle source ownership and dependency directions are recorded in
[modularization-plan.md](modularization-plan.md). The behavior contracts below continue to
apply across those build boundaries.

| Scope | Required module contract |
|---|---|
| Draft, model menus, voice and attachment handoff | [Local composer](composer-boundary.md) |
| Local and Remote timeline, message permissions, editing and navigation | [Chat presentation](chat-presentation-boundary.md) |
| Browser controls for an existing conversation | [WebUI sync](webui-chat-sync.md) and [application UI](application-ui.md#existing-chat-sync-in-webui) |
| Browser detail freshness, hit testing and performance | [Long browser traces](webui-long-traces.md) |
| Cross-device history and replica convergence | [cross-device-sync.md](cross-device-sync.md) |
| CRDT sync for System Prompts, Skills, saved Memory and Active Memory | [Library integration](cross-device-sync.md#library-integration) |
| Remote settings, scoped model access, discovery and native receipts | [remote-tools.md](remote-tools.md) |
| External agent devices, existing sessions, independent Remote transport and shared chat presentation | [remote-sessions.md](remote-sessions.md) |
| Conch/Filo encrypted network requests and client read limits | [encrypted-agent-transport.md](encrypted-agent-transport.md) |
| Message generation, Run lifecycle, queue, tools, Compact, Regenerate, message actions/status, or Provider context | [message-generation.md](message-generation.md) |
| Tool input lifetimes, queued grants and semantic search | [Generation tool inputs](generation-tool-inputs.md) |
| Alarm delivery, task edits, worker cancellation and import exclusion | [Scheduled work](message-generation.md#scheduled-work-and-restore) |
| Automatic model context lookup, conversation budgets and model-window editing | [model-context.md](model-context.md) |
| Native and browser sandboxed HTML code-fence previews, static resource capabilities and transparent template guidance | [interactive-html.md](interactive-html.md) |
| Shared streaming Markdown, timeline/detail rendering, selection, media loading, and generation motion | [Streaming Markdown](streaming-markdown.md) and [long mixed messages](compose-long-traces.md) |
| Provider-hosted output, OpenAI-compatible request controls, thinking, service tier, and hosted tools | [provider-output.md](provider-output.md) |
| Embedded llama.cpp FIFO admission, Chat/Embedding residency, identity switching, Stop, or idle offload | [local-model-runtime.md](local-model-runtime.md) |
| Speech, playback, screen capture, Shell approvals, durable jobs and sandbox capability boundaries | [platform-resources.md](platform-resources.md) |
| Provider structured citations, citation persistence, marker cleanup, answer/source projection, citation copy/search/import/export, or citation accessibility | [citations.md](citations.md) |
| Embedding-cache reads, semantic conversation search, RAG ranking, or search eligibility | [semantic-search.md](semantic-search.md) |
| Generic Web Search providers/settings/tool execution or native provider-hosted web search | [web-search.md](web-search.md) |
| MCP fixed list/search/call tools, catalog discovery, target permission and cache-stable projection | [mcp-tools.md](mcp-tools.md) |
| Persistent Skill files, Skill catalog prompt projection, Skill tools/settings, or Skill archive transport | [skills.md](skills.md) |
| Application-level onboarding motion, settings category copy, or other non-message global UI behavior | [application-ui.md](application-ui.md) |
| All Agora model-input images, shared processing, preview/dispatch identity and dimension-based image token estimation | [image-processing.md](image-processing.md) |
| Native `.agora` archive categories, settings portability, import strategies, secrets, or backup compatibility | [import-export.md](import-export.md) |
| Shared Settings page structure, interaction, copy, localization, or documentation entry points | [settings-ui-ux.md](settings-ui-ux.md) |
| Phone Use device control tools, control lease, overlay, permissions and app access control | [phone-use.md](phone-use.md) |

Add a module document when a user defines durable behavior for another subsystem. Each module
document must describe current code ownership, allowed and forbidden responsibilities, concrete
behavior/state/data flow, concurrency and transaction boundaries, failure behavior, and required
verification. Keep one authority per contract; do not duplicate normative text across modules.

Documents under [`baselines/`](baselines/) are explicitly historical and non-authoritative. They
preserve migration or audit evidence only and never override the module contracts in this registry.

## 8. Development completion gate

Run the build workflow suites and `node --test app/src/test/webui/*.test.mjs` for browser
changes. Separately run each `app/src/test/webui/*.browser.mjs` file with Node, installed
Playwright and headless Chrome. If Playwright lives outside this checkout, point
`AGORA_PLAYWRIGHT_PACKAGE` at the package.json of the project that provides it. The tests
fulfill synthetic requests from local assets. Record browser results separately from Node
unit tests and device acceptance.

On Windows use a short, writable local temporary directory for the test worker,
with TEMP, TMP and the JVM java.io.tmpdir pointing to the same canonical path. This avoids
short-name aliases and deeply nested SQLite sandbox paths. No device data is needed.

After Gradle has populated the local dependency cache, run `./development/verify-architecture.ps1`
with JDK 21. It parses the selected Kotlin classes with the project compiler, comparing
non-private, non-protected direct functions and properties, primary constructor inputs
and syntactic launch calls (including nested bodies) against reviewed limits. Synthetic
members, extensions in other files and indirect launches require separate review. Reduce
limits when a feature store assumes ownership. A new settings key should use its feature
store and explicit persistence completion semantics. Keep backup preference writes and
schedule changes on AutoBackupSettings. A screen needing just a count should use the
visible-count projection, never the export query.

The scheduler, worker and task repository limits apply to two different entry
points. The [application container](../app/src/main/java/com/newoether/agora/di/AppContainer.kt)
supplies the maintenance callback for conversation writes. The native import
owner supplies the same operation for graph import. Both enqueue through their
Android context. Semantic metadata uses the WorkManager selected by its caller.
Keep the data layer testable with an explicit maintenance callback.

### Settings ownership

`SettingsManager` assembles durable stores. Read and change a complete record in its
own preferences transaction. Preserve all unknown fields and related keys within
the record's documented scope. Share a snapshot for related structural values and
credentials during [backup and restore](import-export.md). Use a dedicated comparison
when a form survives a network request, service switch or archive restore.

`SettingsRepository` assembles the published settings for application consumers.
Workers call `awaitInitialLoad()` before using eager defaults. Each owner registers
its initial signal during construction and publishes the value before signaling.
`EditableSetting` writes simple values in gesture order. Use `SettingWrites` per
record for partial edits, retaining a completion result when the UI needs it.
The store remains the publication source. Never expose the manager, publication
barrier or coroutine scope to page code. Read the selected model, protocol and
permissions at [generation admission](message-generation.md).

Preserve gesture order at the application boundary. Use `EditableSetting`
for independent Plan toggles and `SettingWrites` for the notification
collection. The language selector updates its cold-start mirror immediately.
Only the current mirrored choice may persist or offer an activity restart.
The restart action rechecks both its activity and language. An earlier
queued choice cannot replace a later import or reset.

| Consumer | Responsibility |
|---|---|
| Attachments | `AttachmentSettings` separates routing from encoding writes. |
| Appearance | `AppearanceSettings` owns message navigation and sidebar width. `FontScaleSettings` orders the three font controls. |
| Tools | `ToolsPreferences` composes shell, MCP and archive stores. Shared storage stays disabled on Play without modifying inherited data. |
| Providers | `ProviderSettings` publishes connections, certificates and metadata. The trust toggle stays a cold flow. |
| Generation | `GenerationSettings` applies retry gestures to the latest committed selection. |
| Search | [Web Search](web-search.md) separates dedicated keys from the allowed provider key. The credentials editor is cold. |
| Speech | [Speech profile edits](platform-resources.md#speech-profile-edits) validate the profile and credential source before commit. |


The 2026-09-11 owner requirement prohibits TypeScript in Agora, Filo and Conch.
Agora remains Kotlin; Filo moves fully to Go with no Node.js runtime dependency.
The current delivery includes merging Remote into the original Agora branch after
qualification, preserving its existing commits and unrelated uncommitted changes.

The owner requires a sustainable Filo and Agora baseline (2026-09-10). Split maintained
source, tests, resources and contracts by responsibility before files approach 999 lines;
target 700–800 lines or less. Never compress statements or remove useful formatting to
evade this limit. Preserve established behavior throughout structural cleanup. Baseline
equivalence checks and the full regression suite are mandatory after implementation;
every discovered regression blocks delivery until repaired or the change is reverted.
Compiler/cache success, artifact creation, deployment and owner phone UI acceptance
remain separate evidence. Keep the active goal open until its authorized work is complete.

### Release optimization and crash diagnostics

To make crash diagnosis and reverse engineering easier, minimize obfuscation.
Preserve class, method, field and other original names wherever possible. This
guideline leaves other compiler optimizations unrestricted, including shrinking,
inlining and merging. For Android releases (F-Droid and Play), keep R8 enabled
with `-dontobfuscate` and
`-keepattributes SourceFile,LineNumberTable` in `app/proguard-rules.pro` and verify
the merged release configuration when changing build rules or upgrading R8.
Retain the mapping for the exact build when diagnosing a crash. Optimizations
can inline or merge frames, so a mapping may be needed even with names preserved.
Crash reports use the literal `SourceFile` and omit free-form exception messages
to protect private data. Preserve this boundary when improving diagnostics.

### Before completion

1. re-read this document and every applicable module contract;
2. review the complete task diff against every touched invariant and prohibited behavior;
3. run focused success, race, cancellation, stale-result, rollback, and non-mutation tests;
4. run the project-defined full build gate after the final code change;
5. separate build/deploy evidence from unverified device UI behavior;
6. update module documentation whenever the accepted behavior or ownership changed.

## Generation, navigation and remote media

[GenerationExecution and GenerationAgentLoop](generation-ownership.md)
separate per-run settlement from provider and tool passes. Keep one owner
across direct submission, queue drain, checkpoint and cancellation.
[Remote scopes](remote-ownership.md) control connection access and read
invalidation. A [remote media read](remote-sessions.md) rechecks its
device and message slot on cache hits as well as downloads.
[Navigation](navigation-ownership.md), [settings](settings-presentation.md)
and [chat presentation](chat-presentation-boundary.md) define the UI lifetimes.

## Choosing a consumer boundary

Use the [settings route map](settings-capabilities.md) and the
[chat consumer and lifetime rules](chat-consumers.md) when selecting a UI dependency.
Review the [architecture gate](architecture-enforcement.md) when moving a boundary.
