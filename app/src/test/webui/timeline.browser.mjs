// Run with the same installed Playwright package and Chrome as interaction-layout.browser.mjs.
// Exercise production MessageList and its real DOM. Transport, clipboard and messages are synthetic.
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const { chromium } = createRequire(process.env.AGORA_PLAYWRIGHT_PACKAGE || import.meta.url)("playwright");
const assets = fileURLToPath(new URL("../../main/assets/webui/", import.meta.url));
const origin = "http://agora-timeline.test";
const markup = '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">' +
  '<link rel="stylesheet" href="/style.css"><link rel="stylesheet" href="/material/material.css">' +
  '<div class="shell"><div class="chat" id="fixture" style="height:100vh;display:flex;flex-direction:column"></div></div>';
const browser = await chromium.launch({ channel: "chrome", headless: true });
try {
  for (const width of [390, 1280]) for (const reduced of [false, true]) {
    const page = await browser.newPage({ viewport: { width, height: 800 }, reducedMotion: reduced ? "reduce" : "no-preference" });
    page.setDefaultTimeout(6000);
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    await page.route("**/*", route => {
      const url = new URL(route.request().url());
      if (url.origin !== origin) {
        errors.push("Unexpected external request");
        return route.abort();
      }
      if (url.pathname === "/") return route.fulfill({ contentType: "text/html", body: markup });
      if (url.pathname === "/api/message-attachments/first/u39/0") {
        return route.fulfill({ contentType: "image/svg+xml", body:
          '<svg xmlns="http://www.w3.org/2000/svg" width="6" height="4"><rect width="6" height="4"/></svg>' });
      }
      const file = path.resolve(assets, "." + url.pathname);
      if (!file.startsWith(assets) || !fs.existsSync(file)) return route.fulfill({ status: 404, body: "" });
      return route.fulfill({ contentType: file.endsWith(".css") ? "text/css" : "text/javascript", body: fs.readFileSync(file) });
    });
    await page.goto(origin);
    // The synthetic transcript follows the same IDs and text/presentation split as sync.js.
    await page.evaluate(async reduced => {
      // Count outstanding paints without replacing the browser's timing or advancing a fake clock.
      const requestFrame = window.requestAnimationFrame.bind(window);
      const cancelFrame = window.cancelAnimationFrame.bind(window);
      const frames = new Set();
      window.requestAnimationFrame = callback => {
        const id = requestFrame(now => { frames.delete(id); callback(now); });
        frames.add(id);
        return id;
      };
      window.cancelAnimationFrame = id => { frames.delete(id); cancelFrame(id); };
      const { h, render } = await import("/vendor/preact.mjs");
      const { MessageList } = await import("/messages.js");
      const { sync, applyStreamingPatch } = await import("/sync.js");
      const { t } = await import("/i18n.js");
      const root = document.querySelector("#fixture");
      const round = (id, participant, markdown) => {
        const text = { markdown, math: [] };
        return { id, participant, text, status: "SUCCESS", loadTokens: 24,
          presentation: participant === "USER" ? null : { answer: text, copyText: markdown } };
      };
      const history = Array.from({ length: 40 }, (_, i) => [
        round("u" + i, "USER", "Reader selection " + i),
        round("m" + i, "MODEL", "Previous answer " + i + "\n\nTwo paragraphs.")
      ]).flat();
      history.at(-2).attachments = [
        { index: 0, type: "image", fileName: "preview.svg" },
        { index: 1, type: "image", fileName: "missing.png", unavailable: true }
      ];
      const events = { watch: [], copied: [], acks: [], kept: [], notices: [] };
      Object.defineProperty(navigator, "clipboard", {
        value: { writeText: async value => { events.copied.push(value); } }
      });
      Object.assign(sync, {
        keep: ids => { events.kept = [...new Set(ids)]; },
        watch: ids => { events.watch = ids; },
        settled: id => { events.settled = id; },
        revealed: id => { events.revealed = id; },
        notify: notice => { events.notices.push(notice); },
        branchAck: (kind, branch, arrived) => { events.acks.push([kind, branch.request.id, arrived ?? null]); }
      });
      const topology = rows => ({ bodies: new Map(rows.map(row => [row.id, row])),
        path: rows.map(({ id, participant }) => ({ id, participant, totalBranches: 1, branchIndex: 0 })) });
      let state = { ...topology(history), openId: "first", openStatus: "ready", connected: true,
        connectionId: "synthetic", composer: {}, display: { reduceMotion: reduced }, generating: false };
      function draw(patch) {
        state = { ...state, ...patch };
        render(h(MessageList, { state, label: "Synthetic conversation" }), root);
      }
      const opening = { id: 7, phase: "settling", command: { type: "open" } };
      const request = { id: 19, stage: "ANIMATING", oldMessageId: "m39", targetUserMessageId: "u39",
        fadeFinished: false, scrollFinished: false };
      const citation = { token: "\ue000", label: "1", sources: [{ id: "s", title: "Local source" }] };
      const snapshot = round("m39", "MODEL", "Evidence \ue000\n\n~~~js\nconst n = 42;\n~~~");
      snapshot.presentation.answer.citations = [citation];
      window.fixture = {
        events, copy: t.copy, root,
        reveal: () => draw({ switching: { ...opening, phase: "revealing" } }),
        ready: () => draw({ switching: null }),
        start: () => draw({ streaming: { ...snapshot, status: "SENDING" }, generating: true }),
        append: i => {
          const more = "\n\nSegment " + i + ". " + "unbroken words ".repeat(80);
          const text = { o: { markdown: { a: more } } };
          const streaming = applyStreamingPatch(state.streaming, { o: { text, presentation: { o: { answer: text } } } });
          draw({ streaming });
        },
        finish: () => {
          const message = { ...state.streaming, status: "SUCCESS", presentation: { ...state.streaming.presentation,
            copyText: state.streaming.text.markdown.replace(citation.token, "[1]") + "\n\n[1] Local source" } };
          draw({ bodies: new Map(state.bodies).set(message.id, message), streaming: null, generating: false });
          return message.presentation.copyText;
        },
        fade: () => draw({ branchReplacement: { request } }),
        commit: () => draw({ ...topology([...history.slice(0, -1), round("replacement", "MODEL", "New branch")]),
          branchReplacement: { request: { ...request, stage: "COMMITTED", fadeFinished: true, scrollFinished: true } } }),
        settle: () => draw({ branchReplacement: null }),
        restart: () => draw({ ...topology(history), streaming: { ...snapshot, status: "SENDING" }, generating: true }),
        leave: async () => {
          const removed = root.querySelector(".messages");
          render(null, root);
          await new Promise(resolve => requestFrame(() => requestFrame(resolve)));
          return { pending: frames.size, connected: removed.isConnected };
        },
        reopen: () => draw({ ...topology(history), openId: "second", streaming: null, generating: false,
          switching: { ...opening, id: 8 } }),
        revealAgain: () => draw({ switching: { ...opening, id: 8, phase: "revealing" } })
      };
      draw({ switching: opening });
    }, reduced);
    const list = page.getByRole("region", { name: "Synthetic conversation" });
    const rows = list.locator(".message-row");
    // A transport open stays inert until placement and the loading cover have both acknowledged.
    await page.waitForFunction(() => fixture.events.settled === 7 && fixture.events.watch.length > 0);
    assert.ok(await page.locator(".messages").evaluate(el => el.inert));
    await page.evaluate(() => fixture.reveal());
    await page.waitForFunction(() => fixture.events.revealed === 7);
    await page.evaluate(() => fixture.ready());
    assert.equal(await list.evaluate(el => el.inert), false);
    assert.equal(await rows.count(), 20);
    assert.equal(await rows.first().getAttribute("data-id"), "u30");
    assert.equal(await rows.last().getAttribute("data-id"), "m39");
    await page.waitForFunction(() => {
      const el = document.querySelector(".messages");
      return el.scrollTop > 0 && el.scrollHeight - el.clientHeight - el.scrollTop < 2;
    });
    await page.waitForFunction(() => document.querySelector(".user-attachment img")?.naturalWidth === 6);
    assert.ok(await list.getByRole("button", { name: "missing.png" }).isDisabled());
    const anchor = await list.evaluate(async el => {
      el.dispatchEvent(new WheelEvent("wheel", { deltaY: -280, bubbles: true }));
      el.scrollTop = Math.floor((el.scrollHeight - el.clientHeight) / 2);
      await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
      const node = [...el.querySelectorAll(".user-text")].find(n => n.getBoundingClientRect().top > 30);
      const range = new Range();
      range.selectNodeContents(node);
      getSelection().removeAllRanges();
      getSelection().addRange(range);
      fixture.anchor = node;
      return { text: getSelection().toString(), y: node.getBoundingClientRect().top };
    });
    assert.match(anchor.text, /^Reader selection 3[0-9]$/);
    assert.ok(anchor.y >= 30 && anchor.y < 800);
    await page.evaluate(() => fixture.start());
    for (let i = 0; i < 8; i++) {
      await page.evaluate(i => fixture.append(i), i);
      await page.waitForFunction(i => document.querySelector('[data-id="m39"]').textContent.includes("Segment " + i), i);
    }
    const reading = await page.evaluate(() => ({ text: getSelection().toString(),
      connected: fixture.anchor.isConnected, y: fixture.anchor.getBoundingClientRect().top }));
    assert.equal(reading.text, anchor.text);
    assert.equal(reading.connected, true);
    assert.ok(Math.abs(reading.y - anchor.y) <= 2, JSON.stringify({ anchor, reading }));
    const expectedCopy = await page.evaluate(() => fixture.finish());
    const answer = list.locator('[data-id="m39"]');
    assert.equal(await answer.locator("pre code").count(), 1);
    assert.equal(await answer.getByRole("button", { name: "Local source" }).count(), 1);
    const copy = await page.evaluate(() => fixture.copy);
    await answer.getByRole("button", { name: copy, exact: true }).last().click();
    await page.waitForFunction(() => fixture.events.notices.length > 0);
    assert.deepEqual(await page.evaluate(() => fixture.events.copied), [expectedCopy]);

    await page.evaluate(() => fixture.fade());
    await page.waitForFunction(() => ["branch_fade", "branch_scroll"].every(
      name => fixture.events.acks.some(([kind]) => kind === name)));
    assert.equal(await answer.evaluate(node => node.closest("[data-branch-exit]").inert), true);
    await page.evaluate(() => fixture.commit());
    await page.waitForFunction(() => fixture.events.acks.some(([kind]) => kind === "branch_complete"));
    await page.evaluate(() => fixture.settle());
    assert.equal(await answer.count(), 0);
    assert.equal(await list.locator('[data-id="replacement"]').count(), 1);
    assert.match(await rows.last().innerText(), /New branch/);
    const events = await page.evaluate(() => fixture.events.acks);
    assert.deepEqual(events.slice(0, -1).sort(), [["branch_fade", 19, null], ["branch_scroll", 19, true]]);
    assert.deepEqual(events.at(-1), ["branch_complete", 19, null]);
    await page.evaluate(() => { fixture.restart(); fixture.append(9); });
    await page.waitForFunction(() => document.querySelector('[data-id="m39"]')?.textContent.includes("Segment 9"));
    assert.deepEqual(await page.evaluate(() => fixture.leave()), { pending: 0, connected: false });
    assert.equal(await list.count(), 0);
    await page.evaluate(() => fixture.reopen());
    await page.waitForFunction(() => fixture.events.settled === 8);
    await page.evaluate(() => fixture.revealAgain());
    await page.waitForFunction(() => fixture.events.revealed === 8);
    await page.evaluate(() => fixture.ready());
    assert.equal(await rows.count(), 20);
    assert.match(await rows.last().innerText(), /Previous answer 39/);
    assert.equal(await list.locator('[data-id="replacement"]').count(), 0);
    // At most three ten-round windows remain subscribed. The outgoing animation may still
    // have inert clones outside the live column, so count only rows in that column.
    const live = list.locator(".message-column .message-row");
    for (const first of [20, 10, 0]) {
      await list.evaluate(el => {
        el.scrollTop = 0;
        el.dispatchEvent(new WheelEvent("wheel", { deltaY: -200, bubbles: true }));
      });
      await page.waitForFunction(id => document.querySelector(".message-column .message-row")?.dataset.id === id &&
        fixture.events.watch.includes(id), "u" + first);
      const count = Math.min(60, (40 - first) * 2);
      assert.equal(await live.count(), count);
      const watched = await page.evaluate(() => fixture.events.watch);
      assert.equal(new Set(watched).size, count);
      assert.deepEqual(await page.evaluate(() => fixture.events.kept), watched);
    }
    assert.equal(await live.last().getAttribute("data-id"), "m29");
    assert.equal(await live.locator("img").count(), 0);
    assert.deepEqual(errors, []);
    console.log(JSON.stringify({ width, reduced, rounds: 40, initialRounds: 10, retainedRounds: 30, copied: expectedCopy.length, events, passed: true }));
    await page.close();
  }
} finally {
  await browser.close();
}
