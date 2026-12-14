# Conversations

Agora stores conversations as message trees. Editing an earlier message or regenerating a reply creates another branch without deleting the other branch.

## Create and navigate

Use the conversation drawer to create, rename, search, pin, archive, or delete conversations. Inside a chat, branch controls let you move between sibling replies where alternatives exist.

Scroll to reveal the buttons on the right. The middle arrows jump between your own messages. Open **More → Message Navigation** to jump to any message, including a reply. The destination lights up briefly.

For an unusually long message, **Read Full Message** opens the same panel as long-pressing the bubble and choosing **Select Text**. Use Copy there to copy the entire message.

## Send and generate

The bottom bar selects the model and shows estimated context occupancy. During a normal generation—including Compact—the send control follows the same generation state: it becomes **Stop** when no draft or attachment is waiting, and remains **Send** when content can be queued. Queued content is sent automatically after the active generation finishes.

Long conversations use the budget and Compact behavior configured in **Settings → Context**. See [Context](context.md).

## Titles and prompts

Conversation titles can be generated automatically using [Title Generation](title-generation.md). A conversation may inherit the default [System Prompt](system-prompts.md) or select another one.

## Attachments

The composer can attach supported images, videos, PDFs, and files. Provider capabilities and enabled transcription/generation models determine how each attachment is processed.

## Voice calls

Use the voice call button for a back-and-forth conversation. During transcription, you can continue speaking. If recognition is still pending, Agora joins the continuation to the same turn. When the assistant is reading aloud, Agora checks for an interruption before sending another turn. Headphones can reduce speaker echo.

## Remote

Connect to a computer running [Filo](https://github.com/newo-ether/filo) to open a supported Codex or Claude session. **Online** shows that Agora can reach the service. If a session only permits history access, you can read it while the original client retains control.

- **Ask User** floats above the composer. Pick an option or type an answer. **Send** submits the answer and **Skip** leaves the questions unanswered. The selected button spins during submission. A reply in history is read-only.
- **Todo** shows the current turn's structured plan. **Goal** shows the thread objective. Tap either capsule to see details. Seeing Goal alone is normal when the agent supplied no plan. A checklist in plain text stays in the conversation.
- Where uploads are supported, pick a photo or file or paste an image into the composer. Review the preview before sending. The original file goes to the computer.
- For Codex generated image cards, use Filo 0.5.1 or later and keep the saved image on the computer. Tap the image to enlarge it. Claude PowerShell tool details show the command as code with its output below.
