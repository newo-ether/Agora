# Transcription d’images { #image-transcription }

Ouvrez **Paramètres → Transcription d'images** pour configurer la description/transcription automatique des images pour les modèles qui en ont besoin.

## Les contrôles { #controls }

- Activer ou désactiver la transcription d'images.
- Sélectionnez le modèle de transcription.
- Modifier l'invite de transcription.
- Choisissez les modèles de chat cibles qui doivent utiliser la transcription.
- Définissez la taille du lot de 1 à 10 (par défaut 3).

Le modèle de transcription sélectionné utilise la clé API et l'URL de base de son fournisseur configuré. Les images et l'invite sont envoyées à ce fournisseur lors de l'exécution de la transcription. Aucun modèle cible n'est activé par défaut, même si le paramètre de fonction principale peut être activé.

Les limites du fournisseur, la taille de l'image et la taille des lots affectent la latence et la fiabilité ; Il n'y a aucune garantie de précision universelle pour un lot plus petit.

Voir [Modèles](models.md) et [Confidentialité et sécurité](privacy.md).
