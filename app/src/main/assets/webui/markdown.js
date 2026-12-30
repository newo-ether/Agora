// Assistant Markdown, laid out like the app's MessageItemMarkdown on the mikepenz renderer. The
// phone already split math out with the app's own parser: a formula is "\uE000<index>\uE001" in
// the text and its TeX is in `math`. Raw HTML stays literal text, as in the app, and KaTeX builds
// its DOM directly so the page needs no inline style attributes.
import { applyInline, rememberInline, boundaryComment, finishFragment, markdownPlan, markBoundary, packOffsets, unpackOffsets, reconcileMathParent, sameMath, typeset, updatedNodes } from "./markdown-tail.js";
import { useLayoutEffect, useMemo, useRef, useState } from "./vendor/preact-hooks.mjs";
import { Marked, Renderer } from "./vendor/marked.esm.js";
import { html } from "./html.js";
import { t } from "./i18n.js";
import { ICON_CONTENT_COPY } from "./icons.js";
import { htmlPreviewFence } from "./html-preview-fence.js";
import { mountHtmlPreview } from "./html-preview.js";
import { mountMarkdownImage } from "./markdown-images.js";
import { mountMarkdownVideo } from "./markdown-videos.js";
import { driveMediaPath, embedVideos, linkBarePaths, linkedMediaType, localMediaPath, openLinkedMedia } from "./markdown-links.js";

const escapeHtml = (text) =>
  text.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

// Keep occurrence admission aligned with markdownImageSnapshotKey / parseShellMediaLink.
const VIDEO_EXTENSIONS = new Set(["mp4", "m4v", "webm", "mov", "mkv", "avi", "3gp", "ogv"]);
const AUDIO_EXTENSIONS = new Set(["mp3", "wav", "ogg", "oga", "opus", "m4a", "aac", "flac", "amr"]);
const HTML_EXTENSIONS = new Set(["html", "htm"]);

function mediaExtension(raw) {
  const name = raw.split("?")[0].split("#")[0].toLowerCase();
  const dot = name.lastIndexOf(".");
  return dot < 0 ? "" : name.slice(dot + 1);
}

