# Conversations { #conversations }

Agora stocke les conversations en tant qu'arborescences de messages. La modification d'un message antérieur ou la régénération d'une réponse crée une autre branche sans supprimer l'autre branche.

## Créer et naviguer { #create-and-navigate }

Utilisez le tiroir de conversations pour créer, renommer, rechercher, épingler, archiver ou supprimer des conversations. Dans un chat, les commandes de branches vous permettent de passer d'une réponse à un autre là où des alternatives existent.

Faites défiler pour afficher les boutons à droite. Les flèches du milieu sautent entre vos propres messages. Ouvrez **Plus → Navigation entre les messages** pour accéder à n'importe quel message, y compris une réponse. La destination s'allume brièvement.

Pour un message inhabituellement long, **Lire le message entier** ouvre le même panneau que le fait d'appuyer longuement sur la bulle et de choisir **Sélectionner le texte**. Utilisez Copier là-bas pour copier le message entier.

## Envoyer et générer { #send-and-generate }

La barre inférieure sélectionne le modèle et affiche une occupation du contexte estimée. Au cours d'une génération normale, y compris Compact, le contrôle d'envoi suit le même état de génération : il devient **Arrêter** lorsqu'aucun brouillon ou pièce jointe n'attend, et reste **Envoyer** lorsque le contenu peut être mis en file d'attente. Le contenu en file d'attente est envoyé automatiquement une fois la génération active terminée.

Les longues conversations utilisent le budget et le comportement Compact configurés dans **Paramètres → Contexte**. Voir [Contexte](context.md).

## Titres et invites { #titles-and-prompts }

Les titres de conversation peuvent être générés automatiquement à l'aide de [Génération de titres](title-generation.md). Une conversation peut hériter de la valeur par défaut [Instructions système](system-prompts.md) ou en sélectionner une autre.

## Pièces jointes { #attachments }

Vous pouvez joindre des images, des vidéos, des fichiers PDF et des fichiers pris en charge dans le champ Message. Les capacités du fournisseur et les modèles de transcription/génération activés déterminent le traitement de chaque pièce jointe.

## Appels vocaux { #voice-calls }

Utilisez le bouton d'appel vocal pour une conversation de va-et-vient. Pendant la transcription, vous pouvez continuer à parler. Si la reconnaissance est toujours en attente, Agora rejoint la suite au même tour. Lorsque l'assistant lit à haute voix, Agora vérifie une interruption avant d'envoyer un autre tour. Les écouteurs peuvent réduire l’écho du haut-parleur.

## Sessions à distance { #remote }

Connectez-vous à un ordinateur exécutant [Filo](https://github.com/newo-ether/filo) pour ouvrir une session Codex ou Claude prise en charge. **En ligne** montre qu'Agora peut accéder au service. Si une session autorise uniquement l'accès à l'historique, vous pouvez la lire pendant que le client d'origine conserve le contrôle.

- **Interroger L’utilisateur** apparaît au-dessus du champ de message. Choisissez une option ou tapez une réponse. **Envoyer** soumet la réponse et **Ignorer** laisse les questions sans réponse. Le bouton sélectionné tourne lors de la soumission. Une réponse dans l'historique est en lecture seule.
- **Tâches** Indique le plan structuré du virage actuel. **Objectif** Affiche l'objectif du thread. Touchez l’une des deux capsules pour voir les détails. Voir l'objectif seul est normal lorsque l'agent n'a fourni aucun plan. Une liste de contrôle en texte brut reste dans la conversation.
- Si les téléchargements sont pris en charge, sélectionnez une photo ou un fichier ou collez une image dans le champ de message. Examinez l'aperçu avant d'envoyer. Le fichier d'origine va à l'ordinateur.
- Pour Codex les cartes d'images générées, utilisez Filo 0,5,1 ou une version ultérieure et conservez l'image enregistrée sur l'ordinateur. Appuyez sur l'image pour l'agrandir. Les détails de l'outil Claude PowerShell montrent la commande sous forme de code avec sa sortie ci-dessous.
