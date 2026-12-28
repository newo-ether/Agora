# Recherche web { #web-search }

Ouvrez **Paramètres → Recherche web** pour choisir un backend de recherche et un nombre de résultats.

Si le fournisseur prend en charge son propre service de recherche, vous pouvez également l'utiliser à partir du champ de message. **Recherche OpenAI** Utilise les réponses, y compris le compte ChatGPT. **Recherche DeepSeek** est disponible pour le compte DeepSeek et DeepSeek. **Recherche Google** Utilise Gemini Mise à la terre. Chaque commutateur étiqueté contrôle la recherche de ce fournisseur séparément de l'outil General **Recherche web**.

## Fournisseurs { #providers }

Agora Prend en charge Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG et DuckDuckGo. La plupart nécessitent des informations d'identification ; SearXNG nécessite l'URL d'instance. DuckDuckGo et EXA fonctionnent sans clé API. Par défaut, Agora essaie d'extraire les résultats de DuckDuckGo. EXA propose un point de terminaison MCP public qui ne nécessite aucune clé.

La recherche sur le Web est activée par défaut. Le nombre de résultats par défaut est de 5 et peut être défini de 1 à 10.

## DeepSeek { #deepseek }

La recherche indépendante de DeepSeek nécessite une [clé API](https://platform.deepseek.com/api_keys). Saisissez une clé de recherche ou activez **Utiliser la clé DeepSeek enregistrée** pour réutiliser la clé active du fournisseur DeepSeek. La clé de recherche reste enregistrée. Si la clé du fournisseur devient indisponible, désactivez cette option pour réutiliser la clé de recherche. La connexion à un compte DeepSeek ne remplace pas la clé API.

## Exa { #exa }

Exa est une API de recherche neuronale qui renvoie des surbrillances de page plutôt que des extraits simples. La requête est envoyée à la fois sous la forme du texte de recherche et de l'objectif de classement, et les faits saillants de chaque résultat deviennent la description que le modèle voit.

- Les recherches **Sans clé.** accèdent au point de terminaison public MCP (`https://mcp.exa.ai/mcp`) de Exa en tant qu'appel d'outil `web_search_exa`, qui n'a pas besoin d'informations d'identification. Le point de terminaison répond en tant que flux d'événements dont le bloc de texte est listant `Title:`, `URL:`, `Published:`, `Author:` et `Highlights:` pour chaque résultat, séparé par `---`.
- **Avec une clé.** Une clé de [dashboard.exa.ai](https://dashboard.exa.ai) bascule ce fournisseur vers le point de terminaison REST facturé (`https://api.exa.ai/search`) avec `x-api-key`, demandant `highlights` du contenu directement en tant que JSON.

Les deux chemins de passage des résultats sont localisés sur le nombre configuré.

## Flux de données { #data-flow }

Les requêtes sont envoyées directement au fournisseur de recherche sélectionné. Les extraits et les liens renvoyés peuvent être stockés dans la conversation en tant que données d'outil et envoyés au modèle de chat pendant la boucle agentic. Les politiques, les quotas et la disponibilité des fournisseurs sont externes à Agora et peuvent changer.

Voir [Appels d’outils](tools.md) et [Confidentialité et sécurité](privacy.md).
