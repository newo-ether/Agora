# Questions fréquentes { #frequently-asked-questions }

## Les requêtes de discussion passent-elles par un serveur d’Agora ? { #does-agora-operate-a-chat-relay }

Non. Les conversations sont stockées localement et les demandes de chat vont du périphérique au fournisseur ou au point de terminaison que vous configurez. Agora effectue d'autres requêtes réseau facultatives/directes, par exemple des vérifications de mise à jour, des évaluations soumises explicitement ou des rapports de plantage, une recherche sur le Web, un MCP, des intégrations, des services d'images et un shell distant. Voir [Confidentialité et sécurité](privacy.md).

## Où sont stockées les clés API ? { #where-are-api-keys-stored }

Les paramètres secrets utilisent normalement une enveloppe AES-256-GCM soutenue par le magasin de clés Android. Les valeurs héritées sont acceptées comme du texte brut, et l'échec du cryptage revient délibérément au texte brut plutôt que de perdre la valeur. Si vous incluez des secrets dans une sauvegarde, ils ne sont également pas cryptés dans cette archive ; Protégez l'appareil et le fichier en conséquence.

## Quelles langues d'interface sont disponibles ? { #which-interface-languages-are-available }

Système par défaut plus anglais, arabe, allemand, espagnol, français, japonais, coréen, portugais brésilien, russe, vietnamien, chinois simplifié et chinois traditionnel. Le manuel Web peut revenir à l'anglais lorsqu'une traduction maintenue n'est pas disponible.

## Pourquoi un modèle n’apparaît-il pas ? { #why-is-a-model-missing }

Ouvrez **Paramètres → Modèles**, synchronisez les fournisseurs et activez le modèle. Des modèles personnalisés peuvent également être ajoutés manuellement. Les informations d'identification du fournisseur et les URL de base doivent être valides.

## Quel est l’effet de Compact sur l’historique de la conversation ? { #how-does-compact-affect-my-history }

Compact indique jusqu’où la conversation a été résumée et conserve les messages d’origine. Comme pour les autres générations, les messages envoyés pendant la création du résumé sont mis en attente. Supprimer la capsule rétablit la limite précédente sans effacer le contenu de la conversation. Voir [Contexte](context.md).

## Conch utilise-t-il toujours le chiffrement de bout en bout ? { #is-conch-always-end-to-end-encrypted }

Uniquement lorsque le périphérique Conch a une clé API. Les requêtes Conch authentifiées utilisent son échange de clé signé et son protocole de requête crypté. Un serveur à clé vierge accepte JSON simple au niveau de la couche d'application, ne s'appuyant que sur HTTPS si son URL utilise HTTPS. Voir [Terminal distant (Conch)](shell.md).

## Le bac à sable Alpine est-il disponible dans toutes les versions ? { #are-local-models-available-in-every-build }

La disponibilité du bac à sable Alpine dépend de la version de l'application. La version distribuée via F-Droid inclut les fonctions du bac à sable de ce manuel. La version Google Play ne les inclut pas.

## Comment sauvegarder des données ? { #how-do-i-back-up-data }

Utilisez **Paramètres → Importation et exportation**. Le fichier `.agora` est une archive zip, avec des catégories sélectionnables et des secrets facultatifs. Voir [Importation et exportation](import-export.md).
