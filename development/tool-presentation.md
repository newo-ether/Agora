# Tool Presentation Contract

This contract defines the user-visible title and summary semantics for every built-in, MCP, and unknown tool. `ToolPresentationResolver` is the canonical lifecycle resolver and `MessageItemToolLabels` is the canonical summary renderer.

`ToolDetailPresentation` owns resource-backed detail content selection and result fields shared by
Compose and the WebUI. It consumes `ToolPresentationResolver` rather than resolving another lifecycle.
Compose retains layout, selection, prefix-aware JSON rendering, and local image loading; browser
projection stays demand-driven within watched message payloads. Failed/stopped content never becomes
completed content, and shell exit codes remain command results rather than failures. Failed MCP
details retain the error label and show their stored text/structured payload as supplemental JSON,
without repeating text identical to the displayed error. This preserves diagnostic and historical
result evidence without overriding a recorded failure or changing Room. Stopped calls keep their
stopped-only presentation.

## Required workflow for adding a tool

Apply this checklist to every new tool and every operation added behind a search/call
router. Adding a schema and an executor alone leaves the feature incomplete.

1. **Define the contract.** Register the canonical name, input and result schemas, live
   permission checks, cancellation and one terminal result. Document success, empty
   pages, partial results, error codes and side-effect receipts. Keep protocol names,
   arguments, model-facing payloads and stored evidence independent of the UI language.
