# Appels d’outils { #agentic-tools }

Agora peut laisser un modèle d'appels à travers plusieurs générations.

## Capacités disponibles { #available-capabilities }

Selon les paramètres, la création et la prise en charge du fournisseur, les outils incluent :

- Recherche sur le Web
- génération d'images
- Mémoire active et enregistrée
- Recherche passée
- MCP Serveurs
- Automatisation des tâches et des boucles
- Commandes à distance Conch/SSH, gestion des tâches durables, opérations de fichiers et `file_view_image`
- Le bac à sable Alpine F-Droid

## Utilisation du téléphone { #phone-use }

Dans Paramètres → Outils → Utilisation du téléphone, **Nombre maximal de captures** par défaut à 5. Le curseur offre 1 à 16 images, avec **Sans limite** à droite de 16. Une limite numérique n'envoie que les images les plus récentes à partir d'outils téléphoniques intégrés ; Un nombre illimité supprime cette limite de nombre. Les modifications s'appliquent aux nouvelles générations. Aucune des deux options ne supprime les captures d'écran de la conversation ou affecte les pièces jointes des utilisateurs, les images générées ou les images d'autres outils.

## Ask User { #ask-user }

Les paramètres d'interaction contrôlent si le modèle peut vous poser une question. Les questions de blocage attendent votre réponse pendant cinq minutes par défaut. Le curseur de délai d'attente comporte sept préréglages : 1, 2, 5, 10, 15, 30 et 60 minutes, et enregistre lorsque vous le relâchez. Un ensemble de questions partage un délai d'attente. À son expiration, les réponses soumises sont conservées et les autres questions sont renvoyées sans réponse. Les questions non bloquantes restent disponibles pendant que le modèle continue de fonctionner. Les modifications s'appliquent aux nouvelles générations.

## Autorisations et valeurs par défaut { #permissions-and-defaults }

La recherche sur le Web, la mémoire active, la mémoire enregistrée, l'accès à une conversation passée et l'autorisation globale du shell sont activés par défaut. Les appels shell nécessitent toujours un périphérique configuré, et sa politique de confirmation reste autoritaire. Les outils d'automatisation sont désactivés par défaut. La disponibilité de MCP est contrôlée par serveur et par outil.

Les appels d'outils et les résultats font partie du protocole de conversation et peuvent être envoyés au modèle sélectionné lors des passes suivantes. Les outils externes reçoivent les arguments nécessaires pour leur appel. Vérifiez chaque serveur et autorisation avant de l'activer.

Les informations d'identification de génération et d'intégration d'images proviennent de leurs fournisseurs sélectionnés ; Ce ne sont pas des secrets d'outils universels distincts. Voir [MCP](mcp.md), [Automatisation](automation.md), [Terminal distant (Conch)](shell.md) et [Confidentialité et sécurité](privacy.md).