// Native renders these as player cards and excludes them from the image occurrence set.
function isMarkdownMedia(link, extensions) {
  const raw = link.trim().replace(/^<([\s\S]*)>$/, "$1");
  const local = !!localMediaPath(raw) || (extensions === VIDEO_EXTENSIONS && driveMediaPath(raw));
  if (!(/^shell:\/\//i.test(raw) || /^https?:\/\//i.test(raw) || local)) return false;
  return extensions.has(mediaExtension(raw));
}

function isMarkdownVideo(link) {
  return isMarkdownMedia(link, VIDEO_EXTENSIONS);
}

function isMarkdownAudio(link) {
  return isMarkdownMedia(link, AUDIO_EXTENSIONS);
}

function isMarkdownHtmlFile(link) {
  const raw = link.trim().replace(/^<([\s\S]*)>$/, "$1");
  const local = !!localMediaPath(raw);
  if (!(/^shell:\/\//i.test(raw) || local)) return false;
  return HTML_EXTENSIONS.has(mediaExtension(raw));
}

/** Same-origin card target: the phone streams readable roots and Conch videos through its server. */
function videoCardTarget(href) {
  const raw = href.trim().replace(/^<([\s\S]*)>$/, "$1");
  return isMarkdownVideo(raw) && !/^https?:\/\//i.test(raw) ? raw : null;
}

function supportsImageSnapshot(link) {
  const raw = link.trim().replace(/^<([\s\S]*)>$/, "$1");
  if (isMarkdownVideo(raw) || isMarkdownAudio(raw) || isMarkdownHtmlFile(raw)) return false;
  if (/^https?:\/\/[^\s/?#]+(?:[/?#][^\s]*)?$/i.test(raw)) return true;
  // Readable roots and `file:` URLs over them stream through the phone, never the browser.
  if (localMediaPath(raw) || driveMediaPath(raw)) return true;
  if (!/^shell:\/\//i.test(raw)) return false;
  const rest = raw.slice("shell://".length), slash = rest.indexOf("/");
  if (slash <= 0) return false;
  try {
    const decode = value => value.includes("%") ? decodeURIComponent(value) : value;
    return !!decode(rest.slice(0, slash)).trim() &&
      !!decode(rest.slice(slash + 1)).trim() && !decode(rest.slice(slash + 1)).includes("\u0000");
  } catch { return false; }
}

const SAFE_LINK = /^(https?:|mailto:)/i;
// Sentence marks that end prose, ASCII and full-width. Kept out of a bare URL, as on the phone.
const LINK_TAIL_PUNCTUATION = ".,:;!?\"'`…。，、；：！？》」』】”’";
// Closing brackets belong to the URL only while the URL keeps their opener.
const LINK_BRACKET_PAIRS = new Map([
  [")", "("], ["]", "["], ["}", "{"], ["）", "（"], ["】", "【"], ["》", "《"], ["」", "「"], ["』", "『"],
]);

// Punctuation that never belongs to a bare URL (isUrlStopCharacter on the phone): general
// punctuation such as dashes and curly quotes, CJK punctuation and full-width ASCII punctuation.
const URL_STOP = /[\s\u2010-\u2027\u2030-\u205e\u3000-\u303f\uff01-\uff0f\uff1a-\uff20\uff3b-\uff40\uff5b-\uff65]/;

/**
 * End of a bare URL: it stops at the first URL_STOP mark (prose often continues with no space after
 * ， or ）), then before trailing punctuation; balanced brackets stay inside.
 */
function trimLinkTail(href) {
  const stop = href.search(URL_STOP);
  const url = stop < 0 ? href : href.slice(0, stop);
  let end = url.length;
  while (end > 0) {
    const last = url[end - 1];
    const opener = LINK_BRACKET_PAIRS.get(last);
    if (opener) {
      let closers = 0, openers = 0;
      for (let index = 0; index < end; index++) {
        if (url[index] === last) closers++;
        else if (url[index] === opener) openers++;
      }
      if (closers <= openers) return url.slice(0, end);
      end--;
    } else if (LINK_TAIL_PUNCTUATION.includes(last)) {
      end--;
    } else {
      return url.slice(0, end);
    }
  }
  return url.slice(0, end);
}

/**
 * marked's GFM autolink stops at whitespace and backpedals only ASCII punctuation, so a closing
 * full-width bracket or sentence mark typed right after a bare URL lands inside both the anchor
 * and its href. Move that tail back out as plain text, matching the phone's link range.
 */
function trimAutolinkTails(node) {
  if (Array.isArray(node)) {
    node.forEach(trimAutolinkTails);
    return;
  }
  if (!node || typeof node !== "object") return;
  if (node.type === "link" && node.autolink) {
    const trimmed = trimLinkTail(node.href);
    if (trimmed !== node.href) {
      const tail = node.href.slice(trimmed.length);
      node.linkTail = tail;
      node.href = trimmed;
      // A `www.` autolink's label omits the scheme its href carries, so drop the same tail from
      // the label instead of copying the href.
      const label = (node.text ?? "").endsWith(tail)
        ? node.text.slice(0, -tail.length)
        : (node.text ?? "");
      node.text = label;
      const child = node.tokens?.[0];
      if (child) child.text = label;
    }
  }
  for (const key of ["tokens", "items", "rows", "header"]) {
    if (node[key]) trimAutolinkTails(node[key]);
  }
}

// Keep marked's pairing, escapes and link/code grammar. CJK prose often touches a
// quoted phrase, inline code or a link on either side of its emphasis markers.
const CJK_PUNCTUATION = /[\p{P}\p{S}]/u;
const CJK_LETTER = /(?=\p{L})[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Hangul}]/u;
const CJK_EMPHASIS_RUN = /(?<=(.))(\*+|_+)(?=(.))/gu;
const CJK_EMPHASIS_SENTINELS = Array.from({ length: 128 }, (_, i) => String.fromCharCode(0x2e00 + i))
  .filter(char => /\p{P}/u.test(char));

/** Treat only the adjacent CJK letter as punctuation during lexing. Equal UTF-16
 * lengths preserve source offsets, even for supplementary Han characters. */
function cjkEmphasisSource(text) {
  const changes = new Map();
  for (const match of text.matchAll(CJK_EMPHASIS_RUN)) {
    const [, left, run, right] = match;
    if (left === run[0] || right === run[0] || left === "\\") continue;
    if (CJK_LETTER.test(left) && CJK_PUNCTUATION.test(right)) {
      changes.set(match.index - left.length, left);
    }
    if (CJK_LETTER.test(right) && CJK_PUNCTUATION.test(left)) {
      changes.set(match.index + run.length, right);
    }
  }
  if (!changes.size) return { text, restore: null };
  const available = CJK_EMPHASIS_SENTINELS.filter(mark => !text.includes(mark));
  const marks = new Map(), restore = new Map();
  let cursor = 0, patched = "";
  for (const [index, letter] of changes) {
    if (!marks.has(letter)) {
      const mark = available.pop();
      if (!mark) continue;
      const replacement = mark.repeat(letter.length);
      marks.set(letter, replacement);
      restore.set(replacement, letter);
    }
    patched += text.slice(cursor, index) + marks.get(letter);
    cursor = index + letter.length;
  }
  return { text: patched + text.slice(cursor), restore };
}

function restoreCjkEmphasis(rendered, restore) {
  if (!restore?.size) return rendered;
  return rendered.replace(new RegExp([...restore.keys()].join("|"), "g"), mark => restore.get(mark));
}

// Nested lists indent 8 dp per level; style.css has one rule per level up to this depth.
const MAX_LIST_DEPTH = 6;
let listDepth = 0;

const marked = new Marked({ gfm: true });
const sourceAttributes = token => `data-source-positions="${token.sourcePositions?.length >= 256 && token.sourcePositions.length === token.raw.length ? packOffsets(token.sourcePositions) : token.sourcePositions?.join(",") ?? ""}" data-source-raw="${escapeHtml(token.raw)}"`;
marked.use({
  renderer: {
    text(token) {
      if (token.tokens) return this.parser.parseInline(token.tokens);
      const body = token.escaped ? Renderer.prototype.text.call(this, token) : linkBarePaths(token.text);
      return `<span ${sourceAttributes(token)}>${body}</span>`;
    },
    codespan(token) {
      return `<code ${sourceAttributes(token)}>${escapeHtml(token.text)}</code>`;
    },
    html: token => `<span ${sourceAttributes(token)} data-source-literal="true">${escapeHtml(token.text)}</span>`,
    link({ href, title, tokens, linkTail }) {
      const label = this.parser.parseInline(tokens);
      const tail = linkTail ? escapeHtml(linkTail) : "";
      if (!SAFE_LINK.test(href)) {
        // A local image or video opens in the media viewer, as MarkdownLinkOpener does on the phone.
        return linkedMediaType(href)
          ? `<a href="#" class="markdown-file-link" data-media-link="${escapeHtml(href)}">${label}</a>${tail}`
          : label + tail;
      }
      const titleAttr = title ? ` title="${escapeHtml(title)}"` : "";
      return `<a href="${escapeHtml(href)}"${titleAttr} target="_blank" rel="noopener noreferrer">${label}</a>${tail}`;
    },
    image(token) {
      const card = videoCardTarget(token.href);
      if (card) {
        const label = token.text || card.split("/").pop();
        return `<span class="markdown-video-slot" data-shell-video="${escapeHtml(card)}" data-video-label="${escapeHtml(label)}"></span>`;
      }
      if (isMarkdownVideo(token.href)) {
        const label = escapeHtml(token.text || token.href);
        return `<a class="markdown-video-link" href="${escapeHtml(token.href)}" target="_blank" rel="noreferrer">▶ ${label}</a>`;
      }
      if (!supportsImageSnapshot(token.href)) return Renderer.prototype.image.call(this, token);
      return `<span class="markdown-image-slot" data-shell-image="${escapeHtml(token.href)}" data-image-ordinal="${token.imageOrdinal}" data-image-label="${escapeHtml(token.text || "")}"></span>`;
    },
    // The list marker owns the task state, including when marked nests the checkbox in a paragraph.
    checkbox() { return ""; },
    list(token) {
      const depth = Math.min(listDepth, MAX_LIST_DEPTH);
      listDepth += 1;
      const items = token.items.map((item, index) => {
        const marker = item.task
          ? `<input type="checkbox" disabled${item.checked ? " checked" : ""}>`
          : token.ordered ? `${token.start + index}. ` : "• ";
        return `<li><span class="md-marker">${marker}</span>` +
          `<div class="md-item">${this.parser.parse(item.tokens)}</div></li>`;
      }).join("");
      listDepth -= 1;
      const tag = token.ordered ? "ol" : "ul";
      return `<${tag} class="md-list" data-depth="${depth}">${items}</${tag}>`;
    },
    // ChatCodeBlockHeader: the language (or CODE) and Copy, then the code body.
    code(token) {
      const { text, lang, raw } = token;
      const language = (lang ?? "").trim().split(/\s+/)[0];
      const label = `<span class="code-language">${escapeHtml(language ? language.toUpperCase() : "CODE")}</span>`;
      const preview = htmlPreviewFence(token, !!token.previewStreaming);
      const previewAttributes = preview ? ` data-html-language="${preview.language}" data-html-source="${escapeHtml(JSON.stringify(preview.source))}"` : "";
      return `<div class="code-block"${previewAttributes}><div class="code-header">${label}` +
        `<button class="code-copy" type="button" aria-label="${escapeHtml(t.copy)}"></button></div>` +
        `<pre><code ${sourceAttributes(token)} data-source-content-start="${/^\s*(```|~~~)/.test(raw) ? raw.indexOf("\n") + 1 : 0}">${escapeHtml(text)}</code></pre></div>`;
    },
  },
});

const MATH_SLOT = /\uE000(\d+)\uE001/g;
const SPACER = '<div class="md-spacer"></div>';
const lineBreaks = (text) => text.split("\n").length - 1;

/**
 * The app puts one block spacer before every top-level node, and each line break between blocks
 * is a node of its own, so a blank line between two paragraphs is three spacers. Display math
 * is its own paragraph with a blank line on each side, as latexToMarkdown writes it.
 */
function renderHtml(markdown, math, sourceMap = [], citations = [], streaming = false, plan = null) {
  const positions = [], offsets = [];
  const offset = plan?.offset ?? 0;
  let source = "", boundary = 0, delta = 0;
  // Video lines and <video> tags become card nodes; positions keep pointing at the original text.
  const embedded = embedVideos(markdown);
  const input = embedded?.text ?? markdown;
  const originOf = at => offset + (embedded ? embedded.origin[at] : at);
  const track = plan?.eligible && !embedded;
  const record = (at, position) => {
    positions.push(position);
    if (track) offsets.push(at);
  };
  for (let at = 0; at < input.length; at++) {
    let index = originOf(at);
    while (sourceMap[boundary]?.[0] <= index) {
      delta = sourceMap[boundary][1] - sourceMap[boundary][0];
      boundary++;
    }
    const slot = input[at] === "\uE000" && input.slice(at).match(/^\uE000(\d+)\uE001/);
    const display = slot && math?.[slot[1]]?.display;
    if (display) { source += "\n\n"; record(at, index + delta); record(at, index + delta); }
    source += input[at];
    record(at, index + delta);
    if (display) {
      for (let part = 1; part < slot[0].length; part++) {
        at++;
        index = originOf(at);
        while (sourceMap[boundary]?.[0] <= index) {
          delta = sourceMap[boundary][1] - sourceMap[boundary][0];
          boundary++;
        }
        source += input[at];
        record(at, index + delta);
      }
      source += "\n\n"; record(at, index + delta); record(at, index + delta);
    }
  }
  // Marked normalizes line endings. Keep the exact fragment for every parser character so
  // preview copy/export retains CRLF and CR without changing the canonical source positions.
  const fragments = [], normalizedPositions = [];
  let normalized = "";
  for (let index = 0; index < source.length; index++) {
    const start = index;
    const newline = source[index] === "\r";
    if (newline && source[index + 1] === "\n") index++;
    normalized += newline ? "\n" : source[index];
    fragments.push(source.slice(start, index + 1));
    normalizedPositions.push(positions[start]);
  }
  const cjk = cjkEmphasisSource(normalized);
  const tokens = marked.lexer(cjk.text);
  trimAutolinkTails(tokens);
  if (track && !cjk.restore && tokens.map(token => token.raw).join("") === normalized) markBoundary(plan, tokens, offsets, markdown);
  let imageOrdinal = 0;
  function locate(tokens, raw, positions, fragments) {
    let cursor = 0;
    for (const token of tokens) {
      const exact = raw.indexOf(token.raw, cursor);
      const selected = [], selectedFragments = [];
      for (let index = 0; index < token.raw.length; index++) {
        const found = exact >= 0 ? exact + index : raw.indexOf(token.raw[index], cursor);
        if (found < 0) break;
        selected.push(positions[found]);
        selectedFragments.push(fragments[found]);
        cursor = found + 1;
      }
      token.sourcePositions = selected;
      if (token.type === "image" && supportsImageSnapshot(token.href)) token.imageOrdinal = imageOrdinal++;
      token.previewFragments = selectedFragments;
      token.previewStreaming = streaming;
      token.previewLineComplete = raw[cursor] === "\n";
      locate(token.tokens || token.items || [], token.raw, selected, selectedFragments);
      if (token.header) {
        locate([...token.header, ...token.rows.flat()].flatMap(cell => cell.tokens), token.raw, selected, selectedFragments);
      }
    }
  }
  locate(tokens, cjk.text, normalizedPositions, fragments);
  let out = "";
  let breaks = 0;
  for (const token of tokens) {
    if (token.type === "space") {
      breaks += lineBreaks(token.raw);
      continue;
    }
    listDepth = 0;
    out += SPACER.repeat(breaks + 1) + marked.parser(Object.assign([token], { links: tokens.links }));
    if (plan?.after === token) out += boundaryComment;
    breaks = token.raw.length - token.raw.replace(/\n+$/, "").length;
  }
  out += SPACER.repeat(breaks);
  // Expand only text nodes: source attributes must retain the original token verbatim.
  const template = document.createElement("template");
  template.innerHTML = restoreCjkEmphasis(out, cjk.restore);
  const walker = document.createTreeWalker(template.content, NodeFilter.SHOW_TEXT);
  const nodes = [];
  while (walker.nextNode()) nodes.push(walker.currentNode);
  const citationByToken = new Map(citations.map(marker => [marker.token, marker]));
  for (const node of nodes) {
    if (node.parentElement?.closest("code,pre")) continue;
    const matches = [...node.data.matchAll(MATH_SLOT)].filter(match => math?.[Number(match[1])]);
    for (let index = 0; index < node.data.length; index++) {
      const citation = citationByToken.get(node.data[index]);
      if (citation) matches.push({ index, 0: citation.token, citation });
    }
    matches.sort((a, b) => a.index - b.index);
    if (!matches.length) continue;
    const fragment = document.createDocumentFragment();
    let cursor = 0;
    const appendText = end => {
      if (end <= cursor) return;
      const span = document.createElement("span");
      span.dataset.sourceTextStart = String(cursor);
      span.textContent = node.data.slice(cursor, end);
      fragment.append(span);
    };
    for (const match of matches) {
      appendText(match.index);
      const slot = document.createElement(match.citation ? "button" : "span");
      if (match.citation) {
        const marker = match.citation;
        slot.className = "citation-inline";
        slot.type = "button";
        slot.dataset.citationToken = marker.token;
        slot.setAttribute("aria-label", marker.accessibilityLabel || (marker.sources.length > 1 ? `${marker.label} +${marker.sources.length - 1}` : marker.sources[0].title));
        const alternate = document.createElement("span");
        alternate.className = "citation-alternate";
        alternate.textContent = `[${marker.label}${marker.sources.length > 1 ? ` +${marker.sources.length - 1}` : ""}]`;
        slot.append(alternate);
        const label = document.createElement("span"); label.className = "citation-primary"; label.textContent = marker.label; slot.append(label);
        if (marker.sources.length > 1) {
          const suffix = document.createElement("span"); suffix.className = "citation-suffix";
          suffix.textContent = `+${marker.sources.length - 1}`; slot.append(suffix);
        }
      } else {
        slot.className = "math";
        slot.dataset.math = match[1];
      }
      fragment.append(slot);
      cursor = match.index + match[0].length;
    }
    appendText(node.data.length);
    node.replaceWith(fragment);
  }
  return plan ? finishFragment(template.content, plan) : template.innerHTML;
}

const copyIcon = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${ICON_CONTENT_COPY}"/></svg>`;
let fadeIdentity = 0;

// The same source offsets own search and fade. Visible ordinals change when a
// Markdown delimiter or partial closing fence becomes syntax on the next update.
function glyphSourceOffsets(node, token) {
  const offsets = [];
  const raw = token?.dataset.sourceRaw ?? node.textContent;
  const plainStart = Number(node.parentElement.closest("[data-source-start]")?.dataset.sourceStart ?? 0);
  const positions = token ? unpackOffsets(token) :
    Array.from({ length: raw.length }, (_, index) => plainStart + index);
  const value = node.textContent;
  const contentStart = Number(token?.dataset.sourceContentStart ?? 0);
  if (value.length && raw.startsWith(value, contentStart) && !node.parentElement.closest("[data-source-text-start]")) {
    return positions.slice(contentStart, contentStart + value.length);
  }
  const fragmentStart = node.parentElement.dataset.sourceTextStart;
  if (fragmentStart != null && raw.length > 255 && !/[&\\]/.test(raw) && raw.startsWith(value, Number(fragmentStart))) {
    return positions.slice(Number(fragmentStart), Number(fragmentStart) + value.length);
  }
  const inlineCode = token?.tagName === "CODE" && !token.hasAttribute("data-source-content-start");
  const escapedText = token && token.tagName !== "CODE" && !token.hasAttribute("data-source-literal");
  let decoded = "", decodedPositions = [], cursor = contentStart;
  for (let index = cursor; index < raw.length; index++) {
    const entity = escapedText && raw[index] === "&" && raw.slice(index).match(/^&(?:#\d+|#x[\da-f]+|[a-z]+);/i);
    if (entity) {
      const span = document.createElement("span");
      span.innerHTML = entity[0];
      decoded += span.textContent;
      decodedPositions.push(...Array(span.textContent.length).fill(positions[index]));
      index += entity[0].length - 1;
    } else if (escapedText && raw[index] === "\\" && /[!"#$%&'()*+,\-./:;<=>?@[\]\\^_`{|}~]/.test(raw[index + 1] ?? "")) {
      continue;
    } else {
      // Only parsed inline code replaces line breaks; plain user text and literal HTML stay raw.
      decoded += inlineCode && raw[index] === "\n" ? " " : raw[index];
      decodedPositions.push(positions[index]);
    }
  }
  cursor = Number(node.parentElement.closest("[data-source-text-start]")?.dataset.sourceTextStart ?? 0);
  for (let index = 0; index < value.length; index++) {
    const found = decoded.indexOf(value[index], cursor);
    if (found < 0) break;
    cursor = found + 1;
    offsets.push(decodedPositions[found]);
  }
  return offsets;
}

/** Draw-only alpha preserves the text nodes, shaping, wrapping, selection and search geometry. */
export function fadeStreamingText(element, streaming, reduceMotion, timeline, sourceStart = 0, variant = "answer", tailCodePoints = null, spatialBands = 0, initialAlpha = 0) {
  if (!element || reduceMotion || (tailCodePoints != null && !streaming)) return;
  const published = performance.now();
  const groups = new Map();
  if (!streaming && !timeline.size) return;
  const count = tailCodePoints == null ? 0 : [...element.textContent].length;
  const fadedCount = tailCodePoints == null ? count : Math.min(count, tailCodePoints);
  const prefix = count - fadedCount;
  const bands = Math.min(spatialBands, fadedCount);
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
    acceptNode: node => node.nodeType === Node.TEXT_NODE ? NodeFilter.FILTER_ACCEPT :
      node.matches(".code-header,.md-marker,.math,.citation-inline") ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP,
  });
  let index = sourceStart;
  while (walker.nextNode()) {
    const node = walker.currentNode;
    const token = node.parentElement.closest("[data-source-positions]");
    const offsets = token && glyphSourceOffsets(node, token);
    let offset = 0, color;
    for (const glyph of node.textContent) {
      const position = offsets?.[offset];
      const key = Number.isFinite(position)
        ? `${variant}:source:${sourceStart + position}`
        : `${variant}:${index}`;
      index++;
      let birth = timeline.get(key);
      if (birth == null && streaming) { birth = published; timeline.set(key, birth); }
      const suffix = index - sourceStart - 1 - prefix;
      const spatial = bands > 0 ? 1 - (Math.floor(suffix * bands / fadedCount) + 1) / bands * (1 - initialAlpha) : initialAlpha;
      if (birth != null && suffix >= 0 && published - birth < 500) {
        color ??= getComputedStyle(node.parentElement).color;
        const groupKey = `${birth}:${color}:${spatial}`;
        let group = groups.get(groupKey);
        if (!group) { group = { birth, color, spatial, ranges: [] }; groups.set(groupKey, group); }
        const last = group.ranges.at(-1);
        if (last?.node === node && last.end === offset) last.end += glyph.length;
        else group.ranges.push({ node, start: offset, end: offset + glyph.length });
      }
      offset += glyph.length;
    }
  }
  if (!groups.size) return;
  const sheet = new CSSStyleSheet();
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
  const owned = [...groups.values()].map(group => {
    const name = `agora-stream-${++fadeIdentity}`;
    const highlight = new Highlight();
    for (const { node, start, end } of group.ranges) {
      const range = new Range();
      range.setStart(node, start);
      range.setEnd(node, end);
      highlight.add(range);
    }
    CSS.highlights.set(name, highlight);
    const rule = sheet.cssRules[sheet.insertRule(`::highlight(${name}) { color: transparent; }`)];
    return { ...group, name, rule };
  });
  let frame = 0;
  const paint = () => {
    const now = performance.now();
    let active = false;
    for (const group of owned) {
      const alpha = Math.min(1, Math.max(0, group.spatial + (now - group.birth) / 500));
      group.rule.style.color = `color-mix(in srgb, ${group.color} ${alpha * 100}%, transparent)`;
      active ||= alpha < 1;
    }
    if (active) frame = requestAnimationFrame(paint);
    else delete element.dataset.streamFading;
  };
  element.dataset.streamFading = "true";
  paint();
  return () => {
    delete element.dataset.streamFading;
    cancelAnimationFrame(frame);
    owned.forEach(group => CSS.highlights.delete(group.name));
    document.adoptedStyleSheets = document.adoptedStyleSheets.filter(current => current !== sheet);
  };
}
/** Projects server match identities onto visible glyphs without supplying result counts. */
export function highlightSearch(element, search, matches, sourceStart = 0) {
  if (!search?.query.trim() || !matches.length) return;
  const highlights = CSS.highlights.get("agora-search") ?? new Highlight();
  const active = CSS.highlights.get("agora-search-active") ?? new Highlight();
  CSS.highlights.set("agora-search", highlights);
  CSS.highlights.set("agora-search-active", active);
  const owned = [];
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT, {
    acceptNode: node => node.parentElement.closest(".code-header,.md-marker,.math,.citation-inline") ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT,
  });
  const nodes = [];
  let node;
  while ((node = walker.nextNode())) nodes.push({ node });
  for (const entry of nodes) {
    const token = entry.node.parentElement.closest("[data-source-positions]");
    if (!token && element.classList.contains("markdown")) continue;
    const offsets = glyphSourceOffsets(entry.node, token);
    for (let index = 0; index < offsets.length; index++) {
      const position = offsets[index] + sourceStart;
      const match = matches.find(match => position >= match.start && position < match.endExclusive);
      if (!match) continue;
      entry.ranges ??= [];
      const previous = entry.ranges.at(-1);
      if (previous?.key === match.key && previous.end === index) previous.end++;
      else entry.ranges.push({ start: index, end: index + 1, key: match.key });
    }
  }
  for (const entry of nodes) {
    for (const match of entry.ranges ?? []) {
      const range = new Range();
      range.setStart(entry.node, match.start);
      range.setEnd(entry.node, match.end);
      range.searchKey = match.key;
      owned.push(range);
      highlights.add(range);
      if (search.matches[search.index]?.key === match.key) active.add(range);
    }
  }
  active.priority = 1;
  return () => {
    for (const range of owned) { highlights.delete(range); active.delete(range); }
    if (!highlights.size) {
      CSS.highlights.delete("agora-search");
      CSS.highlights.delete("agora-search-active");
    }
  };
}

/**
 * Renders one WebText. `variant` picks the answer or thought type scale; `wrap` follows the app's
 * code block wrapping setting (off scrolls long lines sideways).
 */
export function Markdown({ text, variant = "answer", wrap = true, search, matches = [], sourceStart = 0,
  streaming = false, reduceMotion = false, births, emptyStreamingText = null, onCitation, conversationId, messageId,
  imageDocument = "answer" }) {
  const root = useRef(null);
  const previews = useRef(new Map());
  const images = useRef(new Map());
  const videos = useRef(new Map());
  const imageOwner = useRef(null);
  const emptyNode = useRef(null);
  const showEmpty = streaming && !text.markdown.trim() && emptyStreamingText != null;
  const [retainedEmpty, setRetainedEmpty] = useState(showEmpty);
  useLayoutEffect(() => {
    const node = emptyNode.current;
    if (!node) return undefined;
    if (showEmpty) setRetainedEmpty(true);
    const animation = node.animate([{ opacity: getComputedStyle(node).opacity }, { opacity: showEmpty ? 1 : 0 }],
      { duration: 180, easing: "linear", fill: "both" });
    animation.onfinish = () => {
      node.style.opacity = showEmpty ? "1" : "0";
      animation.cancel();
      if (!showEmpty) setRetainedEmpty(false);
    };
    return () => {
      node.style.opacity = getComputedStyle(node).opacity;
      animation.cancel();
    };
  }, [showEmpty, emptyStreamingText]);
  const localBirths = useRef(new Map());
  const citationKey = JSON.stringify(text.citations ?? []);
  const committed = useRef(null);
  const activateCitation = useRef(onCitation);
  activateCitation.current = onCitation;
  const mathKey = JSON.stringify(text.math ?? []);
  const owner = JSON.stringify([conversationId, messageId, imageDocument, sourceStart]);
  const mapKey = JSON.stringify(text.sourceMap ?? []);
  const markup = useMemo(() => markdownPlan(committed.current, text, owner, streaming, renderHtml),
    [text.markdown, mathKey, mapKey, citationKey, streaming, owner]);
  const searchKey = JSON.stringify([!!search?.query.trim(), matches.map(match =>
    [match.key, match.start, match.endExclusive])]);
  const activeMatch = search?.matches[search.index]?.key;
  // Completed code islands stay connected while later streaming siblings are replaced/appended.
  useLayoutEffect(() => {
    const reconcile = (current, next, start = 0) => {
      if (!current.firstChild) { current.append(next); return; }
      let index = start;
      while (next.firstChild) {
        const incoming = next.firstChild;
        const existing = current.childNodes[index];
        const samePreview = existing?.nodeType === Node.ELEMENT_NODE && incoming.nodeType === Node.ELEMENT_NODE &&
          existing.matches("[data-html-source]") && incoming.matches("[data-html-source]") &&
          existing.dataset.htmlSource === incoming.dataset.htmlSource &&
          existing.dataset.htmlLanguage === incoming.dataset.htmlLanguage;
        const sameImage = existing?.nodeType === Node.ELEMENT_NODE && incoming.nodeType === Node.ELEMENT_NODE &&
          existing.matches("[data-shell-image]") && incoming.matches("[data-shell-image]") &&
          existing.dataset.shellImage === incoming.dataset.shellImage && existing.dataset.imageLabel === incoming.dataset.imageLabel &&
          existing.dataset.imageOrdinal === incoming.dataset.imageOrdinal;
        const sameVideo = existing?.nodeType === Node.ELEMENT_NODE && incoming.nodeType === Node.ELEMENT_NODE &&
          existing.matches("[data-shell-video]") && incoming.matches("[data-shell-video]") &&
          existing.dataset.shellVideo === incoming.dataset.shellVideo &&
          existing.dataset.videoLabel === incoming.dataset.videoLabel;
        if (existing?.nodeType === Node.TEXT_NODE && incoming.nodeType === Node.TEXT_NODE &&
            incoming.data.startsWith(existing.data)) {
          if (incoming.length > existing.length) existing.appendData(incoming.data.slice(existing.length));
          incoming.remove();
        } else if (sameImage || sameVideo || sameMath(existing, incoming)) incoming.remove();
        else if (samePreview) {
          const code = existing.querySelector("pre code"), freshCode = incoming.querySelector("pre code");
          for (const attribute of freshCode.attributes) code.setAttribute(attribute.name, attribute.value);
          incoming.remove();
        } else if (existing?.isEqualNode(incoming)) incoming.remove();
        else if (existing?.nodeType === Node.ELEMENT_NODE && incoming.nodeType === Node.ELEMENT_NODE &&
          existing.tagName === incoming.tagName && (existing.querySelector("[data-html-source],[data-shell-image],[data-shell-video]") ||
            reconcileMathParent(existing, incoming))) {
          reconcile(existing, incoming);
          incoming.remove();
        } else if (existing) existing.replaceWith(incoming);
        else current.append(incoming);
        index++;
      }
      while (current.childNodes.length > index) current.lastChild.remove();
    };
    if (imageOwner.current !== owner) {
      for (const dispose of images.current.values()) dispose();
      images.current.clear();
      for (const dispose of videos.current.values()) dispose();
      videos.current.clear();
      imageOwner.current = owner;
    }
    const previousChildren = root.current.childNodes.length;
    if (markup.extension) applyInline(markup);
    else reconcile(root.current, markup.fragment, markup.skip);
    rememberInline(root.current, markup);
    if (streaming && !reduceMotion && committed.current?.owner === owner && text.markdown.length >= 8192) {
      // CSS highlight rules invalidate styles across the entire document on
      // every frame. Fade only newly appended blocks in a long answer.
      const children = root.current.childNodes;
      for (let i = Math.max(previousChildren, children.length - 12); i < children.length; i++) {
        const child = children[i];
        if (child.nodeType === Node.ELEMENT_NODE && !child.matches(".md-spacer")) {
          child.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 500, easing: "linear" });
        }
      }
    }
    committed.current = markup;
    for (const [block, island] of previews.current) {
      if (!root.current.contains(block)) { island.dispose(); previews.current.delete(block); }
    }
    for (const block of updatedNodes(root.current, markup, "[data-html-source]")) {
      if (!previews.current.has(block)) previews.current.set(block, mountHtmlPreview(block));
    }
    for (const [node, dispose] of images.current) {
      if (!root.current.contains(node)) { dispose(); images.current.delete(node); }
    }
    for (const node of updatedNodes(root.current, markup, "[data-shell-image]")) {
      if (!images.current.has(node)) images.current.set(node, mountMarkdownImage(node, conversationId, messageId, sourceStart, imageDocument));
    }
    for (const [node, dispose] of videos.current) {
      if (!root.current.contains(node)) { dispose(); videos.current.delete(node); }
    }
    for (const node of updatedNodes(root.current, markup, "[data-shell-video]")) {
      if (!videos.current.has(node)) videos.current.set(node, mountMarkdownVideo(node, conversationId, messageId, sourceStart, imageDocument));
    }
  }, [markup, conversationId, messageId, sourceStart, imageDocument]);
  // Text links and bare paths to local images or videos open the phone-streamed media viewer.
  useLayoutEffect(() => {
    const element = root.current;
    if (!element) return undefined;
    const open = event => {
      const target = event.target.closest?.("[data-media-link]");
      if (!target || !element.contains(target)) return;
      if (event.type === "keydown" && event.key !== "Enter" && event.key !== " ") return;
      event.preventDefault();
      openLinkedMedia(target.dataset.mediaLink, conversationId, messageId, imageDocument);
    };
    element.addEventListener("click", open);
    element.addEventListener("keydown", open);
    return () => { element.removeEventListener("click", open); element.removeEventListener("keydown", open); };
  }, [conversationId, messageId, imageDocument]);
  const forceSource = !!search?.query.trim();
  useLayoutEffect(() => {
    for (const island of previews.current.values()) island.update(reduceMotion, forceSource);
  }, [markup, reduceMotion, forceSource]);
  useLayoutEffect(() => () => {
    for (const island of previews.current.values()) island.dispose();
    previews.current.clear();
    for (const dispose of images.current.values()) dispose();
    images.current.clear();
    for (const dispose of videos.current.values()) dispose();
    videos.current.clear();
  }, []);
  useLayoutEffect(() => {
    updatedNodes(root.current, markup, "[data-citation-token]").forEach(button => {
      button.onclick = () => {
        const marker = text.citations?.find(marker => marker.token === button.dataset.citationToken);
        if (marker) activateCitation.current?.(marker.sources);
      };
    });
  }, [markup, citationKey]);
  useLayoutEffect(() => {
    const element = root.current;
    if (!element) return;
    updatedNodes(element, markup, "[data-math]").forEach((slot) => {
      const math = text.math?.[Number(slot.dataset.math)];
      if (!math) return;
      typeset(slot, math);
    });
    updatedNodes(element, markup, ".code-block:not([data-html-source]) .code-copy").forEach((button) => {
      if (button.onclick) return;
      button.innerHTML = copyIcon;
      button.onclick = () => {
        const code = button.closest(".code-block")?.querySelector("code")?.textContent ?? "";
        navigator.clipboard?.writeText(code).catch(() => {});
      };
    });
  }, [markup, mathKey]);
  useLayoutEffect(() => highlightSearch(root.current, search, matches, sourceStart), [markup, searchKey, sourceStart]);
  useLayoutEffect(() => {
    const active = CSS.highlights.get("agora-search-active");
    for (const range of CSS.highlights.get("agora-search") ?? []) {
      if (!root.current.contains(range.startContainer)) continue;
      if (range.searchKey === activeMatch) active?.add(range);
      else active?.delete(range);
    }
  }, [markup, searchKey, sourceStart, activeMatch]);
  useLayoutEffect(() => {
    if (text.markdown.length < 8192) return fadeStreamingText(root.current, streaming, reduceMotion,
      births ?? localBirths.current, sourceStart, variant);
  }, [markup, searchKey, sourceStart, streaming, reduceMotion, births]);
  const className = `markdown ${variant}${wrap ? "" : " nowrap"}`;
  const content = html`<div class=${className} ref=${root} />`;
  return emptyStreamingText == null ? content : html`<div class="markdown-message">
    ${content}
    ${(showEmpty || retainedEmpty) && html`<div class=${`${className} markdown-empty-stream`}
      ref=${emptyNode} aria-hidden=${!showEmpty}>${emptyStreamingText}</div>`}
  </div>`;
}
