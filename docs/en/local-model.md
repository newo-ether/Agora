# Local Models

Agora can import GGUF language models for on-device llama.cpp inference.

## Import

Open **Settings → Providers → Local** and import a GGUF file. Agora copies the model into app-managed storage; an optional multimodal projection file can be associated when supported. Imported models are enabled automatically and can be selected from **Settings → Models** or the chat model picker.

Choose **Recommended Models** in the local model editor or during setup. Tap the download icon to start. Tap the ring to pause, then resume with the play icon or remove the partial download with ×.

Choose from Qwen3.5 (0.8B, 2B, 4B), Gemma 4 (E2B IT, E4B IT) and MiniCPM5 (1B, 2B). On devices with limited memory, try Qwen3.5 0.8B or MiniCPM5 1B first. For Qwen3.5 and Gemma 4, select **mmproj** before downloading to include the matching vision projector for image input. The size and progress then cover both files. Leave it unchecked for text only.

## Configure and use

Model-specific context and generation capability depend on the GGUF and available device memory. Large context sizes and models require more RAM and may be slow or fail on constrained devices.

## Delete

Deleting an imported local model removes Agora's managed GGUF and associated projection file. It does not delete an unrelated source file outside Agora's managed storage.

Review [Models](models.md), [Generation](generation.md), and [Privacy & Security](privacy.md). The separate Alpine sandbox is F-Droid-only, but it is not required for llama.cpp model inference.
