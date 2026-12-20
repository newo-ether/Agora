import { useLayoutEffect, useState } from "../vendor/preact-hooks.mjs";

/** Retained layers continue their visible opacity when a change interrupts a fade. */
export function useCrossfadeLayers(host, value) {
  const [retained, setRetained] = useState([{ id: 0, value }]);
  const last = retained[retained.length - 1];
  const layers = last.value === value ? retained : [...retained, { id: last.id + 1, value }];
  useLayoutEffect(() => {
    const nodes = [...host.current.children];
    if (layers.length === 1) { nodes[0].style.opacity = "1"; return; }
    setRetained(layers);
    let disposed = false;
    const animations = nodes.map((node, index) => node.animate([
      { opacity: getComputedStyle(node).opacity }, { opacity: index === nodes.length - 1 ? 1 : 0 },
    ], { duration: host.current.closest('[data-reduce-motion="true"]') ? 0 : 250,
      easing: "cubic-bezier(.4,0,.2,1)", fill: "forwards" }));
    animations[animations.length - 1].onfinish = () => {
      if (disposed) return;
      nodes[nodes.length - 1].style.opacity = "1";
      setRetained([layers[layers.length - 1]]);
    };
    return () => {
      disposed = true;
      nodes.forEach((node, index) => {
        if (node.isConnected) node.style.opacity = getComputedStyle(node).opacity;
        animations[index].cancel();
      });
    };
  }, [value]);
  return layers;
}
