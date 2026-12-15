# Confidentialité et sécurité { #privacy-security }

Agora est un client BYOK. Il n'utilise pas de relais pour les achèvements de discussion : les demandes vont de votre appareil au fournisseur, au serveur de modèle ou au point de terminaison que vous configurez.

## Données stockées sur l'appareil { #data-stored-on-the-device }

Les conversations, les arborescences de messages, les tâches, les boucles, les mémoires, les invites, les pièces jointes et les supports d'outils sont stockés dans des bases de données/fichiers gérés par Agora. Les paramètres ordinaires utilisent les préférences Android. Les paramètres secrets utilisent normalement une enveloppe AES-256-GCM soutenue par le keystore Android ; Le texte en clair hérité reste lisible et l'échec du cryptage stocke délibérément du texte en clair plutôt que de perdre la valeur.

La suppression de données d'application ou la désinstallation de l'application supprime les données gérées par l'application, à moins que Android Backup ou une archive exportée ne les conserve.

## Lorsque les données quittent l'appareil { #when-data-leaves-the-device }

Seules les fonctionnalités que vous utilisez créent leur trafic correspondant :

- Les demandes de chat, de titre, de transcription, d'image et d'intégration sont envoyées à leur modèle/fournisseur sélectionné.
- Les requêtes Web vont au fournisseur de recherche sélectionné
- Les appels MCP vont aux serveurs MCP activés
- Les opérations Conch ou SSH vont aux périphériques configurés
- Remote envoie des demandes, des réponses et des téléchargements sélectionnés sur l'ordinateur Filo configuré et reçoit l'historique et les images demandées
- OpenAI et le compte ChatGPT reçoivent l'ID de conversation sous la forme d'une clé de cache d'invite. Les points de terminaison OpenAI personnalisés le reçoivent lorsque la mise en cache est activée
- Vérifications de mise à jour Récupérer les métadonnées de publication au démarrage de l'application, au plus une fois par jour
- Le formulaire de notation optionnel n'envoie que la note, le nom, le courrier électronique et le commentaire que vous soumettez à `https://newoether.com/api/rating`
- Après un plantage, un rapport est stocké localement ; Au prochain lancement, vous pouvez envoyer explicitement son trace de pile, sa version d'application/Android, son fabricant/modèle, son horodatage et ses balises de diagnostic limitées à `https://newoether.com/crash`.

Les rapports de plantage ne sont jamais téléchargés automatiquement et ne contiennent pas de texte de conversation, d'informations d'identification ou d'identifiants de périphérique. Agora n'a pas de trajectoire d'analyse/télémétrie générale.

## Sauvegardes et secrets { #backups-and-secrets }

Une exportation `.agora` est une archive ZIP. Si vous incluez explicitement des clés/secrets API, ces valeurs ne sont pas chiffrées dans l'archive. Gardez ce fichier privé et supprimez les copies dont vous n'avez plus besoin.

## Proxy et transport { #proxy-and-transport }

Le proxy de réseau configuré couvre le trafic partagé du client HTTP, et non le SSH direct, l'inférence sur l'appareil ou le réseau de processus de bac à sandbox. TLS et Endpoint Trust comptent toujours. Conch Le cryptage de la couche application nécessite une clé API ; blank-key Conch utilise un JSON simple et s'appuie sur HTTPS pour la confidentialité des transports.

Vérifiez les URL de terminaux, les certificats de serveur, les termes du fournisseur et les autorisations d'outils avant d'envoyer du contenu sensible.
