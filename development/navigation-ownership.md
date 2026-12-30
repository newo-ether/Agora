# Android top-level navigation ownership

## Product invariants

- Chat stays mounted below Remote, Settings, Tasks and the full-screen viewers. Only the active presentation owner receives foreground behavior. A leaving overlay releases ownership when its transition finishes. A superseded owner cannot dismiss its successor.
- A local notification opens an existing conversation after the background lookup. A Remote notification routes directly to Remote. Consume only the handled ID, including on cancellation. The initial permission request controls composer focus and refreshes Remote monitoring on completion.
- Selected text and shares with usable content open a new conversation. A rejected-only share reports in the active composer. Notification routing and ingress retain distinct effect keys and cleanup behavior.
- Subagent back navigation takes precedence over task history. Task history returns use the existing generation and restore handshake. Hold the editor session and list scroll state outside the animated overlay.
- Opening a preview clears focus. PDF selection belongs to the viewer session. Close and navigation callbacks must match the current request ID. Keep the last non-null text content through the exit transition.
- Sandbox and application snackbars keep independent collectors. A newer outcome interrupts its own predecessor. A timeout must check the current snackbar identity before dismissing it. Keep accessibility timeouts, motion policy and IME/navigation offsets.

## Extension points

`MainNavigation` owns the destination flags, shared task session and overlay order. Pass destination-specific inputs and callbacks to the hosts. Do not move shell Markdown access into Remote. Keep notification and permission effects always composed. Preserve every `rememberSaveable` key and every event ID across route refactors. Preview-local state and snackbar rendering belong in their dedicated hosts, outside the chat composition locals.

When adding a destination, document dismissal, foreground ownership, restoration, ingress priority, animation and disabled-motion behavior. Verify notification replacement, task return, drawer availability, preview replacement and snackbar timeouts before releasing.
