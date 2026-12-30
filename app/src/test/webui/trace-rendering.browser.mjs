// Run with the same Chrome/Playwright setup as timeline.browser.mjs.
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const { chromium } = createRequire(process.env.AGORA_PLAYWRIGHT_PACKAGE || import.meta.url)("playwright");
const assets = fileURLToPath(new URL("../../main/assets/webui/", import.meta.url));
const browser = await chromium.launch({ channel: "chrome", headless: true });
try {
  const page = await browser.newPage({ viewport: { width: 408, height: 742 } });
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.route("**/*", route => {
    const url = new URL(route.request().url());
    if (url.origin !== "http://trace.test") return route.abort();
    if (url.pathname === "/") return route.fulfill({ contentType: "text/html", body:
      '<!doctype html><meta charset=utf-8><link rel=stylesheet href="/style.css">' +
      '<script src="/vendor/katex/katex.min.js"></script><div id="live"></div><div id="cold"></div>' });
    const file = path.resolve(assets, "." + url.pathname);
    if (!file.startsWith(assets) || !fs.existsSync(file)) return route.abort();
    return route.fulfill({ contentType: file.endsWith(".css") ? "text/css" : "text/javascript", body: fs.readFileSync(file) });
  });
  await page.goto("http://trace.test/");
  const result = await page.evaluate(async () => {
    const { render, h } = await import("/vendor/preact.mjs");
    const { Markdown } = await import("/markdown.js");
    const { TraceRows } = await import("/trace-rows.js");
    const { ChatToolsRow } = await import("/tools-row.js");
    const live = document.querySelector("#live"), cold = document.querySelector("#cold");
    const math = [], sourceMap = [];
    let markdown = "";
    for (let i = 0; i < 100; i++) {
      markdown += "## " + i + "\n\n中文 mixed **bold** 数学符号 \uE000" + i + "\uE001 and a paragraph. ".padEnd(80, "x") + "\n\n";
      math.push({ tex: "x_{" + i + "}^2", display: i % 3 === 0 });
      sourceMap.push([markdown.length, markdown.length + i * 6]);
    }
    const oldRender = katex.render;
    let calls = 0, cases = 0;
    katex.render = (...args) => { calls++; return oldRender(...args); };
    function compare(suffix, streaming = true, owner = "a") {
      const text = JSON.parse(JSON.stringify({ markdown: markdown + suffix, sourceMap, math }));
      const make = () => h(Markdown, { text, streaming, reduceMotion: true, conversationId: "test", messageId: owner });
      calls = 0;
      render(make(), live);
      const count = calls;
      render(null, cold);
      render(make(), cold);
      if (live.innerHTML !== cold.innerHTML) {
        const i = [...live.innerHTML].findIndex((c, i) => c !== cold.innerHTML[i]);
        throw new Error("Incremental mismatch " + cases + " at " + i + ": " + live.innerHTML.slice(i, i + 80) + " / " + cold.innerHTML.slice(i, i + 80));
      }
      cases++;
      return count;
    }
    compare("a");
    const first = live.querySelector(".katex");
    math.push({ tex: "z=5", display: true });
    const newCalls = compare("append \uE000100\uE001");
    const retained = live.querySelector(".katex") === first;
    compare("append \uE000100\uE001 中文\n\n~~~js\n1+2");
    compare("append \uE000100\uE001 中文\n\n~~~js\n1+2\n~~~\n\nnext\n\n");
    compare("truncated");
    math[0] = { tex: "z=7", display: false };
    compare("changed formula");
    sourceMap[0][1]++;
    compare("source map");
    markdown = markdown.replace("mixed", "修正");
    compare("[label]\n\n[label]: https://example.test");
    compare("- one\n- two\n\n  more");
    compare("~~~js\n\ninside fence\n\n");
    compare("~~~js\n\ninside fence\n\nclosing\n~~~");
    compare("end", false);
    compare("end", false, "b");
    markdown = "Z".repeat(8192) + "\n\n~~~~\n~~~\n~~~~\n\ncontinued\n\n";
    compare("");
    compare("https://example.test/movie.mp4");
    markdown = "Z".repeat(8192) + "\n\n&#xE000;0&#xE001;\n\n";
    math.length = 0;
    compare("");
    math.push({ tex: "z", display: false });
    compare("hello \uE0000\uE001");
    markdown = "A".repeat(10000) + " \uE0000\uE001 ";
    compare("dense");
    if (compare("dense appended") !== 0) throw new Error("Unchanged inline TeX was reprocessed");
    math.push({ tex: "x", display: false });
    if (compare("dense appended \uE0001\uE001 后续") !== 1) throw new Error("Dense tail should typeset one new slot");
    compare("dense appended \uE0001\uE001 后续 **bold**");
    markdown = "Z".repeat(8192) + "\n\n> ~~~html\n> hi\n> ~~~\n\ncontinued\n\ntail";
    compare("", true);
    compare("", false);
    const { packOffsets, unpackOffsets } = await import("/markdown-tail.js");
    const positions = Array.from({ length: 2000 }, (_, i) => i + (i % 101 < 90 ? 77 : 0));
    const token = { dataset: { sourcePositions: packOffsets(positions), sourceRaw: "z".repeat(positions.length) } };
    if (!positions.every((n, i) => unpackOffsets(token)[i] === n)) throw new Error("offset mismatch");
    render(null, cold);
    const clicks = [];
    const draw = (id, label) => render(h(TraceRows, {
      items: Array.from({ length: 1000 }, (_, detailIndex) => ({ detailIndex, type: "tool",
        summary: detailIndex === 999 ? label : "ready", toolDetail: { kind: "file" } })),
      onSelect: index => clicks.push([id, index]),
      row: (item, select) => h("button", { key: item.detailIndex,
        onClick: () => select(item.detailIndex) }, item.summary),
    }), live);
    draw("old", "first");
    const button = live.firstChild;
    draw("new", "updated");
    button.click();
    const same = button === live.firstChild && live.lastChild.textContent === "updated";
    render(h(ChatToolsRow, { state: { connected: true, openId: "1", connectionId: "2",
      composer: { seq: 1 }, display: { reduceMotion: true }, interactions: [], subagents: [],
      todo: [{ status: "pending", content: "test" }] } }), live);
    await new Promise(r => setTimeout(r, 300));
    live.querySelector(".todo-capsule").click();
    await new Promise(r => setTimeout(r, 200));
    const sheet = live.querySelector(".detail-sheet");
    const visible = sheet.closest("dialog").matches(":modal") &&
      sheet.getBoundingClientRect().height > innerHeight * .4 &&
      sheet.contains(document.elementFromPoint(innerWidth / 2, innerHeight * .8)) &&
      getComputedStyle(live.querySelector(".tools-scroll")).maskImage === "none";
    return { cases, retained, newCalls, clicks, same, visible };
  });
  assert.deepEqual(errors, []);
  assert.deepEqual(result, { cases: 23, retained: true, newCalls: 1, clicks: [["new", 0]], same: true, visible: true });
  console.log(JSON.stringify(result));
} finally { await browser.close(); }
