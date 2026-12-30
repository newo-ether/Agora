import { Component, h } from "./vendor/preact.mjs";

// Each frame arrives as fresh JSON. Compare only the visible row, never tool
// payloads. Selection resolves the live detail by index in the current owner.
function samePreview(a, b) {
  return a.detailIndex === b.detailIndex && a.type === b.type &&
    a.title === b.title && a.streaming === b.streaming &&
    a.toolState === b.toolState && a.summary === b.summary &&
    (a.toolDetail != null) === (b.toolDetail != null) &&
    a.toolDetail?.kind === b.toolDetail?.kind &&
    (a.type === "tool" || a.content?.markdown === b.content?.markdown);
}

export class TraceSlice extends Component {
  shouldComponentUpdate(next) {
    const old = this.props;
    return old.first !== next.first || old.last !== next.last ||
      old.messageId !== next.messageId || old.appearances !== next.appearances ||
      old.streaming !== next.streaming || old.reduceMotion !== next.reduceMotion ||
      old.items.length !== next.items.length ||
      old.items.some((item, i) => !samePreview(item, next.items[i]));
  }

  // Preact updates props even when a slice skipped reconciliation. Do not
  // capture a previous sheet, connection, or full transcript in a click.
  select = index => this.props.onSelect(index);

  render({ items, row, first, last }) {
    return items.map((item, i) => row(item, this.select,
      first && i === 0, last && i === items.length - 1));
  }
}

// No wrapper elements. Existing flex layout, accessibility, focus and scroll
// anchors continue to use the real rows. Only changed slices rebuild vnodes.
export function TraceRows({ items, ...options }) {
  const slices = [];
  const size = 24;
  for (let i = 0; i < items.length; i += size) {
    slices.push(h(TraceSlice, { ...options, key: i, items: items.slice(i, i + size),
      first: i === 0, last: i + size >= items.length }));
  }
  return slices;
}
