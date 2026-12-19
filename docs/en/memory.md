# Memory & Cache

Agora has three model-accessible memory sources:

- **Active memory**: compact information intended to be available across conversations.
- **Saved memories**: persistent memory files that tools can read and update.
- **Hindsight memory**: facts stored on a Hindsight server you configure; the agent recalls and
  updates them over the network.

Access to active memory and saved memories is enabled by default and can be controlled independently. Conversation-history access is configured under **Settings → Conversation Search**, not on the memory page.

Hindsight memory is disabled by default. When enabled under **Settings → Memory**, conversation excerpts, search queries, and recalled facts travel to the Hindsight server address you enter there. Scoping decides whether memories are tagged per project or shared through the global scope, and automatic recall and retention can each be turned off. Nothing is sent while the backend is disabled or the server address is empty.

Active memory and saved memories are stored locally until you delete them or include them in a request. When an enabled model/tool uses memory, the relevant content can be sent to that model provider. Clearing a cache is different from deleting saved memory; review the confirmation text before acting.

See [Conversation Search](search.md), [Agentic Tools](tools.md), and [Privacy & Security](privacy.md).
