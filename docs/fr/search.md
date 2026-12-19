# Rechercher des conversations { #conversation-search }

Ouvrez **Paramètres → Recherche de conversations** pour configurer un mot-clé et un accès sémantique aux conversations précédentes.

## Accès { #access }

**Accéder aux conversations passées** est activé par défaut. Désactivez-le pour empêcher l'outil de recherche de conversation du modèle de récupérer le contenu de la conversation antérieure. Les autorisations Active-Memory et Saved-Memory sont configurées séparément.

## Mise en cache { #caching }

**Mettre en cache automatiquement les nouveaux messages** est activé par défaut. Avec un modèle d'intégration actif, Agora indexe les messages consultables récemment persistants. Lorsque vous changez le modèle d'intégration active, il remplit également les intégrations de messages manquantes du modèle alors que le cache automatique est activé.

Lorsque la mise en cache automatique est désactivée, les nouveaux messages restent non mis en cache jusqu'à ce que vous commenciez la mise en cache manuellement. **Afficher la notification des messages non mis en cache** n'est visible que dans cet état et contrôle les rappels qui peuvent offrir une action **Mettre en cache**.

## Méthodes de recherche { #search-methods }

Choisissez **Mot-clé** ou **Sémantique (RAG)** indépendamment pour :

- **Méthode de recherche du modèle**, utilisé par les appels d'outils modèles ;
- **Méthode de recherche manuelle**, utilisé par la barre de recherche dans le tiroir de conversation.

La recherche sémantique ne peut être sélectionnée tant qu'au moins un modèle d'intégration est configuré. La recherche par mot-clé ne nécessite pas de cache d'intégration.

## Intégrer des modèles { #embedding-models }

Ajoutez des points de terminaison d'intégration à distance ou importez des modèles d'intégration GGUF locaux. Un modèle est actif à la fois. Chaque ligne indique si le modèle est local ou distant et combien de messages consultables sont mis en cache pour cela.

Pour la recherche de texte local, **Modèles recommandés** propose EmbeddingGemma 300M, EmbeddingGemma 2 et Qwen3 Embedding 0.6b. Téléchargez un modèle dans sa ligne, enregistrez le brouillon, puis choisissez le modèle actif.

Utilisez **Cache** pour remplir les intégrations manquantes. Un cache en file d'attente sans aucun total digne de confiance affiche **Chargement**. Une fois que le travail commence, la ligne indique le nombre restant d'une génération et la progression déterminée jusqu'à ce que le décompte final et le rafraîchissement du grand livre se terminent. Un travailleur défaillant conserve son dernier décompte fiable et offre **Réessayer**. L'achèvement réussi s'installe directement à **Remettre en cache**, ce qui demande une confirmation avant de reconstruire le cache de ce modèle. La modification du modèle actif peut également remplir les entrées manquantes lorsque le cache automatique est activé.

Pour suspendre l'indexation, choisissez **Arrêter** dans le menu à trois points du modèle ou dans sa section de cache. Cela conserve les vecteurs existants et met en pause le travail automatique pour ce modèle sur cet appareil. Les autres modèles et les préférences globales de cache automatique sont inchangés. Utilisez **Cache** pour reprendre ou **Remettre en cache** pour reconstruire.

Les modèles d'intégration à distance reçoivent le texte qui doit être intégré. Les métadonnées d'index et de cache sont stockées localement.

## Récupération avancée { #advanced-retrieval }

Configurer :

- Une plage de contexte de 4 à 32 étapes de conversation ;
- 5 à 30 résultats renvoyés ;
- Un seuil de similarité de 0 à 1 (par défaut 0,5).

Voir [Plongements et RAG](embedding.md), [Mémoire et cache](memory.md) et [Confidentialité et sécurité](privacy.md).