2. **Bind the title.** Provide a localized action title and a suitable icon. For a
   discovered schema, implement [streaming lookup](#search-and-call-title-lookup).
   Bind the resolved action to the same presentation rules as a direct tool.
3. **Write the tool summary.** Describe the action in progress and its actual outcome.
   Supply distinct completed, empty, failed and stopped wording, plus timeout and
   background states where supported. Define safe subjects, page counts and plural
   forms. Never use the title, raw JSON or an opaque routing ID as the summary.
4. **Format errors and details.** Specify failure evidence, known reason keys, unknown
   and missing-reason fallbacks, safe diagnostic fields and any recovery instructions.
   Apply [failure formatting](#failure-formatting) before generic label fallbacks.
   Give Arguments and Result explicit rendering and copy behavior.
5. **Localize in the same change.** Cover every supported locale, including accessibility
   text. Check complete phrases, placeholders, plurals and terminology in context.
   Merge all Android XML resources per locale before comparing keys. A translated
   sentence with an untranslated action or feature name still fails review.
6. **Verify before merge.** Exercise native and WebUI cards and expanded details with
   the same fixtures. Cover partial arguments, success, empty and unknown counts,
   explicit failure, Stop, malformed results, history replay and a locale switch.
   Assert coverage of every bundled operation and known error code across locales.
   Record tests and any unverified surfaces in the change description.

## Search and call title lookup

Follow the MCP timing for any tool whose schema comes from tool search. Search has its
own localized title. A call starts with its localized router title. As soon as the
closing quote of the exact top-level selector arrives, resolve the canonical action
and update that same card, without waiting for the argument object, execution or result.
Use the bounded JSON prefix reader (4096 characters), including escape handling.
Ignore nested keys, strings inside arguments, partial values and unknown selectors.
If the field falls beyond the prefix, use the validated full arguments when available.
Do not repeatedly parse the full stream or perform another search to render a title.

For app-owned schemas use a lookup table (LUT) keyed by router and exact operation ID.
Map to a resource key and the action's summary and error rules. Resolve resources in
the current app locale at display time. Store stable IDs, never translated titles.
Do not guess titles by splitting underscores or applying English title case. For
third-party MCP tools preserve the [server metadata contract](#mcp-router-presentation)
when no app-owned mapping exists. Never let an external name select a built-in action
from another router. Resolution is display-only. It cannot grant permission, dispatch
an operation, add a second tool row or reset the lifecycle.

## Failure formatting

Use the same order for direct and routed calls. Resolve failure once from the recorded
state, explicit provider error or a recognized failing envelope. Only then interpret
that tool's diagnostic fields. Keep Stop, timeout, successful text beginning with
`Error:`, `error: null` and ordinary shell exit codes distinct. Do not search user data
for nested error-looking strings.

For known codes, choose an actionable localized reason by code, using the phone claim
mapping as the precedent. Preserve additional safe, specific diagnostics in Result.
For unknown codes prefer a concrete safe message, then a readable code, then a localized
failure for the attempted action. Accept legacy string errors. Use a generic failure only
when neither the reason nor action is known. Keep exact codes and meaningful recovery
hints in details. Never expose credentials, raw transport exceptions or message bodies
as summary text. Do not rewrite stored data or change what the model receives.

On Android, `ToolPresentationResolver` determines state and extracts evidence.
`Resources.toolSummary` chooses the localized reason; `toolFailureReasonSummary`
strips execution wrappers, folds whitespace and caps the short reason at 160 characters
including the ellipsis. `ToolDetailPresentation` builds the separate detail body;
`WebUiToolDetail` projects it without reclassifying the result. Do not truncate detail
text to the summary limit. For example, `Error executing tool 'x': Error: command timeout.`
becomes `Command timeout` in the English summary only.

## Lifecycle

The visible lifecycle is deliberately small. `CALLING` and `RUNNING` share one active presentation. They must not create separate user-visible states or wording systems. Terminal presentations are completed, empty, failed, stopped, or running in background.

An exit code is a command result, not a tool failure. A completed shell call with any exit code uses `Command returned <code>`. Only transport, protocol, server, rejection, or other failures that prevent a usable command result use the failed presentation.

`shell_job_wait` describes its own action after completion. Its card summary is `Waited for shell job <id>` when the ID is available. The exit code remains a compact detail status. Background summaries do not expose job IDs.

Shell job `stopping` and `settling` are nonterminal background states. `stopped` and `interrupted` are terminal stopped presentations with distinct `Stopped` and `Interrupted` summaries. These server states use the existing terminal model; nonzero command exit codes are still usable results, not transport failures.

## Wording

Display names use title case and contain no lifecycle state. Active summaries use sentence case, present-progressive wording, and a Unicode ellipsis. Completed summaries use sentence case and past tense with no terminal period. Empty summaries explicitly state that no result exists and never masquerade as ordinary completion.

Failed summaries show a concrete error reason directly whenever one is available. Remove generic `Error:` and tool-execution wrapper prefixes from the summary, capitalize the initial natural-language word, and preserve paths, identifiers and the original result/detail text. For example, `Error: command timeout` becomes `Command timeout`. Only failures without a concrete reason use a localized attempted-action fallback such as `Failed to read <path>`.

New native `file_read` failures in both byte and line modes normalize an explicit backend
missing-file diagnostic to `File not found: <requested path>` before result persistence. Match only
a known missing-file reason tied to the requested path; permission, transport and unknown errors
retain their original reason. Preserve a differing original diagnostic in `detail`, along with server
and path. Successful file content and historical results are never reclassified or rewritten.

Execution failure is declared by provider error metadata or a structured protocol error, never by the spelling of successful text. A JSON `error:null` is absent error evidence, not the string error code `"null"`; explicit provider errors and `failed:true` remain authoritative. Historical FAILED rows cannot be reclassified from `ok:true,error:null` alone because older persistence did not retain the provider error flag separately. Active memory, saved memory files, and skill file bodies are arbitrary content, including bodies beginning with `Error` or containing JSON error fields. Stopped summaries use past tense. Background summaries state only that the job is running in the background and do not include its ID.

Reliable subjects and counts are shown. An unavailable count is not zero and must use a count-free default. Paths, commands, file names, IDs explicitly required by an action, and user input preserve their original case. Summary text describes lifecycle only. Result content and compact detail status must not replace it.

Known counts use locale-aware Android quantity resources, including singular results. A known web result count remains visible without a query subject. Summary subjects flatten whitespace and use a maximum of 120 characters including a final Unicode ellipsis only when truncated. Full arguments and result text remain unchanged.

For memory and skill reads, effective `names` takes precedence over `name` exactly as in the provider. A single target shows its name; a batch shows `Reading/Read N files`. A streaming count is reliable only once its names array is complete. Independent `file_read` calls retain separate summaries. Empty file content and an empty conversation page explicitly say that no content/messages were returned, not ordinary completion.

The active-memory reader is a distinct display target, not an ordinary saved memory file. Its title is `Read Active Memory`, its active summary is `Reading active memory…`, and its completed summary is `Read active memory`. Empty content and failures without a concrete reason also name active memory. Concrete failures still show the reason directly. This display distinction does not change the registered `active_memory_read` API, read target, execution lifecycle, or ordinary file-read summaries.

Memory/skill rename summaries show old and new names when known; description edits name the description action. `ask_user` distinguishes waiting for answers, queued questions, answered questions and skipped questions using actual returned facts. A mixed set shows answered count against returned question count without claiming every question was answered. Question outcomes are natural sentences with quantity grammar (`Answered 1 question`, `Answered 3 questions`, `Answered 2 of 3 questions`, `Skipped 2 questions`, `Queued 2 questions`), never label-colon-count text. `loop_stop` distinguishes a new stop from an already stopped Loop.

## File Transfer

`file_transfer` uses its own built-in kind within the existing summary and detail owners.
Calling/running summaries say `Transferring <source server:path> → <destination server:path>…`;
bounded prefix hints keep both endpoints visible while arguments stream. Terminal summaries prefer
actual receipt endpoints and show `Transferred <route> (<bytes> bytes)` or `Unchanged <route>`.
Zero bytes is a successful empty-file transfer, not an empty result. Completion requires `ok:true`,
a copied/unchanged status, both endpoint pairs, a nonnegative byte count and matching SHA-256 values.
A missing or malformed receipt never claims success. Explicit failed/stopped lifecycle remains
authoritative even when a receipt contains success-shaped fields.

Transfer errors recognize `ok:false`, nonnull structured error objects and ordinary tool error
strings. Resolve nested `error.message`, top-level message/reason/detail and then the specific
error code; decode a recognized JSON diagnostic embedded in a message without displaying its
wrapper as the reason. Preserve OS, permission, conflict and uncertain-commit instructions.
Unknown non-JSON diagnostics stay readable. Summary normalization remains presentation-only;
original arguments and successful result receipts remain unchanged in the shared JSON detail.
Native and WebUI consume this same resolver, localized summary and detail projection.

## Detail Bodies
Shell execute, get/wait and stop-job details use the same shell body, including stopped or interrupted
server results. The compact status remains distinct from command output. A failed call with no real
output shows only its failure, not an empty-output placeholder. Successful calls without output use
the localized `(no output)` label. Transport failure never turns arbitrary result text into output.
Memory, Active Memory and Skill reads render stored text literally through the existing file/code
body, never Markdown interpretation. One file and Active Memory start their separate line-number
gutter at 1; multi-file results retain original file separators in one unnumbered code body. Text,
selection and copy remain unchanged. Compose and WebUI consume this same presentation projection.
Empty JSON arrays and objects render the same localized `No content` label in native and WebUI
details, including nested values; do not show the `[]`/`{}` literal or an `(empty)` suffix.
Only complete containers are empty; an open streaming prefix must not claim emptiness or invent
closing syntax. Nested empty values appear
once beside their key, without an ellipsis or an extra child block. Raw tool content, copy data,
and lifecycle semantics stay unchanged; this is shared JSON presentation, not a Todo exception.
`file_grep` clamps integer `context` to the supported 0..10 range instead of rejecting it; a changed
value prefixes model-facing text with `context: N (requested M)`, while structured content retains
the actual backend result. Noninteger values still fail validation.

## Shell Purpose, Output and Retention

Every built-in `shell_*` tool schema requires `description` for the purpose of that call. All shell
calls keep `description` and other parameters, including `job_id`, in the ordinary Arguments JSON;
only the command is extracted into the existing code view. Execute/get/wait/stop results show returned
`job_id` and `description` fields through the existing JSON renderer at the bottom of Result, after
command output or failure details, omitting values already present in Arguments. Keep the full labeled
job ID visible there. Never move a parameter into Result or show an unlabeled job ID. A different original
job description remains visible as a result field. Neither purpose replaces the lifecycle summary or
invents success. Legacy calls and records without descriptions keep the existing fallback. Compose
and WebUI consume `ToolDetailPresentation` as the single owner; neither reparses output to invent
job metadata.

`head_lines` and `tail_lines` may be used alone or together on execute/get/wait. Positive selections
project only the model-facing text, insert the omitted middle line count, and return the full text
when ranges overlap. Structured content, retained output, UI display and copy preserve the complete
bounded backend output. Warnings, terminal evidence and job identity remain outside that selection.

Conch retains foreground and background snapshots until time expiry (24 hours by default), including
after successful Room settlement and ACK. ACK does not delete a job. Count eviction is disabled.
The list tool requests bounded metadata pages with `offset` and `limit` (default and maximum 100),
returns `next_offset`/`has_more`, and never inlines rolling output. Original job descriptions survive
get/wait/stop calls; the current action description never rewrites them. Paging reflects live ordering
and does not promise a frozen snapshot across calls.

## MCP Router Presentation

`mcp_list_servers` is a distinct localized list action with no target or argument subject. Active
wording describes listing MCP servers. Completed wording uses the returned page count when known,
never the total directory size or available-tool count; an unknown count uses count-free wording.
An empty page says no MCP servers were returned, without claiming the configured directory is empty.
Concrete failures retain their reason; failures without one use the localized list-server fallback.
The shared summary and ordinary JSON detail owners serve native and WebUI without a new layout.

`mcp_search_tools` is a localized search action with its query as a bounded progressive subject.
Active wording describes searching MCP tools. Completed wording uses the returned item count when
known; a zero-item page explicitly says no matching tools were returned. Counts describe the
returned page, never the entire matching catalog. Its result is ordinary immutable tool history.

`mcp_call_tool` retains that exact protocol name and its original outer arguments. Provider metadata
supplies the actual remote tool title and server target. Streaming metadata may inspect at most
4096 argument characters and only resolve a complete root `tool_id` string. An incomplete ID, a
nested ID, or an ID beyond that prefix does not supply a guessed title. At execution, the provider
resolves the fully parsed exact target and may publish its remote title with `TargetResolved`.
This event updates display metadata only and never creates a separate lifecycle.

Persist the resolved title and target in the existing tool segment and `ToolCallData` projection,
including completed result rows and fallback round construction. Replay, Regenerate and restored
history consume those fields without requiring a connected or still-existing MCP server. Legacy
per-tool MCP names retain their existing read-side title fallback. Native and WebUI consume the
same localized title, lifecycle, summary and detail owners; neither changes protocol identity.

## Native Structured Details

Measure object keys and array indices as chips against the same root width.
Add 8 dp per level up to one fifth of that width, without nesting cumulative
padding. Measure a scalar at the available width before placement. Keep it
beside its chip when both fit, otherwise use a separate full line below the
chip. Always stack multiline values. Reflow as streamed content grows, with
large fonts and in both layout directions. Preserve all characters and the
existing font size. Exercise the Remote search schema in JsonDetailLayoutTest.

## Remote Router Presentation

Apply [streaming lookup](#search-and-call-title-lookup) to `remote_call_tool` using
root `name` and the [bundled operations](../app/src/main/resources/agora/remote/remote.v1.json).
In every locale, use a direct progress phrase ending in an ellipsis. Never
concatenate a generic progress label, a separator and the card title.
The search title is independent of the call title. Persist the operation ID as display
metadata; recover it from original arguments for older rows. A replay must work offline.

| Selector or entry point | Example title in zh | Summary evidence |
| --- | --- | --- |
| `remote_search_tools` | 查找远程工具 | Query and matching tools on this page |
| `remote_call_tool` before identification | 使用远程工具 | Generic action until a recognized name arrives |
| `list_devices` | 列出远程设备 | Devices returned on this page |
| `list_harnesses` | 列出远程执行环境 | Environments returned for the selected device |
| `list_conversations` | 列出远程对话 | Conversations returned on this page |
| `get_conversation` | 查看远程对话状态 | Observed state, not message content |
| `read_messages` | 读取远程消息 | Messages returned on this page |
| `send_message` | 发送远程消息 | Submitted and delivered are distinct; neither implies a reply |
| `stop_turn` | 停止远程生成 | Distinguish requesting a stop from a confirmed stop |
| `get_operation` | 查询远程操作回执 | Report the observed receipt, never repeat the action |

Example fixture in zh: `{"name":"read_mess` keeps `使用远程工具`. When the prefix
reaches `{"name":"read_messages"`, show `读取远程消息` and `正在读取远程消息…`.
Two returned items produce `已读取 2 条远程消息`. An empty page with a cursor means
`本页没有消息`, not that the conversation is empty. A missing count is unknown.
Use localized quantity resources. Never include a message body in the card summary.

For `ok: false` inspect `error.code`, `error.message` and `error.next` at the router
boundary. Follow [failure formatting](#failure-formatting). In zh, `not_authorized`
shows `未获远程访问授权` even if the wire message is `Remote: not authorized.`;
The structured result retains `not_authorized`. Show a known reason once in the detail, with safe extra diagnostics and actionable recovery. Keep unknown codes available. `offline` reports an offline connection;
`stale_target` with `refresh` advises refreshing the target. Do not suggest a retry
for `none`, and never resend an uncertain write from a formatter. Test missing fields,
unknown codes, legacy failures, `ok: true` with an error-shaped message inside `data`,
and pending versus confirmed receipts. Keep protocol fields and raw identifiers intact.

## Phone Use Tools
The eleven `phone_*` tools use the shared Phone kind with localized action titles. Individual
native and WebUI cards use the shared Material Symbols Outlined `mobile_hand` icon, matching
Phone Use Settings and the control notification; mixed tool groups keep their generic group icon.
Active cards use progressive summaries ending in `…`; completed cards describe the finished action in past
tense without terminal punctuation. These summaries do not reuse the overlay's concise status
labels. Concrete structured failures such as `not_claimed`, `occupied`, `released_by_user`,
`permission_lost` and `app_blocked` retain their error reason through the existing resolver.
Native and WebUI use the same resource-backed summary and ordinary JSON/image detail owners.

## Remote Native Tools

Agora Desktop uses the same native resolver, localized title, summary and detail
as local chat. Only a revision-bound deferred Agora Desktop preview may use
Filo's optional JSON metadata in place of omitted arrays. Read the relevant
field in `_previewArraySizes` and, for an answer set, `_previewAnsweredCount`.
Prefer real arrays. Never infer a total from a clipped array prefix, a generic
count or a total across pages. Fall back to the existing no-count wording for
older previews. Missing file content in a preview does not establish an empty
read. Preserve the owner's explicit empty, failed, stopped and active states.
For a completed deferred call the first sheet frame uses the same summary
while loading, without showing a false empty body or the internal preview
metadata. The full revision replaces these hints when opened. Ordinary
results, other sources and stored messages ignore these metadata keys.

Remote tool payloads keep their native name, arguments, results and running state. A transient
Remote hint admits a pure, read-only format mapper at the shared detail boundary. Complete supported
Bash/shell/PowerShell, Read/Write/Edit/MultiEdit, Codex fileChange/apply_patch, Glob/LS/Grep and structured web
results reuse the existing terminal, file, diff, path, match and search components. Unknown tools,
missing required fields, wrong types and incomplete patches retain the original JSON/plain view.
Use the `powershell` language for the command block of a native PowerShell call. Keep
newlines and indentation intact and preserve the separate shell output and lifecycle.
Filo `imageGeneration` ends a group at the same boundary as a local generated image.
Load its thumbnail through the revision-bound tool image loader. A failed or missing
output must leave a stable preview area. See [Remote sessions](remote-sessions.md).

Unconsumed arguments and result metadata remain visible; mapping never mutates the Remote cache,
native execution, Room history or Filo protocol. Running calls may show a complete command, write
content or proposed diff before a result arrives. Native recorded lifecycle remains authoritative:
a failed activity stays failed even when its shell output and exit code can be rendered. Shell format
recognition selects the detail body without changing the recorded state. A nonzero exit code alone
does not declare a failure when the source has not recorded one. Native failures and stopped results
retain their evidence. A read removes a native line gutter only when every returned line supplies
consecutive explicit line numbers. Known arguments/results may use nested JSON string
envelopes, text content blocks, path arrays, Codex argv arrays, stdout/stderr or structured
output wrappers. The read-only mapper unwraps only recognized shapes and retains their
metadata as supplemental JSON. A Read of literal JSON file content preserves that content.
Neither receive nor presentation code cuts serialized JSON; remote preview bounds belong
to Filo's decoded-field projection. Unknown tools and invalid structures keep JSON fallback.
Codex fileChange renders every `changes` entry in order. String and object `kind` forms select
literal full-file added/deleted rows for `add`/`delete`, preserving source prefixes and blank
lines; `update` parses unified diff rows and shows an optional `move_path` from the kind or
change object. Each file is an independent section using the native primary-colored monospace
file-name header and secondary directory, plus a localized operation MetaPill. A move retains both
source and destination headers. Recognized Begin/End Patch, Update/Add/Delete File, Move to,
unified file headers and hunk markers are metadata, never repeated diff body rows. Each hunk uses
the native spacing and optional numbered pill instead of an `@@` title. Empty added/deleted files
still retain their file header and operation. Compose and WebUI consume the same parsed sections;
the browser never reparses patch text. Claude Write/Edit and apply_patch Add File use the same
literal code/diff bodies. Unsupported fields or malformed entries retain the whole original
payload rather than omitting part of a batch.

## Localization

Todo and Subagent tools use explicit built-in kinds and localized action titles, never the unknown-tool
English fallback. Their summaries describe the tool action, not a child's generation state: spawn
starts a child, send queues a message, and wait completes its waiting action without claiming every
child finished. Raw protocol names, keys, arguments and results remain unchanged. Native and WebUI
message cards consume the same app-locale resources; browser chrome follows the [localization gate](operations.md).
Use the [built-in display terminology](interfaces.md#built-in-display-terminology) across surfaces.

Every locale contains the same summary keys and placeholder types. Languages may reorder indexed placeholders. Running text uses `…`. Terminal text has no final period. A change to lifecycle semantics must update every locale and the presentation contract tests in the same change.

See [English capitalization by UI role](operations.md#english-capitalization-by-ui-role) for the mandatory distinction between names, commands, fields and summaries.
