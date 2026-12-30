# Fournisseurs d’API { #api-providers }

Ouvrez **Paramètres → Fournisseurs**, puis sélectionnez un fournisseur pour modifier son point de terminaison, son protocole, ses informations d'identification ou ses modèles locaux.

## Fournisseurs intégrés { #built-in-providers }

Agora Inclut les configurations pour OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode Go, Command Code, Groq, Ollama et locaux. Les catalogues de fournisseurs et le comportement des terminaux peuvent changer indépendamment de l'application.

Pour un fournisseur distant, le champ URL de base affiche sa valeur par défaut intégrée lorsqu'aucune annulation n'est stockée. Les fournisseurs sans point de terminaison intégré peuvent afficher un espace réservé. Un remplacement vide revient à la valeur par défaut du fournisseur là où il en existe une. Les modifications d'URL de base sont enregistrées automatiquement après une pause de 500 ms ; Il n'y a pas d'action de sauvegarde distincte.

### Connexion au compte { #account-sign-in }

Choisissez **Compte ChatGPT** ou **Compte DeepSeek** pour vous connecter avec le service correspondant. ChatGPT Le compte utilise toujours l'API des réponses. Les modèles disponibles, les niveaux de réflexion et les niveaux de service dépendent du fournisseur et du modèle. **Rapide** Change le niveau de service séparément de l'effort de réflexion.

## Fournisseurs personnalisés { #custom-providers }

Un point de terminaison personnalisé peut utiliser un protocole compatible OpenAI, Google ou Anthropic. Configurez son URL et son protocole de base pour qu'ils correspondent au serveur. La synchronisation des modèles suit le protocole sélectionné et les modèles peuvent toujours être ajoutés manuellement lorsque la découverte n'est pas disponible.

**Responses API** Bascule des achèvements de chat au point de terminaison `/responses` du fournisseur. Il est disponible pour le fournisseur OpenAI intégré et les fournisseurs personnalisés à l'aide du protocole compatible OpenAI.

## Clés API { #api-keys }

Un fournisseur peut stocker plusieurs clés API nommées. Sélectionnez le bouton radio à côté d'une touche pour le rendre actif pour ce fournisseur. Les clés peuvent être ajoutées, modifiées ou supprimées indépendamment.

Les clés API sont stockées dans les préférences plutôt que dans la base de données de conversations de salle. `SecretCrypto` Applique normalement une enveloppe Android Keystore AES-256-GCM, mais le texte en clair reste lisible et l'échec du cryptage revient au texte en clair plutôt qu'en perdant la valeur. Les demandes envoient les informations d'identification actives uniquement à la destination configurée en cas de besoin. Étant donné que l'URL de base détermine le serveur contacté, vérifiez soigneusement les points de terminaison personnalisés.

## Mise en cache des invites OpenAI { #openai-prompt-caching }

Le compte OpenAI et le compte ChatGPT envoient le même ID de conversation que `prompt_cache_key` dans les tours et les appels d'outils ordinaires. Sur un point de terminaison compatible avec OpenAI personnalisé, utilisez **Avancé → Cache** pour contrôler cette clé. Le désactiver omet la clé et conserve le format de message système habituel du point de terminaison.

Pour GPT-6.2 et versions ultérieures, Agora place des conseils réutilisables au début en tant que message de développeur. Les points de terminaison personnalisés avec OpenAI et Cache-Enabled utilisent cette mise en page sur les deux API. Le service décide du nombre de jetons qu'il peut réutiliser. Les modifications apportées au modèle, aux outils ou aux premières instructions peuvent réduire les lectures de cache. Voir [Mise en cache des invites OpenAI](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Cache { #anthropic-cache }

Pour le fournisseur Anthropic intégré et les fournisseurs personnalisés utilisant le protocole Anthropic, **Avancé** s'affiche sous les clés API. **Cache** est activé par défaut. Tant qu'il est activé, **Durée du cache** offre **5m** et **1h**, avec **1h** sélectionné par défaut. Chaque fournisseur enregistre les modifications immédiatement.

Désactiver le cache omet le marqueur de demande `cache_control` de niveau supérieur d'Agora et conserve la durée sélectionnée pour plus tard. Il ne désactive pas la mise en cache ajoutée par un relais. Associez la durée à votre politique de relais ou désactivez le marqueur d'Agora lorsque le relais gère la mise en cache. La modification d'un fournisseur personnalisé vers un autre protocole masque ces contrôles sans effacer leurs valeurs.

## Modèles locaux { #local-models }

Le fournisseur **Local** importe des modèles de chat à partir de fichiers GGUF. Chaque entrée a un ID de modèle et un alias, la taille du contexte, la température, le haut P et le paramètre de jeton de sortie maximum. Un projecteur de vision (`.mmproj`) en option ajoute un support de vision et est affiché sur la ligne du modèle.

Utilisez **Conservation du modèle inactif** sous Avancé pour choisir la durée pendant laquelle un modèle local inutilisé reste chargé avant qu'Agora ne le décharge. La suppression d'une entrée locale supprime le modèle et les copies du projecteur appartenant à l'application. Lorsqu'une modification remplace ou supprime un projecteur, Agora supprime l'ancienne copie du projecteur.

Les exportations facultatives peuvent inclure des secrets de fournisseur, mais ces secrets ne sont pas cryptés dans l'archive. Voir [Modèles](models.md), [Modèles locaux](local-model.md), [Importation et exportation](import-export.md) et [Confidentialité et sécurité](privacy.md).
