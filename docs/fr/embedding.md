# Plongements et RAG { #embedding-rag }

Les modèles d'intégration convertissent le texte de la conversation en vecteurs utilisés par la recherche de conversation sémantique. Configurez-les sous **Paramètres → Recherche de conversations**.

## Fournisseurs et préréglages { #providers-and-presets }

Les préréglages disponibles incluent actuellement :

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral : `mistral-embed`
- Voyage AI : `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter : OpenAI Intégration des itinéraires de modèles
- Ollama, un modèle d'intégration local ou un point de terminaison personnalisé

Les intégrations distantes utilisent les informations d'identification et l'URL de base configurées pour le fournisseur sélectionné. Le texte envoyé pour l'intégration laisse donc l'appareil pour ce fournisseur. Les intégrations locales restent sur l'appareil.

## RAG Contrôles { #rag-controls }

- Plage de contexte : 4 à 32 étapes de conversation, par étapes de 4
- Nombre de résultats : 5 à 30, par étapes de 5
- Seuil de similarité : 0–1 (par défaut 0,5)

La modification du modèle d'intégration peut nécessiter une nouvelle intégration du contenu indexé existant avant que les résultats ne soient terminés. Voir [Rechercher des conversations](search.md) et [Confidentialité et sécurité](privacy.md).
