# API Providers

Open **Settings → Providers**, then select a provider to edit its endpoint, protocol, credentials, or local models.

## Built-in Providers

Agora includes configurations for OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode Go, Groq, Tinfoil, Ollama, and Local models. Provider catalogs and endpoint behavior can change independently of the app.

For a remote provider, the Base URL field shows its effective built-in default when no override is stored. Providers without a built-in endpoint may show a placeholder instead. A blank override resolves back to the provider default where one exists. Base URL edits save automatically after a 500 ms pause; there is no separate Save action.

**Tinfoil** uses an attested, end-to-end protected connection. Agora verifies the Tinfoil router before sending a request and pins the connection to the attested TLS key, so the API key, prompt, and response travel only to the verified service. Tinfoil requires Android 10 or later.

### Account sign-in

Choose **ChatGPT Account** or **DeepSeek Account** to sign in with the corresponding service. ChatGPT Account always uses the Responses API. Available models, thinking levels and service tiers depend on the provider and model. **Fast** changes the service tier separately from thinking effort.

## Custom Providers

A custom endpoint can use an OpenAI-compatible, Google, or Anthropic protocol. Configure its Base URL and protocol to match the server. Model synchronization follows the selected protocol, and models can still be added manually when discovery is unavailable.

**Responses API** switches from Chat Completions to the provider's `/responses` endpoint. It is available for the built-in OpenAI provider and custom providers using the OpenAI-compatible protocol.

## API Keys

A provider can store multiple named API keys. Select the radio button beside one key to make it active for that provider. Keys can be added, edited, or deleted independently.

API keys are stored in preferences rather than the Room conversation database. `SecretCrypto` normally applies an Android Keystore AES-256-GCM envelope, but legacy plaintext remains readable and encryption failure falls back to plaintext rather than losing the value. Requests send the active credential only to the configured destination when needed. Because the Base URL determines the server contacted, verify custom endpoints carefully.

## OpenAI prompt caching

OpenAI and ChatGPT Account send the same conversation ID as `prompt_cache_key` across ordinary turns and tool calls. On a custom OpenAI-compatible endpoint, use **Advanced → Cache** to control this key. Turning it off omits the key and keeps the endpoint's usual system message format.

For GPT-6.2 and later, Agora places reusable guidance at the beginning as a developer message. OpenAI and cache-enabled custom endpoints use this layout on both APIs. The service decides how many tokens it can reuse. Changes to the model, tools or early instructions can reduce cache reads. See [OpenAI prompt caching](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Cache

For the built-in Anthropic provider and custom providers using the Anthropic protocol, **Advanced** appears below API Keys. **Cache** is on by default. While enabled, **Cache Duration** offers **5m** and **1h**, with **1h** selected by default. Each provider saves changes immediately.

Turning Cache off omits Agora's top-level `cache_control` request marker and retains the selected duration for later. It does not disable caching added by a relay. Match the duration to your relay policy, or turn off Agora's marker when the relay manages caching. Changing a custom provider to another protocol hides these controls without erasing their values.

## Local Models

The **Local** provider imports chat models from GGUF files. Each entry has a model ID and alias, context size, temperature, Top P, and maximum output-token setting. An optional vision projector (`.mmproj`) adds vision support and is shown on the model row.

Use **Model Idle Retention** under Advanced to choose how long an unused local model stays loaded before Agora unloads it. Deleting a local entry removes the app-owned model and projector copies. When an edit replaces or removes a projector, Agora removes the old projector copy.

Optional exports can include provider secrets, but those secrets are unencrypted inside the archive. See [Models](models.md), [Local Models](local-model.md), [Import & Export](import-export.md), and [Privacy & Security](privacy.md).
