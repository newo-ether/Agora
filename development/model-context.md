# Context windows by model

Each conversation may specify a token budget. The selected model supplies the default
when the conversation has no explicit value. The same rule applies to a New Chat draft,
an existing chat, a subagent running its own model and the browser composer.

## Resolution

1. An explicit **conversation** window wins, whether smaller or larger than the model
   default. The existing slider presets and legacy message-count migration still apply
   to this field. Reset removes the override.
2. A manual **model** value uses the exact stored Provider ID and raw model ID. Renaming
   an alias, changing display options or configuring another Provider with the same model
   name cannot change this entry.
3. The **offline catalog** matches the API model name after the usual model parsing,
   independent of the display alias. Prefer a Provider-specific entry, then the full
   routed ID. For each candidate try its complete variant before removing the same
   `:free` or `:batch` suffix as alias inference. Finally try the path tail. This is
   exact, case-insensitive lookup. An unrecognized model sharing a name prefix has
   no inferred budget.
4. If no match exists, use the **current global** Context setting. The app does not
   copy the global value or automatic result into saved model or conversation settings.

Embedded Local models keep their existing device-level `nCtx` setting. Local dispatch
also respects the configured physical runner limit. A remote service can enforce its
own maximum independently of the history budget the user requests.

## Editing and persistence

Settings → Models offers a Default Context Window field below the display controls
in both the fetched-model and custom-model dialogs. The hint identifies the detected
window or the global fallback. Enter a whole number of tokens from 128 to 100,000,000.
Pasted K and M suffixes use 1,024 and 1,048,576 tokens. The lower bound keeps these
values distinct from the legacy 1–100 message-count representation.

Only Save commits the draft. Cancel, Back and outside dismissal discard it. Clearing
a saved value restores automatic lookup. An untouched field preserves a concurrent
edit. The alias, display preference and context entry share a DataStore transaction.
A custom-model rename moves the value, deletion removes it, and custom-Provider
identity migration remaps it together with the other model preferences. See
[settings archives](import-export.md) for merge and replacement behavior.

The request builder holds a missing conversation override open until the actual model
is known. A separate summarization model resolves its own default. An explicit chat
override applies to both. A generation that already has an admission snapshot keeps
that snapshot. The preview, rollout, next generation, browser defaults and automatic
compaction use the resolved budget without rounding it to a slider preset.

## Updating the bundled catalog

The app reads small indexed UTF-8 files from `agora/context` in its Java resources.
Lookup loads only the Provider table and required ID groups. No network request or
API credential is involved. Source URLs and SHA-256 digests are in `sources.txt`,
with license notices alongside the data.

- [Models.dev](https://github.com/anomalyco/models.dev) contributes text chat context
  lengths. Prefer publisher records for bare model IDs. Preserve differing limits
  from supported Provider routes.
- [OpenRouter](https://openrouter.ai/docs/guides/overview/models) supplies the
  qualified route and variant lengths.
- [LiteLLM](https://github.com/BerriAI/litellm/blob/main/model_prices_and_context_window.json)
  fills historical gaps using the chat or Responses input limit. Never substitute
  output-only or ambiguous token fields.

Where independent routes disagree and no stronger source exists, the most common
value wins and ties use the smaller value. Generic path components such as `fast`
do not establish a bare model identity. Paths, variants and Provider overrides are
separate lookup keys. Catalog coverage changes over time and cannot express every
private deployment or account entitlement.

Use a fresh local directory outside the tracked tree for raw snapshots. The first
command refreshes the generated files. The second reproduces them from that cached
input without network access or writes.

```sh
python scripts/model_context.py .harness/context-snapshot --download
python scripts/model_context.py .harness/context-snapshot --check
python -B -m unittest discover -s scripts -p test_model_context.py
```

Review the changes, particularly newly ambiguous IDs and any Provider exceptions.
Keep `bucket` in the generator and `ModelContextDefaults` in sync. The JVM catalog
test reads every shipped row through the actual runtime resolver. The admission,
archive, settings-store, WebUI and Compose tests cover precedence, editing, reset,
renames, variant matching and exact values outside the slider presets.
