# Embeddings und RAG { #embedding-rag }

Einbettungsmodelle konvertieren Konversationstext in Vektoren, die von der semantischen Konversationssuche verwendet werden. Konfigurieren Sie sie unter **Einstellungen → Unterhaltungssuche**.

## Anbieter und Presets { #providers-and-presets }

Die verfügbaren Voreinstellungen umfassen derzeit:

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral: `mistral-embed`
- Reise-KI: `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: OpenAI-Einbettung von Modellrouten
- Ollama, ein lokales Einbettungsmodell oder ein benutzerdefinierter Endpunkt

Remote-Einbettungen Verwenden Sie die Anmeldeinformationen und die Basis-URL, die für den ausgewählten Anbieter konfiguriert wurden. Der zur Einbettung gesendete Text verlässt daher das Gerät für diesen Anbieter. Lokale Einbettungen bleiben auf dem Gerät.

## RAG Steuerung { #rag-controls }

- Kontextbereich: 4–32 Konversationsschritte, in 4-Schritten
- Ergebniszählung: 5–30, in 5-Schritten
- Ähnlichkeitsschwelle: 0–1 (Standard 0,5)

Wenn Sie das Einbettungsmodell ändern, müssen vorhandene indizierte Inhalte erneut eingebettet werden, bevor die Ergebnisse vollständig sind. Siehe [Unterhaltungen durchsuchen](search.md) und [Datenschutz und Sicherheit](privacy.md).
