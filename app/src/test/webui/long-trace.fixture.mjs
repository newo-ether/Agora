// Synthetic benchmark. Emit only local results, never contact an Agora session.
const output = document.getElementById("results");
const log = async (data) => {
  output.value += JSON.stringify({ mode, ...data }) + "\n";
};
const mode = new URL(location.href).searchParams.get("mode") || "trace";
onerror = (e, f, l) => log({ error: String(e), file: f, line: l });
onunhandledrejection = (e) => log({ error: String(e.reason), stack: String(e.reason.stack).slice(0, 300) });
const tick = () => new Promise((resolve) => requestAnimationFrame(resolve));
const wait = (n) => new Promise((resolve) => setTimeout(resolve, n));
const root = document.getElementById("trace");
const { render, h } = await import("../../main/assets/webui/vendor/preact.mjs");
const { ModelMessage, createGroupExpansionController } =
  await import("../../main/assets/webui/message-model.js");
const { ChatToolsRow } = await import("../../main/assets/webui/tools-row.js");
const display = { autoExpandActiveGroup: true, reduceMotion: false };
await log({
  version: navigator.userAgent.match(/Chrome\/[\d.]+/)?.[0],
  width: innerWidth,
  height: innerHeight,
  visibility: document.visibilityState,
});
while (document.hidden) await wait(500);
const state = {
  interactions: [],
  subagents: [],
  connected: true,
  connectionId: "test",
  openId: "c",
  composer: { seq: 1 },
  display,
  todo: Array.from({ length: 9 }, (_, i) => ({ content: "task " + i, status: "pending" })),
  goal: { objective: "Test" },
};
render(h(ChatToolsRow, { state }), document.querySelector("#tools"));
await wait(700);
const btn = document.querySelector(".todo-capsule");
btn?.click();
await wait(650);
const layer = document.querySelector(".detail-sheet-layer");
const panel = layer?.querySelector(".detail-sheet");
await log({
  modal: layer?.matches(":modal"),
  layer: layer?.getBoundingClientRect(),
  panel: panel?.getBoundingClientRect(),
  hit: document.elementFromPoint(innerWidth / 2, innerHeight * 0.8)?.closest(".detail-sheet") != null,
});
layer?.querySelector(".detail-sheet-icon")?.click();
await wait(500);
const long = [];
try {
  new PerformanceObserver((list) =>
    long.push(...list.getEntries().map((x) => Math.round(x.duration))),
  ).observe({ type: "longtask", buffered: false });
} catch {}
const q = (a, p) => [...a].sort((a, b) => a - b)[Math.floor(a.length * p)];
async function mixed() {
  const script = document.createElement("script");
  script.src = "../../main/assets/webui/vendor/katex/katex.min.js";
  const css = document.createElement("link");
  css.rel = "stylesheet";
  css.href = "../../main/assets/webui/vendor/katex/katex.min.css";
  document.head.append(css);
  await new Promise((yes, no) => {
    script.onload = yes;
    script.onerror = no;
    document.head.append(script);
  });
  const original = katex.render;
  let typeset = 0;
  katex.render = (...args) => {
    typeset++;
    return original(...args);
  };
  const slow = mode.includes("reduced");
  for (const size of mode.includes("dense")
    ? [250]
    : mode.includes("extreme")
      ? [1000]
      : mode.includes("live")
        ? [90, 260]
        : [160, 420]) {
    const props = {
      conversationId: "c",
      display: { ...display, reduceMotion: slow },
      expansion: new Map(),
      expansionController: createGroupExpansionController(),
      appearances: new Set(),
      streaming: false,
      generating: false,
      reduceMotion: slow,
      matches: [],
      births: new Map(),
      onOpenDetail: () => {},
    };
    const answer = { markdown: "", math: [], sourceMap: [] };
    function eq(tex, display = false) {
      return "\uE000" + (answer.math.push({ tex, display }) - 1) + "\uE001";
    }
    for (let i = 1; i <= size; i++) {
      const note =
        "对每一个观测样本计算概率和归一化系数，考虑分母趋近零的情况。The quick brown fox jumps over the lazy dog. ".repeat(
          3,
        );
      answer.markdown +=
        "## " +
        i +
        " 统计推断\n\n" +
        note +
        "先计算 " +
        eq("p_{" + i + "}(x)=\\frac{1}{1+e^{-x}}") +
        "，以及 " +
        eq("\\alpha^2+\\beta^2=1") +
        "。\n\n" +
        eq("\\int_0^1 x^{" + i + "}\\,dx = \\frac{1}{" + (i + 1) + "}", true) +
        "\n\n" +
        note +
        "均值 " +
        eq("\\bar{x}=\\frac1n\\sum_{j=1}^n x_j") +
        "。\n\n" +
        (i % 3 === 0 ? "~~~js\nconst value = Math.sqrt(" + i + ");\n~~~\n\n" : "");
    }
    if (mode.includes("dense")) {
      answer.markdown = answer.markdown.replace(/\n/g, " ").replaceAll("~~~", "   ").replaceAll("##", "  ");
      answer.math.forEach((m) => (m.display = false));
    }
    if (mode.includes("both")) {
      let delta = 0;
      for (const slot of answer.markdown.matchAll(/\uE000(\d+)\uE001/g)) {
        const at = slot.index + slot[0].length;
        delta += answer.math[Number(slot[1])].tex.length + 4 - slot[0].length;
        answer.sourceMap.push([at, at + delta]);
      }
    }
    const msg = {
      id: "eq-" + size,
      participant: "MODEL",
      status: "SUCCESS",
      presentation: {
        useTimeline: true,
        blocks: [
          {
            type: "answer",
            index: 0,
            sourceStart: 0,
            sourceLength: answer.markdown.length,
            streaming: true,
            text: answer,
          },
        ],
      },
    };
    if (mode.includes("both")) {
      msg.presentation.blocks.unshift({
        type: "group",
        group: {
          key: "g",
          icon: "TOOL",
          title: "Trace",
          autoExpansionActive: true,
          items: Array.from({ length: 1200 }, (_, i) => ({
            type: "tool",
            title: "Shell",
            toolState: "completed",
            summary: "step " + i,
            detailIndex: i,
            toolDetail: { kind: "SHELL_EXECUTE", body: { text: "output ".repeat(60) } },
          })),
        },
      });
    }
    const draw = (message) => {
      render(h(ModelMessage, { ...props, message }), root);
      return root.scrollHeight;
    };
    const report = { size, chars: answer.markdown.length, formulas: answer.math.length, reduced: slow };
    await log({ ...report, event: "mounting" });
    typeset = 0;
    let t = performance.now();
    draw(msg);
    const mount = performance.now() - t;
    await document.fonts.ready;
    await wait(450);
    root.scrollTop = root.scrollHeight;
    const first = root.querySelector(".katex");
    await log({
      ...report,
      mount,
      typeset,
      nodes: root.querySelectorAll("*").length,
      count: root.querySelectorAll(".katex").length,
      visible: !document.hidden,
    });
    props.streaming = true;
    props.generating = true;
    msg.status = "SENDING";
    const times = [],
      frames = [],
      renders = [];
    long.length = 0;
    for (let i = 0; i < (size > 500 ? 5 : 10); i++) {
      if (document.hidden) {
        await log({ event: "hidden" });
        return;
      }
      answer.markdown +=
        (mode.includes("dense") ? " 更新 " : "\n\n更新 ") +
        i +
        " " +
        eq("y_{" + i + "}=a+b") +
        " 最后一行 END" +
        i;
      msg.presentation.blocks.at(-1).sourceLength = answer.markdown.length;
      const copy = JSON.parse(JSON.stringify(msg));
      typeset = 0;
      const a = performance.now();
      draw(copy);
      times.push(performance.now() - a);
      renders.push(typeset);
      await tick();
      frames.push(performance.now() - a);
      if (i === 0)
        await log({ size, firstUpdate: times[0], reused: first === root.querySelector(".katex"), typeset });
      if (times.at(-1) > 6000) break;
    }
    await wait(200);
    await log({
      ...report,
      visible: !document.hidden,
      updates: times.length,
      median: q(times, 0.5),
      p95: q(times, 0.95),
      frame50: q(frames, 0.5),
      long: long.length,
      peak: Math.max(0, ...long),
      renders,
      updated: root.textContent.includes("END" + (times.length - 1)),
      count: root.querySelectorAll(".katex").length,
      errors: root.querySelectorAll(".katex-error").length,
      retained: first === root.querySelector(".katex"),
    });
    render(null, root);
    await wait(700);
  }
}
if (mode.startsWith("math")) await mixed();
const sizes = mode.startsWith("math") ? [] : [60, 360, 900, 3000];

