import { runSpring } from "../html.js";

// Material 3 press feedback for every clickable control.
//
// Compose screens get this for free from the platform's default Material 3 indication; the WebUI
// has no Compose here, so it paints the same thing itself. Nothing is inserted into a control: the
// state layer and the press wave live in the control's own background (see the ripple section of
// material.css), so no control needs a wrapper, a stacking context, a new containing block or
// overflow clipping.
//
// The press wave is the one the phone actually draws. On Android, material3's ripple() goes through
// androidx.compose.material.ripple's AndroidRippleNode and RippleHostView into the framework
// RippleDrawable, which is always STYLE_PATTERNED (Android 12+); Compose's RippleAnimation.kt is
// only the non-Android path. So the numbers come from the framework:
//
//   RippleHostView      radius = getRippleEndRadius(bounded) = half the diagonal + 10dp, hotspot =
//                       the press point, colour alpha = pressedAlpha (0.1).
//   RippleShader        in_maxRadius = radius * 2.3; the wave is softCircle(center, maxRadius *
//                       progress) whose centre moves from the press point to the control's centre.
//   RippleAnimationSession  enter 0 -> 0.5 over 450ms FastOutSlowIn; exit 0.5 -> 1 over 375ms linear,
//                       delayed until the enter has finished.
//   Ripple.kt           a Press adds a wave and a Release or Cancel is what ends it, so a held press
//                       holds the wave; the state layer only carries hover, focus and drag.
//
// Paint each wave on its own clock in the control's background. Changes to a class owned by
// Preact leave the waves intact. The sparkle pattern is omitted by design.

// The selector here and the one in material.css's ripple section are the same list: a control
// either has the layer and the wave, or it is not clickable and has neither.
const HOSTS = [
  "button:not(:disabled)",
  "[role=\"button\"]:not([aria-disabled=\"true\"])",
  "[role=\"menuitem\"]:not([aria-disabled=\"true\"])",
  ".conversation-row",
  ".info-item.sheet-item",
  ".info-group-header",
  ".queued-message",
  ".tool-search-result",
  ".interaction-option", ".prompt-option", ".prompt-radio", ".interaction-trust",
].join(", ");
/** A press that is already inside a dead control must not light anything up. */
const DEAD = "[disabled], [aria-disabled=\"true\"]";
/** RippleAnimation.kt's BoundedRippleExtraRadius, in dp (= px here). */
const BOUNDED_EXTRA_RADIUS = 10;
/** RippleShader.setRadius: in_maxRadius = radius * 2.3. */
const SHADER_RADIUS_SCALE = 2.3;
/** The shader's in_maxRadius for a bounded ripple on a box. */
const maxRadius = (box) => (Math.hypot(box.width, box.height) / 2 + BOUNDED_EXTRA_RADIUS) * SHADER_RADIUS_SCALE;
// Each simultaneous press gets its own animated CSS number. Slots are reused across hosts
// and after exit, so registrations grow only with peak overlap on a single control.
const clocks = [];
function clock(slot) {
  if (!clocks[slot]) {
    const name = `--md-wave-p-${slot}`;
    CSS.registerProperty({ name, syntax: "<number>", inherits: false, initialValue: "0" });
    clocks[slot] = name;
  }
  return clocks[slot];
}

// RippleShader softCircle: sample 1 - smoothstep(0.5, 1.5, distance/radius).
const stops = [[1, "0 33.333"], [.95703, 41.667], [.84375, 50], [.68359, 58.333],
  [.5, 66.667], [.31641, 75], [.15625, 83.333], [.04297, 91.667]];
function gradient(property, x, y) {
  const p = `var(${property})`;
  const move = `min(${p} * 2, 1)`;
  const center = origin => `calc(${origin}px + (50% - ${origin}px) * ${move})`;
  const alpha = `min(clamp(0, ${p} / 0.13, 1), 1 - clamp(0, (${p} - 0.4) / 0.6, 1))`;
  const colors = stops.map(([weight, offset]) =>
    `rgb(from currentColor r g b / calc(0.1 * ${alpha} * ${weight})) ${offset}%`);
  return `radial-gradient(circle calc(var(--md-wave-max) * 1.5 * ${p}) at ${center(x)} ${center(y)}, ${colors.join(",")}, transparent 100%)`;
}

const reduced = () => document.querySelector(".shell")?.dataset.reduceMotion === "true";
function createWaves() {
  const hosts = new Map();
  const held = new Map();
  const geometry = new ResizeObserver(entries => {
    for (const { target } of entries) {
      if (hosts.has(target)) target.style.setProperty("--md-wave-max", `${maxRadius(target.getBoundingClientRect())}px`);
    }
  });

  function paint(host, layers) {
    if (layers.size) {
      host.style.setProperty("--md-waves", [...layers.values()].map(w => w.image).join(","));
    } else {
      hosts.delete(host);
      geometry.unobserve(host);
      host.style.removeProperty("--md-waves");
      host.style.removeProperty("--md-wave-max");
    }
  }

  function release(id) {
    const wave = held.get(id);
    if (!wave) return;
    held.delete(id);
    wave.released = true;
    if (wave.entered) wave.exit();
  }

  function press(host, x, y, id) {
    if (reduced() || !globalThis.CSS?.registerProperty) return;
    const box = host.getBoundingClientRect();
    if (!box.width || !box.height) return;
    release(id);
    const layers = hosts.get(host) ?? new Map();
    if (!layers.size) {
      hosts.set(host, layers);
      geometry.observe(host);
      host.style.setProperty("--md-wave-max", `${maxRadius(box)}px`);
    }
    let slot = 0;
    while (layers.has(slot)) slot++;
    const property = clock(slot);
    const wave = { image: gradient(property, x - box.left, y - box.top), id };
    layers.set(slot, wave);
    held.set(id, wave);
    paint(host, layers);
    function animate(from, to, duration, easing, finish) {
      const animation = host.animate([{ [property]: from }, { [property]: to }], {
        duration, easing, fill: "forwards",
      });
      animation.onfinish = finish;
      wave.cancel = () => { animation.onfinish = null; animation.cancel(); };
    }
    wave.exit = () => {
      wave.cancel();
      animate(.5, 1, 375, "linear", () => {
        wave.cancel();
        layers.delete(slot);
        paint(host, layers);
      });
    };
    animate(0, .5, 450, "cubic-bezier(0.4, 0, 0.2, 1)", () => {
      wave.entered = true;
      if (wave.released) wave.exit();
    });
  }

  function prune() {
    if (!hosts.size) return;
    const stop = reduced();
    for (const [host, layers] of hosts) {
      if (!stop && host.isConnected) continue;
      for (const wave of layers.values()) {
        wave.cancel();
        if (held.get(wave.id) === wave) held.delete(wave.id);
      }
      layers.clear();
      paint(host, layers);
    }
  }
  return { press, release, prune, releaseAll: () => held.forEach((_, id) => release(id)) };
}

