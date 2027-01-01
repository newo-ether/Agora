# Streaming a long native Markdown message

## Behavior

The ordinary answer, Thinking and Compact sheets share the same streaming
renderer. Preserve all source text, exact formula copy including whitespace,
the inline dollar preference, display scrolling, glyph timing, code, GFM tables,
media order, links and late reference definitions. Keep theme, density and
width decisions in Compose. The worker owns text and syntax only. Never cap
the visible answer or replace it with plain text at a length threshold.

## Integration

- Prepare on the existing per-message worker. A text checkpoint is reusable
  only for a verified append in the same math mode. Keep the raw and prepared
  coordinate systems distinct. A multiline opener, source rewrite, code fence
  or media tag that might change earlier interpretation needs the canonical
  cold path for the affected suffix. Preserve whitespace that can still move
  into adjacent inline formula source. Do not implement a second math grammar.
- A changed live suffix may retain the closed syntax trees whose exact prepared
  source still matches. Rebuild affected blocks and their reference definitions.
  Derive image ordinals from a linear prefix sum, invalidating counts when
  the document reference map changes. A formula is never a downloaded image.
- Each pending formula size wakes only readers of its own expression, style,
  color and pixel size. Keep the existing bitmap reuse and completion semantics.
  Read bitmap fade alpha while drawing, without rebuilding text placeholders
  or decoding the original source during each animation frame.
- A parsed result includes its revision and prepared text. Publish only the
  newest revision, including when the last code or formula gesture ends.
  A stale result must not advance glyph ages. No Markdown preparation on
  gesture release. Stop and completion keep the same selection host and tree.

## Regression and measurement

Compare each streaming projection to fresh preparation and a fresh incremental
document at the same input. Check partial delimiters, reference and media
rewrites, replacements, repeated content, stale results and terminal settlement.
Exercise a synthetic bilingual message with thousands of inline and display
formulas. Report JVM preparation and document update separately from device
rasterization and frame timing. Use work and equivalence assertions in tests,
never a wall-clock pass threshold. Follow [shared native behavior](streaming-markdown.md)
for selection, theme, scrolling and release checks.

### Synthetic baseline on 2026-12-30

Run `:app:testFdroidDebugUnitTest --tests '*StreamingMarkdownPreparationTest'`
and inspect the JUnit XML standard output. On the local JDK 21 host the test
started with 224,670 UTF-16 units and 3,600 formulas. Across 11 appends the
median full preparation took 24.319 ms, incremental preparation 0.408 ms and
incremental document update 0.218 ms. Preparation passed 883 units in total
to the span parser after the initial projection. Prefix verification and
building the resulting string still touch the full text. The reference
terminal document took 52.731 ms to build from already prepared text.
These are JVM observations for this fixture. No device frame times were
measured.

A very long single paragraph without a safe newline can still require full
tail preparation and parsing. Code fences, multiline media and unresolved
math openers can also keep a suffix live. Do not infer the same cost for
these inputs or change formula, code or selection semantics to force a split.

### Native composition memory

Keep the same text call when late references turn prose into links. Attach
press animation, pointer handling and layout storage only when annotations or
possible bare paths require hit testing. Reuse each closed block's image map
for both ordinal counting and preloading. Empty maps require no preload job.

Set `AGORA_MARKDOWN_BENCH=1` and run
`:app:testFdroidDebugUnitTest --tests '*MarkdownMemoryBenchTest'` in a fresh
JDK 21 test worker. Use the same fixture in the comparison checkout. The
fixture uses the native renderer with a synthetic lazy list of 2,001 entries,
240 paragraphs (45,730 UTF-16 units), six live additions, settlement, two
round trips to row 1,800 and two owner switches. Minimum row heights keep
asynchronous parsing from changing the scroll target. Inspect the test XML.

For each run sum the stage allocations across JVM threads. Heap observations
sample the worker after GC requests at each checkpoint. The difference between
the first long answer and the final short answer in that worker is a rough
estimate of retained cost. These measurements include the test harness and
exclude native memory and graphics. They cannot establish peak Android heap,
identify a particular field crash or guarantee immunity to memory exhaustion.

| Median of three isolated workers (decimal MB) | d6c45a24c | d6c45a24c with only the renderer patch | f98c39ee9 with the patch |
| --- | ---: | ---: | ---: |
| Cumulative allocations | 239.36 | 203.64 | 203.85 |
| Six appends | 94.08 | 82.32 | 82.28 |
| First scroll round trip | 24.94 | 20.74 | 20.78 |
| First owner switch | 22.09 | 17.94 | 17.93 |
| First long answer minus short answer | 12.19 | 11.27 | 11.51 |
| Maximum sampled absolute heap | 120.46 | 119.55 | 120.75 |
