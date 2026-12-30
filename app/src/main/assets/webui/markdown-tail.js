// A top-level paragraph followed by a real blank line is a restart point.
// Never split a list, quote, fence, reference definition or display-math slot.
// Link definitions and media can retroactively change earlier tokens.
const globalSyntax = /[\r<\u2e00-\u2e7f]|!\[|\]:|&#/;
const marker = "agora-tail-boundary";

export function markdownPlan(previous, text, owner, streaming, renderHtml) {
  const { markdown, math = [], sourceMap = [], citations = [] } = text;
  // A standalone video link may be suppressed by a fence in the prefix.
  // Numeric entities can become math markers after DOM decoding.
  const eligible = markdown.length >= 8192 && !citations.length && !globalSyntax.test(markdown) &&
    !(markdown.includes("/") && /(?:`{3}|~{3})/.test(markdown));
  const changesFence = previous?.streaming !== streaming && /html/i.test(markdown) && /(?:`{3}|~{3})/.test(markdown);
  let prefix = eligible && !changesFence && previous?.owner === owner ? previous.prefix : null;
  if (prefix && (!markdown.startsWith(prefix.source) || !markdown.startsWith("\n\n", prefix.source.length) ||
    !samePrefix(prefix, math, sourceMap))) prefix = null;
  const offset = prefix?.source.length ?? 0;
  const plan = { owner, streaming, offset, skip: prefix?.nodes ?? 0, prefix, eligible };
  plan.inline = eligible && !markdown.includes("\n") ? inlineToken(text) : null;
  if (plan.inline) plan.extension = extendInline(previous, plan.inline, owner);
  if (plan.extension) return plan;
  plan.fragment = renderHtml(markdown.slice(offset), math, sourceMap, citations, streaming, plan);
  if (plan.boundary) {
    const source = markdown.slice(0, offset + plan.boundary);
    let mathCount = 0;
    for (const match of source.matchAll(/\uE000(\d+)\uE001/g)) {
      mathCount = Math.max(mathCount, Number(match[1]) + 1);
    }
    if (mathCount <= math.length) plan.prefix = {
      source, nodes: plan.skip + plan.before,
      math: math.slice(0, mathCount), positions: sourceMap.filter(([index]) => index < source.length),
    };
  }
  return plan;
}

function samePrefix(prefix, math, positions) {
  if (math.length < prefix.math.length || positions.length < prefix.positions.length) return false;
  if (positions[prefix.positions.length]?.[0] < prefix.source.length) return false;
  return prefix.positions.every(([a, b], i) => positions[i][0] === a && positions[i][1] === b) &&
    prefix.math.every((entry, i) => math[i].display === entry.display && math[i].tex === entry.tex);
}

export function markBoundary(plan, tokens, offsets, markdown) {
  if (!plan?.eligible) return;
  let index = 0;
  for (const [i, token] of tokens.entries()) {
    index += token.raw.length;
    if (token.type !== "paragraph" || tokens[i + 1]?.type !== "space") continue;
    const end = offsets[index];
    if (end > 0 && offsets[index - 1] + 1 === end && markdown.startsWith("\n\n", end)) {
      plan.after = token;
      plan.boundary = end;
    }
  }
}

export const boundaryComment = "<!--" + marker + "-->";

export function finishFragment(fragment, plan) {
  if (plan.after) {
    delete plan.after;
    const boundary = Array.from(fragment.childNodes).findIndex(node =>
      node.nodeType === Node.COMMENT_NODE && node.data === marker);
    if (boundary < 0) delete plan.boundary;
    else {
      plan.before = boundary;
      fragment.childNodes[boundary].remove();
    }
  }
  return fragment;
}

// Keep formula identity and browser selection during tail reconciliation.
// Weak keys keep disconnected rows collectible, including after a branch change.
const rendered = new WeakMap();
export function typeset(slot, math) {
  if (!window.katex) return;
  const old = rendered.get(slot);
  if (old && old.tex === math.tex && old.display === math.display && slot.firstChild) return;
  slot.classList.toggle("display", math.display);
  window.katex.render(math.tex, slot, { displayMode: math.display, throwOnError: false });
  rendered.set(slot, math);
}

export function sameMath(existing, incoming) {
  return existing?.nodeType === Node.ELEMENT_NODE && incoming.nodeType === Node.ELEMENT_NODE &&
    existing.matches("[data-math]") && incoming.matches("[data-math]") &&
    existing.dataset.math === incoming.dataset.math;
}

// Stable prefixes may contain hundreds of thousands of KaTeX descendants.
// Limit all post-processing to roots that were actually reconciled.
export function updatedNodes(root, plan, selector) {
  if (plan.extension) return selector === "[data-math]" ? plan.extension.slots : [];
  if (!plan.skip) return root.querySelectorAll(selector);
  const nodes = [];
  for (let node = root.childNodes[plan.skip]; node; node = node.nextSibling) {
    if (node.nodeType !== Node.ELEMENT_NODE) continue;
    if (node.matches(selector)) nodes.push(node);
    for (const child of node.querySelectorAll(selector)) nodes.push(child);
  }
  return nodes;
}

// A growing single paragraph has no safe Markdown restart point. Keep its
// formula slots while updating the source offsets used by search and selection.
export function reconcileMathParent(existing, incoming) {
  if (!existing.querySelector("[data-math]") || existing.hasAttribute("data-math") ||
    incoming.hasAttribute("data-math")) return false;
  if (existing.attributes.length !== incoming.attributes.length) return false;
  const source = existing.hasAttribute("data-source-positions") && incoming.hasAttribute("data-source-positions");
  for (const attr of incoming.attributes) {
    if (source && (attr.name === "data-source-positions" || attr.name === "data-source-raw")) continue;
    if (existing.getAttribute(attr.name) !== attr.value) return false;
  }
  if (source) {
    existing.dataset.sourcePositions = incoming.dataset.sourcePositions;
    existing.dataset.sourceRaw = incoming.dataset.sourceRaw;
  }
  return true;
}

// Long text tokens typically have a source delta only at a math delimiter.
// Use an exact run representation, even across non-monotonic positions.
export function packOffsets(positions) {
  const runs = [];
  for (let i = 0; i < positions.length; i++) {
    if (!i || positions[i] !== positions[i - 1] + 1) runs.push(i, positions[i]);
  }
  return runs.length < positions.length ? "r" + runs.join(",") : positions.join(",");
}

const offsetsByToken = new WeakMap();
export function unpackOffsets(token) {
  const data = token.dataset.sourcePositions;
  const length = token.dataset.sourceRaw.length;
  const cached = offsetsByToken.get(token);
  if (cached?.data === data && cached.length === length) return cached.positions;
  if (!data.startsWith("r")) return data.split(",").map(Number);
  const runs = data.slice(1).split(",").map(Number);
  const positions = new Array(length);
  let run = 0;
  for (let i = 0; i < length; i++) {
    if (runs[run + 2] === i) run += 2;
    positions[i] = runs[run + 1] + i - runs[run];
  }
  offsetsByToken.set(token, { data, length, positions });
  return positions;
}

// Preserve a single, already parsed text token when the only change is a
// literal suffix. Anything that can introduce Markdown syntax, display math
// or an autolink goes back through the normal lexer. No raw HTML is appended.
function inlineToken(text) {
  if (text.markdown.length < 8192 || !text.math?.length || text.citations?.length ||
      text.math.some(m => m.display) || /[^\p{L}\p{M}\p{N} .,;=，。！？、（）()：\uE000\uE001]/u.test(text.markdown) ||
      /www\./i.test(text.markdown)) return null;
  let offset = 0;
  for (const slot of text.markdown.matchAll(/\uE000(\d+)\uE001/g)) {
    if (!text.math[Number(slot[1])] || /[\uE000\uE001]/.test(text.markdown.slice(offset, slot.index))) return null;
    offset = slot.index + slot[0].length;
  }
  if (!offset || /[\uE000\uE001]/.test(text.markdown.slice(offset))) return null;
  return { source: text.markdown, math: text.math, positions: (text.sourceMap ?? []).filter(([index]) => index < text.markdown.length) };
}

function extendInline(previous, inline, owner) {
  const prior = previous?.inline;
  if (!prior?.span || previous.owner !== owner || !inline.source.startsWith(prior.source) ||
      !samePrefix(prior, inline.math, inline.positions)) return null;
  const span = prior.span;
  const from = prior.source.length;
  if (from === inline.source.length || span.dataset.sourceRaw !== prior.source) return null;
  const positions = unpackOffsets(span).slice();
  let next = prior.positions.length;
  let delta = next ? prior.positions[next - 1][1] - prior.positions[next - 1][0] : 0;
  for (let i = from; i < inline.source.length; i++) {
    while (inline.positions[next]?.[0] <= i) {
      delta = inline.positions[next][1] - inline.positions[next][0];
      next++;
    }
    positions.push(i + delta);
  }
  inline.span = span;
  return { from, positions: packOffsets(positions), slots: [] };
}

export function applyInline({ inline, extension }) {
  const { span, source } = inline;
  let cursor = extension.from;
  function append(end) {
    if (end <= cursor) return;
    let text = span.lastElementChild;
    if (!text?.hasAttribute("data-source-text-start")) {
      text = document.createElement("span");
      text.dataset.sourceTextStart = String(cursor);
      span.append(text);
    }
    const suffix = source.slice(cursor, end);
    if (text.lastChild) text.lastChild.appendData(suffix);
    else text.textContent = suffix;
  }
  for (const match of source.slice(cursor).matchAll(/\uE000(\d+)\uE001/g)) {
    append(extension.from + match.index);
    const slot = document.createElement("span");
    slot.className = "math";
    slot.dataset.math = match[1];
    span.append(slot);
    extension.slots.push(slot);
    cursor = extension.from + match.index + match[0].length;
  }
  append(source.length);
  span.dataset.sourceRaw = source;
  span.dataset.sourcePositions = extension.positions;
}

export function rememberInline(root, plan) {
  if (!plan.inline || plan.extension) return;
  const span = root.querySelector(":scope > p:only-of-type > span:only-child");
  if (span?.dataset.sourceRaw === plan.inline.source && span.querySelector("[data-math]")) {
    plan.inline.span = span;
  }
}
