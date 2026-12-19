<div align="center">
  <img src="app/src/main/assets/agora_transparent_large.png" alt="Agora Logo" width="120" />

  # Agora

  **BYOK LLM client with multi-provider access, agentic workflows, and remote device control.**

  [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
  [![Platform: Android](https://img.shields.io/badge/Platform-Android-green.svg)](https://developer.android.com)
  [![Kotlin](https://img.shields.io/badge/Kotlin-Native-blue.svg)](https://kotlinlang.org/)

  [Website](https://agora.newoether.com) · [User Manual](https://newo-ether.github.io/Agora/) · [**Get Agora Desktop for Windows**](https://github.com/newo-ether/AgoraDesktop/releases/latest)

  <img src="assets/feature_graphic.png" alt="Agora — A BYOK AI app that takes back your data sovereignty." width="100%" />
</div>

## Introducing Agora

[![Watch Introducing Agora on YouTube](https://i.ytimg.com/vi/P0p5PzROC0I/maxresdefault.jpg)](https://youtu.be/P0p5PzROC0I)

[Watch on YouTube](https://youtu.be/P0p5PzROC0I)

## Download

[![F-Droid](https://img.shields.io/badge/F--Droid-Install-blue?logo=fdroid)](https://f-droid.org/packages/com.newoether.agora/)
&nbsp;&nbsp;
[![Google Play](https://img.shields.io/badge/Google_Play-Install-blue?logo=google-play)](https://play.google.com/store/apps/details?id=com.newoether.agora)
&nbsp;&nbsp;
[![GitHub Releases](https://img.shields.io/badge/GitHub-Releases-blue?logo=github)](https://github.com/newo-ether/Agora/releases)
&nbsp;&nbsp;
[![Agora Desktop for Windows x64](https://img.shields.io/badge/Windows_x64-Agora_Desktop-0078D4)](https://github.com/newo-ether/AgoraDesktop/releases/latest)

Agora is an open-source Android client for using your own model accounts and endpoints. It stores conversations locally, sends model requests directly to the selected provider, supports non-linear message branches and Context Compact, and can extend agent runs with MCP, automation, search, memory, local models, and remote shell tools.

### Continue a conversation on Windows

[**Download Agora Desktop for Windows x64**](https://github.com/newo-ether/AgoraDesktop/releases/latest) to pick up a chat on your PC, including branches, tool history and attachments. Device Sync connects one Android device and one Windows PC directly over a private network with end-to-end encryption.

Open **Settings → Device Sync** on both devices. Choose **Pair Device** on Windows, scan the QR code on Android and compare the codes before approving. Turn on **Sync Chat** for an existing conversation, or enable **Sync New Chats** on either device for future chats created there. Both devices need to be reachable for changes to transfer.

[Desktop setup and source code](https://github.com/newo-ether/AgoraDesktop)

## Screenshots

<table>
<tr>
<td width="33%"><img src="assets/screenshot_1.jpg?v=20261214" alt="Chat" width="100%"/></td>
<td width="33%"><img src="assets/screenshot_2.jpg?v=20261214" alt="Conversations" width="100%"/></td>
<td width="33%"><img src="assets/screenshot_3.jpg?v=20261214" alt="Settings" width="100%"/></td>
</tr>
</table>

## Features

- **Providers:** OpenAI, ChatGPT Account, Anthropic, Google Gemini, DeepSeek, DeepSeek Account, Qwen/DashScope, OpenRouter, OpenCode Go, Command Code, Groq, Ollama and Local llama.cpp. Custom endpoints support OpenAI-compatible, Google and Anthropic protocols.
- **Remote:** Connect to [Filo](https://github.com/newo-ether/filo) for Codex and Claude sessions. View native history, answer pending questions and follow reported plans and goals. Controls vary by session.
- **Voice calls:** Streaming speech detection, transcription and read-aloud with interruption handling.
- **Tree-structured conversations:** edit or regenerate earlier messages without discarding alternative branches.
- **Plan:** track one Goal and a Todo checklist per conversation. Open either capsule to see details. Settings → Plan controls each tool and whether the latest Compact summary carries the plan into the next request.
- **Prompt templates:** insert variables as inline chips or switch to plain text with double braces. The default memory catalog lists saved names and descriptions when access is enabled.
- **Token-budget context:** 4K–1M estimated-token budgets and non-destructive Compact capsules that retain a verbatim recent suffix.
- **Agentic tools:** web search, memory, past-conversation RAG, image generation, MCP servers, Tasks/Loops, remote shell/files, durable Conch jobs, and a Linux sandbox with Alpine, Debian, and Ubuntu in both Play and F-Droid builds.
- **Local intelligence** — Import your own GGUF or choose Recommended Models during setup or in a new local model editor. Downloads show size, license and source before you start. Agora verifies the file before use. Vision needs a compatible projector.
- **Message Navigation** — In Android chat and Remote, scroll to reveal the top, previous user message, next user message and bottom buttons. Hide them in Settings → Appearance. More → Message Navigation opens the full-screen index of both sides of the conversation. Very long messages open in a searchable reader.
- **Portable data:** versioned `.agora` ZIP archives, ChatGPT/Claude imports, and scheduled backups that reuse unchanged conversations and media from a compatible archive.
- **Customizable UI:** Material 3 themes, fonts, haptics, thinking/tool presentation, and 12 explicit interface languages plus system default.

Conch application-layer encryption is enabled when an API key is configured. A blank-key Conch endpoint sends plain JSON and should use HTTPS. External providers and tools receive only the data needed for the feature you invoke; see the privacy documentation for the full boundary.

## Documentation

- 📖 **[User Manual](https://newo-ether.github.io/Agora/)** — 28 maintained manual pages covering setup, providers, Context Compact, MCP, automation, tools, privacy, and data management.
- 🏗️ **[Architecture Guide](ARCHITECTURE.md)** — current runtime, persistence, providers, tools, and data flows.
- 🧰 **[Development documentation](development/documentation-maintenance.md)** — internal contracts, baselines, and documentation-maintenance policy.

Public manuals live under `docs/<locale>/`. Internal engineering documents live under `development/`.

## Getting Started

1. Install Agora and open **Settings** from the conversation drawer.
2. Add credentials under **Providers**.
3. Sync and enable models under **Models**.
4. Select a model from the chat bottom bar and send a message.

See the [Getting Started manual](https://newo-ether.github.io/Agora/getting-started/).

### Build from source

The current project targets Android SDK 36 and uses JDK 21 in its repository workflow. Install Android Studio plus the required SDK/NDK components, then use the root project scripts and instructions.

## Tech stack

Kotlin, Jetpack Compose Material 3, Coroutines/Flow, Room, DataStore, OkHttp/SSE, `kotlinx.serialization`, Android NDK/CMake, llama.cpp, Coil, and Markdown/LaTeX rendering.

## Privacy

Agora does not relay chat completions or run general analytics. Conversations remain in app-managed local storage, while configured providers and tools are contacted directly when used. Optional update checks and explicitly submitted ratings have documented network destinations. After a crash, one report is kept locally and is sent only if the user confirms on the next launch; it contains diagnostics but no conversation text or credentials. Secret settings normally use an Android Keystore AES-GCM envelope, but legacy values and a deliberate encryption-failure fallback can remain plaintext in DataStore; exported secrets are also unencrypted inside a selected `.agora` archive.

Read [Privacy & Security](https://newo-ether.github.io/Agora/privacy/) and the repository [Privacy Policy](PRIVACY.md).

## Contributing and license

Contributions are welcome through issues and pull requests. By submitting a pull request you agree that your contribution is licensed under the license in effect when it is merged.

**Current license: [GNU General Public License v3.0](LICENSE).** This applies to Agora v2.2.0 and later.

**Historical releases:** v2.1.0 and earlier remain available under their [original MIT License](https://github.com/newo-ether/Agora/blob/9fc92fc3518c880158111ae1e9534ed8ffd09c6d/LICENSE). These licenses apply to different versions; the current project is not offered under a choice of MIT or GPL.

For GPL releases, redistributors must keep the copyright and license notices, state that they changed the files, and make the complete corresponding source available under the same license. The Agora name, logo, and screenshots are not covered by the code license, and modified builds must not imply that they are official or endorsed.

Bundled third-party payloads keep their own licenses. The Termux bootstrap and toolchain that Agora provisions (see `build-proot.sh` and `thirdparty/`) include GPLv3 components, and their corresponding source is available from the upstream projects they come from.
