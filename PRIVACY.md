# Privacy Policy

**Last updated: August 10, 2026**

Agora is a BYOK Android client. It does not operate a relay for chat completions: model requests go from your device to the provider or endpoint you configure.

## Local data

Conversations, message trees, tasks, loops, memories, prompts, attachments, tool media, settings, and imported models are stored in app-managed databases/files on the device. Secret settings normally use an AES-256-GCM envelope backed by the Android Keystore. Legacy values are accepted as plaintext, and encryption failure deliberately falls back to plaintext rather than losing the value, so device storage protection remains important.

Clearing app data or uninstalling removes app-managed data unless Android backup or a user-created export preserves it.

## Network destinations

Data leaves the device only through features you use:

- messages and attachments go to the selected AI provider;
- title, transcription, image-generation, and embedding requests go to their selected providers;
- search queries go to the selected web-search service;
- MCP calls go to enabled MCP servers;
- Conch and SSH operations go to configured remote devices;
- Remote sends session requests, answers and selected uploads to the configured Filo computer. History and requested images travel back to the device;
- OpenAI and ChatGPT Account receive the conversation ID as a prompt cache key. Custom OpenAI-compatible endpoints receive it when their cache switch is on;
- when a duplex Voice Chat first needs Smart Turn, Agora requests the public model from Pipecat on Hugging Face and caches it on the device. The download sends no audio or conversation content. Voice detection works without it. Missing or damaged files are retried on a later call;
- release metadata can be checked when the app starts, at most once per day;
- the optional rating form sends only the rating, name, email, and comment you explicitly submit to `https://newoether.com/api/rating`;
- after a crash, one pending report is stored locally and the next launch asks whether to send it to `https://newoether.com/crash`. It contains the stack trace, app/Android version, device manufacturer/model, timestamp, and bounded diagnostic event tags, but no conversation text, credentials, or device identifiers.

Crash reports are never submitted automatically. Agora does not include a general analytics path. Third-party endpoints have their own privacy and retention policies.

## Backups and exports

A `.agora` export is a ZIP archive. If you explicitly include API keys or other secrets, those values are unencrypted inside the archive. Protect and delete exported copies as appropriate.

## Transport and proxy

The configured proxy applies to Agora's shared HTTP-client traffic, not direct SSH, local inference, or processes inside the Alpine sandbox. Conch application-layer encryption requires an API key; a blank-key endpoint uses plain JSON and relies on HTTPS for transport confidentiality.

## Permissions

- **Internet**: provider, search, MCP, update, rating, and remote HTTP connections.
- **Notifications / foreground service**: ongoing generation, automation, and user-visible completion behavior.
- **Files and media**: only when you select/import attachments, models, backups, fonts, or shared sandbox storage.
- **Exact alarms**: optional automation scheduling where supported and explicitly enabled.

## Children, changes, and contact

Agora is not directed to children under 13. This policy may be updated with the repository/application. Questions can be opened at [github.com/newo-ether/Agora](https://github.com/newo-ether/Agora).
