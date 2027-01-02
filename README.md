<div align="center">
  <img src="app/src/main/assets/agora_transparent_large.png" alt="Agora" width="112" />

# Agora

**Work across your phone and computers with the AI models you choose.**

[![F-Droid](https://img.shields.io/badge/F--Droid-Install-blue?logo=fdroid)](https://f-droid.org/packages/com.newoether.agora/)
[![Google Play](https://img.shields.io/badge/Google_Play-Install-blue?logo=google-play)](https://play.google.com/store/apps/details?id=com.newoether.agora)
[![GitHub Releases](https://img.shields.io/badge/GitHub-Download_APK-blue?logo=github)](https://github.com/newo-ether/Agora/releases/latest)
[![GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

[Website](https://agora.newoether.com) · [User manual](https://newo-ether.github.io/Agora/) · [Watch the demo](https://youtu.be/P0p5PzROC0I) · [Agora Desktop for Windows](https://github.com/newo-ether/AgoraDesktop)

[![Support Agora on Afdian](https://img.shields.io/badge/Support_Agora-Afdian-7651D4?style=for-the-badge)](https://afdian.com/a/newoether)

</div>

<table>
<tr>
<td width="33%"><img src="assets/screenshot_1.jpg?v=20261214" alt="Conversation in Agora" width="100%" /></td>
<td width="33%"><img src="assets/screenshot_2.jpg?v=20261214" alt="Conversation drawer" width="100%" /></td>
<td width="33%"><img src="assets/screenshot_3.jpg?v=20261214" alt="Settings" width="100%" /></td>
</tr>
</table>

Agora is an open-source AI client for Android. Chat history lives on your device. Bring your own provider, connect to a server or run a GGUF model on the phone.

| From your phone | What you can do |
| --- | --- |
| **[Cross-device sync](#cross-device-sync)** | Pick up a Windows chat on Android with its branches, attachments and tool history. Switch models and keep going. |
| **[Multi-device shell access](#multi-device-shell-access)** | Ask one agent to check a render on your workstation, copy a preview to your file server and show it in chat. |
| **[Phone Use](#phone-use)** | Let the agent operate Android apps. With Shizuku it can work on a separate screen while you use yours. Available in the F-Droid and GitHub builds. |
| **[Remote Codex and Claude Code sessions](#remote-codex-and-claude-code-sessions)** | Step away from your computer, follow a coding session on your phone and send instructions back to the native client. |

Each feature has its own setup. **Pairing a PC does not grant shell access or control of a coding session.**

<img src="assets/feature_graphic.png" alt="Agora for Android" width="100%" />

[Get started](#getting-started) · [Conversations](#conversations-and-context) · [Agent tools](#agent-tools) · [Voice and media](#voice-and-media) · [Privacy](#data-and-privacy) · [Build](#build-from-source)

## Cross-device sync

Pair **one Android phone and one Windows PC** over a private network. The devices exchange selected data directly with end-to-end encryption. If you continue a chat offline on both devices, you can switch between the two replies as branches after reconnecting.

1. Install [Agora Desktop for Windows x64](https://github.com/newo-ether/AgoraDesktop/releases/latest). Keep both apps up to date and open **Settings → Device Sync** on each.
2. Choose **Pair Device** on Windows. Scan the QR code on Android or paste the invitation. Approve only if every group of the verification code matches.
3. Choose **Sync Chat** on an existing conversation. **Sync New Chats** is off by default and applies only to new ordinary chats created on the device where you enable it. Keep Desktop running and Agora in the foreground on Android for transfers.

**Shared chats** include branches, tool history, eligible attachments, Compact summaries, plans and subagent conversations. Receiving a transcript does not start a job. Configure providers, credentials and tool permissions separately on each device.

**Libraries** are independent of chat sharing. Approve System Prompts, Skills, Saved Memories and Active Memory separately on both devices. Each enabled category includes existing entries, future edits and confirmed deletions. **Even a tool running in a private chat can change a shared library.** Review conflicting versions in Device Sync.

**Move to Trash** affects a shared conversation on both devices, with 30 days to restore it. Deleting individual messages or branches bypasses Trash. Use **Save a Local Copy** for an independent copy.

## Multi-device shell access

Open **[Settings → Shell](https://newo-ether.github.io/Agora/shell/)**. Give each target a distinct name and review its confirmation policy. A model with tool support can choose a different machine for each step of the same request.

> Check the latest render log on `Workstation`. If frame 120 finished, make a JPEG preview there, copy it to `File Server` and show it here. Leave the original untouched.

For this example, add both machines as [Conch](https://github.com/newo-ether/conch) hosts. The agent can read the log, run the workstation's image tools and transfer the JPEG directly through the file tools. You don't need Agora Desktop on either host.

| Target | What the agent can do |
| --- | --- |
| **Conch** | Run commands, monitor jobs, search and edit files, inspect images and transfer files across hosts. |
| **SSH** | Run commands and work with remote files using a password or private key. Verify and pin the host key. Durable jobs and `file_transfer` require a different target. |
| **[Local Sandbox](https://newo-ether.github.io/Agora/sandbox/)** | Run Linux tools on the phone in a PRoot environment. Choose Alpine, Debian or Ubuntu. Each distribution keeps its own packages and files. |

**Local Sandbox compatibility.** PRoot runs Linux programs on the Android kernel. Commands that need real root privileges, kernel modules or a full init system have [upstream limitations](https://github.com/termux/proot-distro#limitations). Each installed distribution has its own file-backed `/dev/shm` in app storage. See the [Android compatibility changes](thirdparty/patches/proot-android.patch) and [guest tests](scripts/native-tests/proot_guest.c).

**Long jobs.** With Local Sandbox or Conch, a foreground wait can expire while the command keeps running. Use the job ID to check output, wait longer or stop the job without running it twice.

**File transfers.** `file_transfer` copies one file of up to **1 GiB** between Local Sandbox and Conch, between Conch hosts or within one target. It keeps the source and verifies SHA-256 before publishing the destination. The model receives a receipt without the file bytes. Viewing the image is a separate tool call.

## Phone Use

**Install the [F-Droid build](https://f-droid.org/packages/com.newoether.agora/) or the [GitHub release APK](https://github.com/newo-ether/Agora/releases/latest).** The Google Play build excludes Phone Use.

Open **Settings → Tools → Phone Use**. Choose Accessibility, Shizuku or Root Access, grant the required permissions and set an app allowlist or blocklist. The agent can launch an allowed app, inspect the UI tree or a screenshot, tap, swipe and type. You can limit how many recent screenshots the model receives and stop control from the phone.

With Shizuku, **Background Screen** runs apps on a separate virtual display. For example, ask the agent to check a delivery status in a shopping app while you keep reading on the main screen. Tap the floating preview to watch it full screen.

## Remote Codex and Claude Code sessions

Open a coding session on your computer, then follow it from **Remote** on Android. The native client keeps the session and runs the work. You can use this without installing Agora Desktop or syncing an Agora chat.

1. Install [Filo](https://github.com/newo-ether/filo) on the Windows x64 computer running your coding tools. Choose the Windows account and the sources to connect.
2. In **Remote → Add Device**, enter the reachable service URL and the access token from the installer. Keep the token private.
3. Choose a source and open a session. Follow updates, review reported plans or answer pending questions where supported.

| Source | Available controls |
| --- | --- |
| **Codex Desktop** | Browse existing work, create a task when available and steer a running turn where the native client allows it. |
| **Codex CLI** | Open an existing session. A readable transcript may be read-only if another process owns the session. |
| **Claude Code** | Connect to an open session registered with the Filo integration. Send a prompt when idle or add a note for a later step while it runs. |
| **Claude Desktop** | Connect to an existing session on the **Code** surface. Chat and Cowork are excluded. |

Controls vary by session. History can be partial, especially for Claude sessions that were already open when the integration connected. The Remote screen only offers actions available through the selected source.

## Getting started

Install Agora from a store above or download the release APK for **Android 8.0 or later on ARM64**. Choose how you want to run your first model.

| Model source | Setup |
| --- | --- |
| API key or account | Open **Settings → Providers**. Enter a key or sign in. Under **Models**, sync the list or add a model manually, then enable it. |
| Your own server | Connect to Ollama or add a custom endpoint using the OpenAI, Anthropic or Google protocol. Use an address the phone can reach. On Android, `localhost` points to the phone. |
| On this phone | Choose **Recommended Models** during setup or import a GGUF under **Settings → Providers → Local**. For vision, add the matching `mmproj` if the model supports it. No cloud key is required for local inference. |

Pick a model in the chat bar and send a message. You can also share content from another app or select text and choose **Ask Agora**.

**Built-in connections** include OpenAI, Anthropic, Google Gemini, DeepSeek, Qwen (DashScope), Groq, OpenRouter, OpenCode Go and Ollama. Account sign-in is available for ChatGPT, DeepSeek and OpenCode. You can keep multiple keys, assign model aliases and adjust generation or reasoning settings where supported.

**On-device inference** uses llama.cpp. Check download size, license and source before downloading. Pause or resume model downloads, tune inference threads and KV cache precision, and set an idle unload time. Low Context Mode reduces tool overhead to Shell and Web Search, subject to their individual switches.

[Setup guide](https://newo-ether.github.io/Agora/getting-started/) · [Providers](https://newo-ether.github.io/Agora/provider/) · [Local models](https://newo-ether.github.io/Agora/local-model/)

## Conversations and context

- **Explore alternatives.** Edit an earlier message or regenerate a reply to create a branch. Switch between alternatives or fork a separate chat from any message. Queue another prompt while a response streams.
- **Find a turn.** Search your history or pin a chat. Use **More → Message Navigation** to jump to either side of a conversation, or open a long message in the searchable reader.
- **See what fits.** The chat bar estimates context usage, including instructions, tools and attachments. Choose a budget from 4K to 1M tokens and optionally dim messages outside it. The model's own limits still apply.
- **Keep a long thread going.** Run [Context Compact](https://newo-ether.github.io/Agora/context/) manually or automatically. Choose the summary model, prompt and number of recent messages to keep verbatim. The original history stays available.
- **Reuse instructions.** Edit system prompt templates with variable chips or plain text. Choose separate models for tasks such as title generation and image transcription.

## Agent tools

Choose which tool groups a conversation can use. The model can call tools over several turns, and you can inspect the calls and their results in the chat. Tool support depends on the selected model and endpoint.

| Capability | What you can do |
| --- | --- |
| **Plan and interaction** | Track a Goal and Todo list across branches. Let the model ask a question and either wait for your answer or continue with other work. |
| **Subagents** | Delegate a task to an isolated conversation with a model you allow. Follow its progress, send another instruction, collect the result or stop it. Set limits on concurrent and total subagents. |
| **[Memory](https://newo-ether.github.io/Agora/memory/) and [Skills](https://newo-ether.github.io/Agora/skills/)** | Put persistent context in Active Memory. Keep detailed notes in named memories and procedures in Markdown skills. With access enabled, the model can browse names and descriptions and read files on demand. |
| **[Conversation search](https://newo-ether.github.io/Agora/search/)** | Search past chats by keyword or meaning. Choose separate methods for your own searches and the model's. Semantic search uses [local or remote embeddings](https://newo-ether.github.io/Agora/embedding/). |
| **[Web search](https://newo-ether.github.io/Agora/web-search/)** | Search with DuckDuckGo, Brave, Kagi, Serper, Tavily, Exa, DeepSeek or SearXNG. Fetch page text and follow source citations in replies. |
| **[Model Context Protocol](https://newo-ether.github.io/Agora/mcp/)** | Connect Streamable HTTP or legacy SSE servers with custom headers. Control access per server and tool. The model can discover tools as needed. |
| **[Tasks and Loops](https://newo-ether.github.io/Agora/automation/)** | Save a prompt to run manually, once or on a recurring schedule, including cron. Use a Loop to revisit the same conversation at an interval with a cycle limit. Android power settings can delay background runs. |

## Voice and media

**Voice Chat** combines speech recognition and read-aloud. Interrupt a spoken reply to take the next turn, or use dictation and playback separately. Choose Android speech services, remote APIs or downloaded ONNX models for offline speech. The first duplex call downloads [Smart Turn v3.2 CPU](https://huggingface.co/pipecat-ai/smart-turn-v3) (Pipecat, BSD-2-Clause, 8.7 MB) in the background. Offline calls still use built-in voice detection. With live vision enabled, a camera or screen frame can accompany your spoken turn.

**Attachments** let you send images, select [PDF pages](https://newo-ether.github.io/Agora/pdf-import/) or sample still frames from a video. Use [image transcription](https://newo-ether.github.io/Agora/transcription/) to provide text descriptions to a model without vision. Configure [image generation and editing](https://newo-ether.github.io/Agora/image-generation/) separately with a compatible OpenAI or Gemini endpoint.

**Replies** can include Markdown, LaTeX, code, citations and playable media. Open an interactive HTML preview in the chat, including a page saved in Local Sandbox or on a Conch host. Adjust themes, fonts, haptics, language and how reasoning and tool activity appear.

## Browser access

**WebUI** lets you use the phone's running Agora instance from a browser. Set a password, enable HTTPS and verify the certificate fingerprint. A signed-in browser can read chats and submit requests without creating a separate synced copy.

## Data and privacy

Agora stores chat history locally and sends model requests directly to the provider you choose. Agora does not relay completions or run general analytics. A local chat model can still use network services if you enable them.

- **Review what leaves the device.** Requests may include history, memories, attachments, screenshots and tool results. Remote embedding and speech services receive the text or audio they process. Review proxy bypass rules for local services.
- **Limit access.** Shell commands run with the target account's permissions. A Conch API key enables application-layer encryption. Without one, Conch sends plain JSON and relies on HTTPS for confidentiality. Use WebUI only on trusted networks.
- **Back up deliberately.** [Import or export](https://newo-ether.github.io/Agora/import-export/) selected data in `.agora` ZIP archives, schedule backups that reuse unchanged data, or import ChatGPT and Claude histories. Exported secrets are unencrypted inside the archive. Android normally protects secret settings with Keystore-backed AES-GCM, but legacy values and an encryption-failure fallback can leave plaintext in DataStore.

Inspect request and token activity in **Settings → Usage**. Update checks can contact external services. Ratings and crash reports are sent only when you submit them. See [Privacy & Security](https://newo-ether.github.io/Agora/privacy/) and the [Privacy Policy](PRIVACY.md).

## Build from source

Agora uses Kotlin and Jetpack Compose with Room, DataStore and native Android components. Clone with submodules and install GNU `patch` for the PRoot build. The [CI workflow](.github/workflows/build.yml) uses JDK 21, Android SDK 36 and NDK `28.2.13676358`. For the F-Droid release build on Linux, set `ANDROID_HOME` to your SDK and follow the workflow's native build steps before Gradle.

```sh
git clone --recurse-submodules https://github.com/newo-ether/Agora.git
cd Agora
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash .github/build-sherpa-aar.sh
bash build-proot.sh
bash gradlew assembleFdroidRelease
```

Local and CI builds use the same pinned Sherpa source and the Microsoft Android ONNX Runtime
from Maven Central. The legacy static AAR is incompatible. On Linux, run
`bash .github/fetch-sherpa-aar.sh` to reuse a verified build or rebuild it when the inputs change.
On Windows, run `pwsh -File .github/prepare-sherpa.ps1` with a Linux SDK in WSL
(including Android 34 and NDK 28.2.13676358). The first build needs network access.
The app checks the shared library dependency before building.

The APK goes under `app/build/outputs/apk/fdroid/release/`. Without a release keystore in `local.properties`, Gradle signs the build with the debug key.

[Architecture](ARCHITECTURE.md) · [Development contracts](development/README.md) · [Manual sources](docs/en/) · [Documentation maintenance](development/documentation-maintenance.md)

## Support

**[Support Agora on Afdian](https://afdian.com/a/newoether)** to help fund development of the Android app.

## Contributing and license

Contributions are welcome through issues and pull requests. By submitting a pull request you agree that your contribution is licensed under the license in effect when it is merged.

**Current license: [GNU General Public License v3.0](LICENSE).** This applies to Agora v2.2.0 and later.

**Historical releases:** v2.1.0 and earlier remain available under their [original MIT License](https://github.com/newo-ether/Agora/blob/9fc92fc3518c880158111ae1e9534ed8ffd09c6d/LICENSE). These licenses apply to different versions; the current project is not offered under a choice of MIT or GPL.

For GPL releases, redistributors must keep the copyright and license notices, state that they changed the files, and make the complete corresponding source available under the same license. The Agora name, logo, and screenshots are not covered by the code license, and modified builds must not imply that they are official or endorsed.

Bundled third-party payloads keep their own licenses. The Termux bootstrap and toolchain that Agora provisions (see `build-proot.sh` and `thirdparty/`) include GPLv3 components, and their corresponding source is available from the upstream projects they come from.