for (const size of sizes) {
  const props = {
    conversationId: "c",
    display,
    expansion: new Map(),
    expansionController: createGroupExpansionController(),
    appearances: new Set(),
    streaming: true,
    generating: true,
    matches: [],
    births: new Map(),
    onOpenDetail: () => {},
  };
  const content = "总结当前进度，检查所有任务状态。Progress and current observations. ".repeat(32);
  const items = Array.from({ length: size }, (_, i) =>
    i % 3 === 2
      ? {
          type: "thought",
          title: "Thinking",
          detailIndex: i,
          content: { markdown: content + i },
          streaming: i === size - 1,
        }
      : {
          type: "tool",
          title: "Shell",
          toolState: "completed",
          summary: "Command returned 0 · " + i,
          detailIndex: i,
          toolDetail: { kind: "SHELL_EXECUTE", body: { text: content + i } },
        },
  );
  const presentation = {
    useTimeline: true,
    blocks: [
      {
        type: "group",
        group: { key: "g", icon: "TOOL", title: "Thinking · " + size, items, autoExpansionActive: true },
      },
    ],
  };
  const msg = { id: "m" + size, participant: "MODEL", status: "THINKING", presentation };
  const draw = (message) => {
    render(h(ModelMessage, { ...props, message }), root);
    return root.scrollHeight;
  };
  let t = performance.now();
  draw(msg);
  const mount = performance.now() - t;
  await wait(700);
  root.scrollTop = root.scrollHeight;
  let start = await tick(),
    prev = start;
  const times = [],
    frames = [],
    json = [];
  long.length = 0;
  for (let i = 0; i < 30; i++) {
    items.at(-1).content.markdown += "追加" + i;
    let raw = JSON.stringify(msg),
      p = performance.now(),
      copy = JSON.parse(raw);
    json.push(performance.now() - p);
    let a = performance.now();
    draw(copy);
    times.push(performance.now() - a);
    let end = await tick();
    frames.push(end - prev);
    prev = end;
  }
  await wait(200);
  const nodes = root.querySelectorAll("*").length;
  const result = {
    size,
    visible: !document.hidden,
    nodes,
    mount,
    parse: q(json, 0.5),
    median: q(times, 0.5),
    p95: q(times, 0.95),
    frame50: q(frames, 0.5),
    frame95: q(frames, 0.95),
    long: long.length,
    peak: Math.max(0, ...long),
    updated: root.textContent.includes("追加29"),
    count: root.querySelectorAll(".segment-appearance").length,
  };
  await log(result);
  render(null, root);
  await wait(350);
}
document.title = "测试完成";
document.querySelector("header").innerText = "WebUI benchmark complete";
await log({ done: true });
