# Repository operations and documentation

Start at [architecture](../ARCHITECTURE.md) and the [development index](README.md).
Use the same rules for agents and people. Select the rows that match the actual
work. For an unfamiliar change, locate the public entry, caller and state owner
before proposing a boundary. If no contract fits, register the new area before
implementing it. A read-only question does not authorize a patch.

## Choose the operation

| Operation | Before acting | Completion evidence |
| --- | --- | --- |
| Inspection or diagnosis | Confirm checkout, scope, revision and local changes. Prefer source, synthetic data and existing logs. Preserve evidence before a restart. | Findings with source locations. Separate observations, hypotheses and untested cases. |
| Planning or design | Map owners, dependencies, users, affected clients and risks. Resolve material ambiguity with the requester. | Proposed behavior, interface, migration, tests, rollback and explicit exclusions. |
| Feature or behavior change | Follow [the feature workflow](extension-guide.md) and [template](feature-template.md) in order. Define the user-visible outcome before the API. | Registered contract, current integration example and tests for success and failure. |
| Defect | Identify the violated rule and reproduce at the responsible boundary. | A failing case that now passes and a check for neighboring behavior. |
| Refactor or rename | Record preserved outputs, identities, concurrency barriers, references and compatibility. Identify any intentional change. | Compare before and after, including negative cases. Update paths, consumers, reflection and architecture inventory. |
| UI, motion or accessibility | Follow [Before any UI change](ui-components.md#before-any-ui-change). Define interaction, layout, visual reference, motion and component reuse before coding. | Check narrow and wide layouts, input modes, focus, localized text, motion, state restoration and interaction on the actual view. |
| Storage, schema, sync or import | Check old readers, versions, permission, transaction scope and data retention. Work on isolated copies or synthetic stores. | Migration, round trip, interrupted write, retry, rollback and no unintended writes or sharing. |
| Dependencies, build, CI or generation | Inspect the responsible configuration, versions, platform matrix, generated inputs and external effects. Obtain authority for new dependencies or environment changes. | Reproducible check from the documented entry point. Never commit credentials, local machine paths or generated build output. |
| Documentation or localization | Find the normative source, references and maintained translations. Keep history clearly labeled. | Resolve links, verify examples and check rendering for the affected audience. |
| Review, integration or recovery | Re-read working tree and index. Keep concurrent work separate. Give each parallel worker disjoint files and a shared contract. | Inspect the final diff, run combined gates after all edits, report skipped checks and leave an actionable handoff. |
| Deployment, publication, cleanup or service changes | Check authorization for each target and effect separately. Recheck active work, identity, backups and rollback before disruption. | Verify actual version, artifact identity and result. Stop and inspect an ambiguous external failure before repeating it. |

Do not replace an existing data store to make a test pass. Do not weaken a guard,
reformat unrelated code or discard another contributor's work. Keep production
credentials, user conversations and private execution logs outside the repository.
For a sensitive or irreversible operation with unclear scope, resolve authority
before executing it. For an unlisted operation classify the effect first and
apply the closest rules above.

## Which documents change together?

| Trigger | Required synchronization |
| --- | --- |
| New subsystem, dependency direction, state owner, control flow, lifecycle, storage authority or verification entry | Update [ARCHITECTURE.md](../ARCHITECTURE.md) in the same change, including the diagram or ownership text that changed. Update the index and interface route. |
| New or changed command, event, projection, protocol or setting | Update the owning product contract, [interface guide](interfaces.md), call sites, examples, defaults, error and compatibility rules, and contract tests. |
| New component, variant, token, gesture or accessibility behavior | Update the [UI catalog](ui-components.md), owning page contract and representative view tests. Record the reuse and platform decision. |
| Shared feature or lifecycle | Consult [client parity](cross-client-parity.md) and [agent loop parity](agent-loop-parity.md). Update both copies together when the common rule changes. Record intentionally different behavior. |
| Installation, build, packaging, privacy or visible usage changes | Update applicable root guidance, help, translated resources, privacy statements and release instructions. Keep private deployment instructions local. |
| Changed rule, tool, path or renamed file | Find references across architecture, contracts, examples, scripts and contributor entry points. Update affected links and verification commands. |

The maintainer of a change owns these updates. In review list each affected
document and its section, or explain why its contract stays valid. For shared
work include both revisions, each client test and any unverified surface.
Keep a single current definition of each rule and link to it. Use relative
source links, named tests and stable anchors instead of copied source listings
or line numbers. Remove superseded instructions or label them historical.
Logs describe a run. Architecture and module contracts describe the system.

## Required closeout for every task

1. **Behavior consistency.** Write the starting behavior, intended delta and actual
   result. Check equivalent inputs on every affected entry point, including the
   sibling client for shared behavior. Compare events, visible state, writes and
   side effects. Record approved platform differences and unresolved mismatches.
2. **Regression.** Reproduce the original scenario and an adjacent unaffected
   case. Cover failures and, where applicable, both orders of cancellation,
   late results, retry, duplicate delivery and restart. Assert unchanged data and
   effect counts. Run focused tests and the relevant integrated gates on the final
   tree. Rerun affected checks after any fix or merge.
3. **Evidence.** For each check give the command or fixture, expected and observed
   outcomes and revision. Classify each discrepancy as intentional, pre-existing,
   new or unresolved. Fix new regressions and retest before closing. Record blocked
   checks with the impact and next action. Never count skipped tests as passes.

For diagnosis, plans or documentation alone, verify claims against current
owners, check the affected examples or links and confirm the scope did not
change product behavior. Record *why* runtime checks do not apply. Every task
has both a consistency finding and a regression finding, even when the only
changed behavior is a build or contributor workflow.

| Scenario and revision | Before → expected → observed | Peer or other entry point | Regression evidence | Exceptions or next action |
| --- | --- | --- | --- | --- |
| Name the fixture and actor | Include writes and effect count | Give evidence or explain scope | Record result and command | Name unresolved risk and owner |

## How to assess the engineering baseline

Use a starting revision and the combined final diff. Evaluate each row separately.
A task progress percentage counts work items. It never grades architecture.

| Review | Pass criterion | Blocking example |
| --- | --- | --- |
| Ownership | Each change names one writer, the allowed callers and its lifetime. The view consumes presentation state. | Direct storage mutation from a view or a second loop in a transport. |
| Structure | No new prohibited dependency, unjustified partial declaration or routine overage. Compare actual sizes and inventory with the starting point. | Moving a state writer behind a broad extension or increasing a ceiling to pass. |
| Behavior | Compare success and failure paths including peer behavior, state identities and durable effects. Explicitly approve intentional changes. | A new mismatch, lost input, duplicate side effect, stale permission or unresolved change in recovery. |
| Regression | All affected required gates pass. Document environment skips, alternate coverage and unverified platforms. | A failed affected test, absent required evidence or tests that only check spelling. |
| Discoverability | The workflow leads to current architecture, domain contract, declaration, integration path, UI guidance and verification. | Missing behavior or API specification, dead path, or contradicting shared contract. |

Report the scoped baseline as ready only after the relevant rows pass. Track
pre-existing outliers separately with the responsible module, evidence and
next extraction or paired scenario. They remain constraints on the next change
to that area. A local contract check cannot approve product behavior or establish
that two different runtime implementations are equivalent.

## Working with other contributors

Before editing, check the branch, worktree, index and the diff for each intended
file. Preserve unrelated work. Agree on one contract and disjoint write areas,
including build outputs. Parallel workers report their changed paths, tests,
exceptions and next action. The integrating contributor rechecks the combined
tree, reviews each staged path, and runs shared checks sequentially when they
reuse test outputs. Resolve conflicting edits at the owner. If a check fails,
preserve its output, isolate a cause and rerun the affected checks after repair.
Before resuming, verify the handoff against live files, branch and running jobs.

## Completion record

- Scope and product contract, affected surfaces and intentional differences.
- Interface owner, inputs, outputs, concurrency and rollback invariants.
- Architecture, API, component, parity and manual updates checked.
- For UI changes, link the design decisions and reference screen. Record the shared component
  reused or extracted, affected callers and verified layout, state transitions and focus behavior.
  Include the reason for any one-off control and list pending visual checks.
- Commands and results for focused, full, UI, compatibility and link checks.
- Files and commits, skipped environments, known risks, pending work and the
  next safe action. Distinguish a local commit from a push, install or release.

Run `./development/verify-docs.ps1` to check maintained entry points and their
local links. Pass `-PeerRoot` with the sibling checkout to compare shared rules.
A standalone check covers the local files only. Review semantic accuracy and
the actual order of design and implementation separately.

## Localization before commit

Every new or changed user-facing surface ships with complete translations in
the same change. Cover en, zh, zh-Hant, es, fr, de, ru, pt-BR, ja, ko, ar, vi
and pl, including shared WebUI. Check headings, navigation, dialogs, menus,
accessible names, tooltips, errors, retry, loading and empty states, and
messages constructed from live data. Use a complete localized format with
indexed arguments and appropriate plural forms. Do not construct prose from
translated fragments. A known language falling back to English is a defect.

Keep provider identity, protocol and credential keys, model IDs, user aliases,
custom names, user text and already formatted remote labels intact. Only use
the built-in identity to select a localized display label. Translate account
and provider terminology around brands. Leave brands, literal code, units,
paths, URLs and protocol names intact when appropriate. Review every other
equal-to-English value in context. Do not translate untrusted server output
as a resource key. Recompute presentation on language change.

Before committing UI changes run `python development/verify-i18n.py` with
both checkouts side by side, then the platform tests and build. Review the
source diff for inline strings and test new, reopened and edited state in
English, both Chinese scripts, a long translation and Arabic RTL. Include
failure, empty state and screen-reader labels. Record skipped checks.
Android keys belong to the union of all XML files per locale and resource
type. Never copy a key just because a same-named XML file lacks it.
Desktop checks include UI and tool catalogs. WebUI browser chrome follows
the browser locale, and host-rendered labels follow the app locale. Keep
the two WebUI catalogs and their tests in sync. Use local synthetic fixtures.

### English Capitalization by UI Role

Classify each string by its job before writing it. Apply this table to native
and browser UI, including menus, shortcuts, dynamic variants, empty states,
screen reader names, tool history, streaming updates and screenshots. Split
resource keys when identical words play different roles.

| Role | Required English style | Examples |
|---|---|---|
| Page, tab, navigation destination, sheet, dialog, panel, section, column, chart, card or group heading | Title Case, including confirmation questions | Voice Chat, Delete Compact Message? |
| Settings row headline, toggle name, standalone option, named preference or mode | Title Case | Show Provider Name, Microphone Input, System Default, Ask Every Time |
| Menu command, button, toolbar action, chip that triggers a command, matching accessible name or short command tooltip | Title Case | Review Sync, Sign In, Stick to Bottom, Clear Search |
| Built-in tool title in every lifecycle state, including search and call wrappers and the resolved operation | Title Case, no state, arguments, period or ellipsis | Use Remote Tools, Read Remote Messages, Wait for Job |
| Input field label directly attached to an editor, inline property or key/value caption, unit or dimension | Sentence case, preserve names and units | Model name, API key, Timeout (ms) |
| Placeholder, helper, example, row description, explanatory tooltip, accessibility hint or live announcement | Sentence case with natural punctuation | Enter a model name |
| Status, badge reporting state, counts, progress, timestamp, subtitle, error, empty result, snackbar or notification body | Sentence case. Omit the final period on short fragments | No results, Generation stopped, Remote access not authorized |
| Tool summary, activity or result text, even beneath the matching title | Sentence case. Use progressive wording and … while active, past tense for completion and a concrete reason for failure | Reading remote messages…, Read remote messages, Failed to read remote messages |
| User, provider or OS data, code, identifiers, device names, paths, URLs, model IDs, keyboard symbols and literal examples | Preserve original spelling and case verbatim | ChatGPT, DeepSeek, OpenAI, WebUI, MCP, USB, iOS |

A heading in an empty state follows heading rules. Its explanatory line follows
body rules. A notification title naming a surface uses Title Case. A sentence
reporting an event uses sentence case. The row that opens an editor can say
**Provider Name** while the label next to its text box says **Provider name**.
Read-only accessibility names mirror the visible role. A standalone actionable
question uses Title Case and a question mark. A question in prose uses sentence
case. A short pick-list command follows action rules. A dynamic value remains data.

Capitalize the first and last words and all major words including verbs
(Is, Be), pronouns, adjectives, adverbs and phrasal particles (Look Up,
Sign In). Lowercase interior articles, coordinating conjunctions and short
prepositions such as a, an, the, and, but, for, nor, or, so, yet, as, at,
by, from, in, of, on, per, to, via and with. Capitalize major components
of hyphenated terms. Preserve acronyms, official product spelling, placeholders
and the case of interpolated data. Apply native conventions in every other locale.

Author case in resources. Never run a blanket casing operation on translated
or interpolated UI. Before committing, classify every added or changed string,
compare adjacent rows and actions, check streamed and restored cards and run
`python development/verify-i18n.py`. Add a positive and negative example when
adding a role or extending the registry. Review dynamically composed and
unregistered strings manually. A casing mismatch blocks submission.
