# Long browser agent traces

## Contract

Android owns the single WebUI asset tree. Both hosts must load the identical
modules and styles. Keep item order, detail indices, source content, actions,
keyboard focus, scroll position, expansion, reduced motion and live updates.
The summary view may skip a render only when every observable field is equal.
The detail page always reads the latest full projection, including a replacement
body whose summary stayed identical. No sampling, truncation of history or
off-screen row eviction. An inactive sheet must not intercept gestures.

## Measurement

Use synthetic projections only. Measure the same device, foreground browser,
viewport, production components and styles. Use 60, 360 and 900 mixed tool and
thought entries. Reparse a fresh streaming projection and append to its tail
30 times. Report initial mount, median and p95 synchronous render including a
forced layout read, animation frame intervals, long tasks, DOM count and tail
correctness separately. Discard hidden or incomplete runs. Inspect the Todo
modal geometry and hit testing in the real tools row. Browser rendering and
server-side construction, network transfer and end-to-end latency are separate
measurements. No user conversation, pairing or credential is needed.

## Long formulas and traces

Serve only the synthetic fixture and the WebUI files from Android's
`app/src/test/webui/long-trace.fixture.html` and `app/src/main/assets/webui/`,
preserving their relative paths. Never serve a checkout root. Use
`?mode=trace`, `?mode=math-live`, `?mode=math-reduced`,
`?mode=math-both-extreme` and `?mode=math-dense` separately. Keep the tab
visible. The textarea contains JSON lines for each sample. Use the same
fixture, browser, motion setting and sizes when comparing revisions.

- `trace-rows.js` groups 24 visible entries per slice. Keep projection
  comparisons separate from the current payload used to open a detail.
- `markdown-tail.js` retains a validated top-level paragraph prefix.
  Invalidate on owner changes, edits, global syntax and changed formula or
  source offsets. Reconcile unchanged math nodes without replacing the KaTeX
  subtree. Single paragraphs use a stricter literal inline append path.
- Long answers (8,192 or more characters) avoid per-glyph work on the full
  prefix. Keep content, selection offsets, formula copy, links and reduced
  motion intact. Use `trace-rendering.browser.mjs` to compare streamed and
  cold output, including fences, HTML completion and numeric entities.

### Device observations on 2026-12-30

OnePlus 13T, Chrome 159, 408 × 742 CSS pixels. Times in milliseconds are
synchronous render and layout, excluding JSON decoding. Each comparison uses
a foreground synthetic page with production assets. These are individual
samples. Run the same scenarios again before adopting a timing threshold.

| Input | Original median / p95 | Optimized median / p95 | Notes |
| --- | ---: | ---: | --- |
| 900 expanded trace items | 68.3 / 72.6 | 2.3 / 2.6 | 30 updates, long tasks 30 to 0 |
| 3,000 expanded items | — | 8.0 / 9.0 | 13 long tasks, median frame interval 49.8 |
| 46,168 characters, 360 formulas | 972.8 / 2407.2 | 4.0 / 10.6 | Live motion, intermediate optimized run |
| 217,006 characters, 1,680 formulas | 1157.9 / 1311.2 | 14.3 / 18.8 | Reduced motion, intermediate optimized run |
| 518,400 characters, 4,000 formulas, 1,200 trace rows | — | 18.2 / 38.2 | 5 updates, first mount 3518.9 |
| 128,649 characters, 1,000 inline formulas in one paragraph | — | 111.9 / 129.1 | 10 updates, first mount 882.6 |

The largest mixed run mounted 364,894 descendants. Each append typeset one
new formula. The final count was 4,005 with no formula errors. Median frame
interval was 82.7 ms with five long tasks. Another run had a 499.7 ms tail
sample. Cold mount, a single dense paragraph and browser frame work remain
expensive. Smooth scrolling at a fixed frame rate is not an acceptance result.

The Todo dialog opened in the top layer on this phone with a height of 334
CSS pixels and passed hit testing. The reported thin strip was not reproduced.
Suppress the scroll-edge mask while a detail dialog is open. Recheck opening,
dismissal and the restored mask whenever changing scrolling or dialog layout.
