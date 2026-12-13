import fs from "node:fs";
import vm from "node:vm";

const root = new URL("../../main/assets/webui/", import.meta.url);
export const source = name => fs.readFileSync(new URL(name, root), "utf8");
export function load(name, globals) {
  const code = source(name).replace(/^import .*;\r?\n/gm, "").replace(/export /g, "");
  const context = vm.createContext(globals);
  vm.runInContext(code, context, { filename: name });
  return context;
}
export function fixture(specs, { width = 240, scroll = 0, reduced = false, rtl = false, entering = true, outgoing = [], family, required } = {}) {
  let now = 0, next = 0, resize, mutate;
  const settled = [], measurements = [];
  const frames = new Map(), handlers = new Map(), windowHandlers = new Map();
  const style = () => ({ setProperty(key, value) { this[key] = value; },
    getPropertyValue(key) { return this[key] || ""; }, removeProperty(key) { delete this[key]; } });
  const chat = { style: style() }, range = { style: { width: "0px" }, hasAttribute: () => false };
  const viewport = {
    style: style(), dataset: { toolsOwner: "session:root:1", toolsEnter: String(entering), toolsFamily: family }, clientWidth: width, scrollLeft: scroll,
    closest: () => chat, getBoundingClientRect: () => ({ left: 0 }),
    addEventListener: (key, callback) => handlers.set(key, callback),
    dispatchEvent: event => handlers.get(event.type)?.(),
    removeEventListener: key => handlers.delete(key),
    get scrollWidth() { return Math.max(width, track.offsetWidth + 24, (parseFloat(range.style.width) || 0) + 12); },
  };
  let nodes;
  const track = {
    style: { width: "", minWidth: "" },
    get children() { return [...nodes, range]; }, lastElementChild: range,
    get offsetWidth() { return parseFloat(this.style.width) || Math.max(width - 24,
      nodes.reduce((sum, node) => sum + node.offsetWidth, 0) + Math.max(0, nodes.length - 1) * 8); },
  };
  if (required !== undefined) viewport.dataset.toolsRequired = JSON.stringify(required);
  viewport.firstElementChild = track;
  function setItems(values) {
    const old = new Map((nodes || []).map(node => [node.dataset.toolsKey, node]));
    nodes = values.map(([key, itemWidth, height = 48]) => Object.assign(old.get(key) || {
      style: { translate: "" }, dataset: { toolsKey: key, toolsProgress: "1", owner: "session:root" },
      hasAttribute: name => name === "data-tools-key",
      get offsetLeft() {
        const index = nodes.indexOf(this);
        const gap = (track.offsetWidth - nodes.reduce((sum, node) => sum + node.offsetWidth, 0) - (nodes.length - 1) * 8) / 2;
        const before = nodes.slice(0, index).reduce((sum, node) => sum + node.offsetWidth + 8, 0);
        return rtl ? track.offsetWidth - gap - before - this.offsetWidth : gap + before;
      },
      get offsetWidth() { return parseFloat(this.style.width) || this.naturalWidth; },
      getBoundingClientRect() {
        const left = 12 + this.offsetLeft - (rtl ? track.offsetWidth + 24 - width : 0)
          - viewport.scrollLeft + (parseFloat(this.style.translate) || 0);
        return { left, right: left + this.offsetWidth };
      },
    }, { naturalWidth: itemWidth, offsetHeight: height, firstElementChild: { style: {}, offsetHeight: height,
      offsetWidth: itemWidth,
      getBoundingClientRect() {
        const owner = nodes.find(node => node.firstElementChild === this);
        const box = owner.getBoundingClientRect();
        return { ...box, width: owner.offsetWidth };
      } } }));
  }
  setItems(specs);
  nodes.forEach(node => {
    if (outgoing.includes(node.dataset.toolsKey)) node.dataset.toolsExiting = "true";
  });
  const context = load("tools-row.js", {
    tweenProgress: load("interaction.js", {}).tweenProgress,
    performance: { now: () => now }, Event: class { constructor(type) { this.type = type; } },
    requestAnimationFrame: callback => { frames.set(++next, callback); return next; },
    cancelAnimationFrame: id => frames.delete(id),
    ResizeObserver: class { constructor(callback) { resize = callback; } observe() {} unobserve() {} disconnect() {} },
    MutationObserver: class { constructor(callback) { mutate = callback; } observe() {} disconnect() {} },
    getComputedStyle: () => ({ direction: rtl ? "rtl" : "ltr" }),
    window: { addEventListener: (key, callback) => windowHandlers.set(key, callback),
      removeEventListener: key => windowHandlers.delete(key) },
  });
  const dispose = context.attachToolsRow(viewport, reduced, (owner, measured) => {
    settled.push(owner); measurements.push([owner, measured]);
  });
  return {
    viewport, chat, range, track, dispose, settled, measurements,
    require(values) { viewport.dataset.toolsRequired = JSON.stringify(values); mutate(); },
    reattach(reduced) { dispose(); return context.attachToolsRow(viewport, reduced, owner => settled.push(owner)); },
    select(owner, family) {
      viewport.dataset.toolsOwner = owner;
      if (family !== undefined) viewport.dataset.toolsFamily = family;
      mutate();
    },
    exiting(keys) {
      nodes.forEach(node => { node.dataset.toolsExiting = keys.includes(node.dataset.toolsKey) ? "true" : "false"; });
      mutate();
    },
    nodes: () => nodes,
    update(values, structural = false) { setItems(values); mutate(structural ? [{ type: "childList" }] : []); },
    resize() { resize(); },
    reveal(owner = "session:root") {
      nodes.find(node => node.dataset.toolsKey === "interaction").dataset.toolsReveal = owner;
      mutate();
    },
    expand(value = true) {
      const node = nodes.find(node => node.dataset.toolsKey === "interaction");
      if (value) { node.dataset.toolsExpanded = "true"; node.dataset.toolsReveal = node.dataset.owner; }
      else delete node.dataset.toolsExpanded;
      mutate();
    },
    pending: () => frames.size,
    bindings: () => handlers.size + windowHandlers.size,
    progress(values) {
      nodes.forEach(node => {
        if (node.dataset.toolsKey in values) node.dataset.toolsProgress = String(values[node.dataset.toolsKey]);
      });
      mutate();
    },
    input(type, event) { (handlers.get(type) || windowHandlers.get(type))?.(event); },
    step(ms) { now += ms; const pending = [...frames.values()]; frames.clear(); pending.forEach(callback => callback(now)); },
  };
}