/** One delegated listener per interaction keeps every list, menu and dialog covered without wiring. */
export function installTouchFeedback() {
  const waves = createWaves();
  const switches = new WeakMap();
  function drawSwitch(node, value) {
    node.style.setProperty("--switch-size", value.size);
    node.style.setProperty("--switch-offset", value.offset);
  }
  function animateSwitch(node) {
    const checked = node.dataset.checked === "true", pressed = node.hasAttribute("data-switch-pressed");
    const size = pressed ? 28 : checked ? 24 : 16;
    const offset = pressed ? checked ? 22 : 2 : checked ? 24 : 8;
    let value = switches.get(node);
    if (!value) {
      value = { size, offset, cancel: null };
      switches.set(node, value);
      drawSwitch(node, value);
      return;
    }
    value.cancel?.();
    if (!node.isConnected || pressed || reduced()) {
      value.size = size; value.offset = offset;
      value.sizeVelocity = 0; value.offsetVelocity = 0;
      drawSwitch(node, value);
      return;
    }
    value.cancel = runSpring(value, {
      size: { target: size, stiffness: 1400, damping: .9 },
      offset: { target: offset, stiffness: 1400, damping: .9 },
    }, current => drawSwitch(node, current));
  }
  const switchChanges = new MutationObserver(records => {
    waves.prune();
    for (const record of records) {
      if (record.type === "attributes" && record.target.matches(".tool-switch")) animateSwitch(record.target);
      else if (record.type === "attributes") document.querySelectorAll(".tool-switch").forEach(animateSwitch);
      for (const node of record.addedNodes ?? []) {
        if (node.nodeType !== 1) continue;
        if (node.matches(".tool-switch")) animateSwitch(node);
        node.querySelectorAll(".tool-switch").forEach(animateSwitch);
      }
      for (const node of record.removedNodes ?? []) {
        if (node.nodeType !== 1) continue;
        const removed = node.matches(".tool-switch") ? [node] : [...node.querySelectorAll(".tool-switch")];
        removed.forEach(item => switches.get(item)?.cancel?.());
      }
    }
  });
  switchChanges.observe(document.body, { subtree: true, childList: true, attributes: true,
    attributeFilter: ["data-checked", "data-switch-pressed", "data-reduce-motion"] });
  document.querySelectorAll(".tool-switch").forEach(animateSwitch);
  function pressSwitch(host) {
    const node = host.matches(".tool-switch") ? host : host.querySelector(".tool-switch");
    if (!node) return;
    animateSwitch(node);
    node.setAttribute("data-switch-pressed", "true");
    animateSwitch(node);
  }
  function releaseSwitches() {
    document.querySelectorAll("[data-switch-pressed]").forEach(node => {
      node.removeAttribute("data-switch-pressed");
      animateSwitch(node);
    });
  }
  addEventListener("pointerdown", (event) => {
    const host = event.target.closest?.(HOSTS);
    if (!host || host.matches(DEAD) || host.querySelector("input:disabled") || event.target.closest(DEAD)) return;
    pressSwitch(host);
    waves.press(host, event.clientX, event.clientY, event.pointerId);
  }, { passive: true, capture: true });
  // A Release or a Cancel is what ends a wave. A touch that turns into a scroll is cancelled by the
  // browser, so a fling over a list fades its wave out exactly like Compose drops the press.
  addEventListener("pointerup", releaseSwitches, { passive: true, capture: true });
  addEventListener("pointercancel", releaseSwitches, { passive: true, capture: true });
  addEventListener("pointerup", event => waves.release(event.pointerId), { passive: true, capture: true });
  addEventListener("pointercancel", event => waves.release(event.pointerId), { passive: true, capture: true });
  // Keyboard activation is a press too, so it grows from the middle and holds until the key is up.
  addEventListener("keydown", (event) => {
    if (event.repeat || (event.key !== " " && event.key !== "Enter")) return;
    const host = event.target.closest?.(HOSTS);
    if (!host || host.matches(DEAD) || host.querySelector("input:disabled") || event.target.closest(DEAD)) return;
    pressSwitch(host);
    const box = host.getBoundingClientRect();
    waves.press(host, box.left + box.width / 2, box.top + box.height / 2, event.key);
  }, { passive: true, capture: true });
  addEventListener("keyup", releaseSwitches, { passive: true, capture: true });
  addEventListener("keyup", event => waves.release(event.key), { passive: true, capture: true });
  addEventListener("blur", (event) => {
    if (event.target === window) { releaseSwitches(); waves.releaseAll(); }
  }, { passive: true, capture: true });
}
