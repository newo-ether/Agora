// Agora WebUI entry: the session check, then sign-in or the read-only chat mirror.
import { render } from "./vendor/preact.mjs";
import { useEffect, useState } from "./vendor/preact-hooks.mjs";
import { html } from "./html.js";
import { sessionSignedIn } from "./api.js";
import { SignIn } from "./signin.js";
import { Shell } from "./shell.js";
import { installEdgeFades } from "./edge-fade.js";
import { installTextMetrics } from "./text-metrics.js";
import { installTouchFeedback } from "./material/ripple.js";

function App() {
  // null while the session check is in flight, so neither screen flashes.
  // Re-render in place so switching language preserves the socket, drafts and open sheets.
  const [, setLocale] = useState(document.documentElement.lang);
  useEffect(() => {
    const changed = () => setLocale(document.documentElement.lang);
    globalThis.addEventListener("languagechange", changed);
    return () => globalThis.removeEventListener("languagechange", changed);
  }, []);
  const [signedIn, setSignedIn] = useState(null);
  useEffect(() => {
    sessionSignedIn().then(setSignedIn).catch(() => setSignedIn(false));
  }, []);
  if (signedIn === null) return null;
  return signedIn
    ? html`<${Shell} onSignedOut=${() => setSignedIn(false)} />`
    : html`<main class="sign-in-page"><${SignIn} onSignedIn=${() => setSignedIn(true)} /></main>`;
}

// Press and hover feedback is delegated once here, so every control in every list has it.
installTouchFeedback();
// Horizontal scroll strips fade their edges wherever they appear, in the sheet or in a message.
installEdgeFades();
// Compose trims line leading; publish the same trim for the user bubble's text.
installTextMetrics();
render(html`<${App} />`, document.getElementById("app"));
