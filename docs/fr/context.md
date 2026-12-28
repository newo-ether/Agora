# Contexte { #context }

Les paramètres de contexte contrôlent la quantité d'historique de conversation disponible pour chaque génération et ce que fait Agora lorsque cet historique approche du budget de jeton configuré.

## Fenêtre de contexte { #context-window }

La limite globale se mesure en jetons. Les valeurs proposées vont de **4K** à **1M**. La valeur initiale est de **256K**.

Le budget comprend la demande Visible du fournisseur : instructions système, définitions d'outils activées, texte de pièce jointe ou transcription d'images stockées, et la branche de conversation sélectionnée. Agora estime ces coûts localement, puis conserve les derniers messages complets qui conviennent. Un tour d'appel complet d'outils n'est jamais divisé.

L'indicateur de contexte dans la barre inférieure du chat indique l'utilisation estimée. L'estimation peut différer de la comptabilité finale des jetons du fournisseur, car les tokenizers et le formatage côté fournisseur varient.

La fenêtre définie dans les paramètres avancés de la conversation est prioritaire. Sinon, Agora utilise la valeur enregistrée dans l’éditeur du modèle. Videz le champ pour rétablir la détection automatique. Si Agora ne reconnaît pas un modèle distant, elle applique la valeur globale actuelle. Les modèles locaux ont leur propre taille de contexte.

## Visualiser le déploiement du contexte { #visualize-context-roll-out }

Activez **Visualiser le déroulement du contexte** pour atténuer les messages qui se trouvent en dehors de la fenêtre actuelle visible du fournisseur. Les messages restent dans la conversation et peuvent redevenir visibles pour le modèle après avoir changé de branche ou augmenté le budget.

## Contexte Compact { #context-compact }

Contexte Compact Résume le contexte plus ancien en une capsule Compact durable tout en conservant textuellement les messages récents. Les messages d'origine ne sont pas supprimés.

- Le **compactage automatique** démarre lorsque l’utilisation estimée atteint le seuil défini (90 % par défaut).
- Le **modèle de compactage** permet de choisir un modèle activé pour les résumés. Si la conservation du contexte est activée, Agora utilise le modèle de la conversation.
- **Messages récents à conserver** Conserve 0 à 20 messages récents textuellement après la limite Compact.
- **Instruction de compactage** Contrôle les instructions de résumé.

Vous pouvez également ouvrir l'indicateur de contexte dans la barre inférieure du chat et choisir **Compacter le contexte**. Lorsque vous exécutez Compact manuellement, vous pouvez utiliser les commandes de réponse normales. Le bouton Arrêter apparaît si le champ de message est vide. Vous pouvez mettre en file d'attente du texte et des pièces jointes à envoyer après des finitions compactes.

## Capsules Compact { #compact-capsules }

Appuyez sur une capsule Compact pour lire son résumé. Le menu de débordement peut recompresser ou supprimer la capsule.

La suppression d'une capsule Compact supprime uniquement cette limite récapitulative et reconnecte la branche environnante. Il ne supprime pas les messages de conversation d'origine.

!!! tip "Conseil"
    Utilisez un budget plus petit pour réduire la taille de la demande, ou utilisez Compact lorsqu'une longue conversation doit préserver l'état antérieur important sans envoyer de message textuel.

!!! note "Remarque"
    Compact est un résumé généré. Passez en revue les faits importants de la capsule avant de vous y fier pour des travaux de longue durée.
