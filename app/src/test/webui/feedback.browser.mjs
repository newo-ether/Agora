import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

// Reuse an installed Playwright package, with no dependency installation or listening server.
const { chromium } = createRequire(process.env.AGORA_PLAYWRIGHT_PACKAGE || import.meta.url)("playwright");
const assets = fileURLToPath(new URL("../../main/assets/webui/", import.meta.url));
const origin = "http://agora-layout.test";
const markup = `<!doctype html><meta charset="utf-8">
  <link rel="stylesheet" href="/style.css"><link rel="stylesheet" href="/material/material.css">
  <div class="shell"><button id="press" style="width:180px">Press</button><div id="answer"></div></div>`;
const browser = await chromium.launch({ channel: "chrome", headless: true });
const page = await browser.newPage();
const errors = [];
page.on("pageerror", error => errors.push(error.message));
try {
  await page.route(`${origin}/**`, async route => {
    const name = new URL(route.request().url()).pathname;
    if (name === "/") return route.fulfill({ contentType: "text/html", body: markup });
    const file = path.join(assets, name);
    if (!file.startsWith(assets) || !fs.existsSync(file)) return route.fulfill({ status: 404, body: "" });
    return route.fulfill({ contentType: name.endsWith(".css") ? "text/css" : "text/javascript", body: fs.readFileSync(file) });
  });
  await page.goto(origin);
  await page.evaluate(async () => {
    const { installTouchFeedback } = await import("/material/ripple.js");
    const { h, render } = await import("/vendor/preact.mjs");
    const { Markdown } = await import("/markdown.js");
    installTouchFeedback();
    const markdown = "- [x] **Done**\n- [ ] Next\n  - [X] Nested\n- Plain `[x]`";
    render(h(Markdown, { text: { markdown, math: [] } }), document.querySelector("#answer"));
  });
  const markers = page.locator("#answer .md-marker input");
  assert.deepEqual(await markers.evaluateAll(nodes => nodes.map(n => [n.checked, n.disabled])),
    [[true, true], [false, true], [true, true]]);
  assert.equal(await page.locator("#answer input").count(), 3);
  assert.equal(await page.locator("#answer code").innerText(), "[x]");
  assert.equal(await page.locator("#answer strong").innerText(), "Done");

  const host = page.locator("#press");
  const state = await host.evaluate(button => {
    const pointer = (type, pointerId, clientX) =>
      button.dispatchEvent(new PointerEvent(type, { bubbles: true, pointerId, clientX, clientY: 16 }));
    pointer("pointerdown", 1, 24);
    pointer("pointerup", 1, 24);
    const first = button.getAnimations().filter(a => !(a instanceof CSSTransition))[0];
    first.currentTime = 180;
    pointer("pointerdown", 1, 80);
    pointer("pointerdown", 2, 136);
    button.classList.add("selected");
    pointer("pointercancel", 1, 80);
    const waves = button.getAnimations().filter(a => !(a instanceof CSSTransition));
    const time = first.currentTime;
    const progress = Number(getComputedStyle(button).getPropertyValue("--md-wave-p-0"));
    for (const wave of waves) wave.finish();
    return [waves.length, waves.includes(first), time, progress > 0 && progress < 0.5, getComputedStyle(button).backgroundImage.match(/radial-gradient/g)?.length];
  });
  assert.deepEqual(state, [3, true, 180, true, 3]);
  await page.waitForFunction(() => document.querySelector("#press").getAnimations().length === 1);
  assert.equal(await host.evaluate(button => button.getAnimations().filter(a => !(a instanceof CSSTransition))[0].playState), "finished");
  await host.dispatchEvent("pointerup", { pointerId: 2 });
  await page.waitForFunction(() => !document.querySelector("#press").style.getPropertyValue("--md-waves"));
  await host.focus();
  await page.keyboard.down("Space");
  await page.keyboard.down("Enter");
  assert.equal(await host.evaluate(button => button.getAnimations().filter(a => !(a instanceof CSSTransition)).length), 2);
  await page.keyboard.up("Space");
  await page.keyboard.up("Enter");
  await page.locator(".shell").evaluate(node => node.dataset.reduceMotion = "true");
  await host.click();
  assert.equal(await host.evaluate(button => button.getAnimations().filter(a => !(a instanceof CSSTransition)).length), 0);
  await page.locator(".shell").evaluate(node => node.dataset.reduceMotion = "false");
  await host.dispatchEvent("pointerdown", { pointerId: 3 });
  assert.equal(await host.evaluate(async button => {
    button.remove();
    await Promise.resolve();
    return button.style.getPropertyValue("--md-waves");
  }), "");
  assert.deepEqual(errors, []);
  console.log("Passed checklist, repeated press, multi-touch, release, key, reduced motion and unmount checks");
} finally {
  await browser.close();
}
