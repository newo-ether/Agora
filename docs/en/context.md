# Context

Context settings control how much conversation history is available to each generation and what Agora does when that history approaches the configured token budget.

## Context Window

The global setting is a token budget. Presets range from **4K** to **1M** tokens and start at **256K** on a new installation.

The budget includes the provider-visible request: system instructions, enabled tool definitions, attachment text or stored image transcription, and the selected conversation branch. Agora estimates those costs locally, then keeps the newest complete messages that fit. A complete tool-call round is never split.

The context indicator in the chat bottom bar shows estimated usage. The estimate can differ from the provider's final token accounting because tokenizers and provider-side formatting vary.

A window set in a conversation’s advanced settings takes priority. Otherwise, Agora uses the value saved in the model editor. Clear that field to restore automatic matching. If Agora does not recognize a remote model, it uses the current global setting. Local models use their configured context size.

## Visualize Context Roll-Out

Enable **Visualize Context Roll-Out** to dim messages that are outside the current provider-visible window. The messages remain in the conversation and can become visible to the model again after switching branches or increasing the budget.

## Context Compact

Context Compact summarizes older context into a durable Compact capsule while keeping recent messages verbatim. Original messages are not deleted.

- **Automatic compact** starts when estimated usage reaches the configured threshold (90% by default).
- **Compact model** selects an enabled model for summaries. With **Preserve Context** on, Agora uses the conversation model.
- **Recent messages to keep** preserves 0–20 recent messages verbatim after the Compact boundary.
- **Compact prompt** controls the summary instructions.

You can also open the context indicator in the chat bottom bar and choose **Compact context**. Manual Compact uses the same generation controls as a normal response: an empty composer shows Stop, while text or attachments can be sent into the queue and run after Compact finishes.

## Compact Capsules

Tap a Compact capsule to read its summary. The overflow menu can recompact or delete the capsule.

Deleting a Compact capsule removes only that summary boundary and reconnects the surrounding branch. It does not delete the original conversation messages.

!!! tip
    Use a smaller budget to reduce request size, or use Compact when a long conversation needs to preserve important earlier state without sending every old message verbatim.

!!! note
    Compact is a generated summary. Review important facts in the capsule before relying on it for long-running work.
